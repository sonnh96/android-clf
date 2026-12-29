package com.clf.tunnel.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed interface InstallState {
    data object Idle : InstallState
    data object Checking : InstallState
    data class Downloading(val version: String, val percent: Int) : InstallState
    data class Installing(val version: String) : InstallState
    data class Failed(val message: String) : InstallState
}

data class InstalledBinary(val version: String, val file: File)

/** Tải bản cloudflared mới nhất từ GitHub, kiểm tra SHA-256, vá cho Android và chạy thử trước khi dùng. */
class CloudflaredInstaller(context: Context) {
    private val root = File(context.filesDir, "cloudflared").apply { mkdirs() }
    private val currentFile = File(root, "current")
    private val mutex = Mutex()

    private val _state = MutableStateFlow<InstallState>(InstallState.Idle)
    val state: StateFlow<InstallState> = _state.asStateFlow()

    private val _installed = MutableStateFlow(readInstalled())
    val installed: StateFlow<InstalledBinary?> = _installed.asStateFlow()

    /** Cài bản mới nhất nếu chưa có. Khi lỗi, bản đang có (nếu có) vẫn được giữ nguyên. */
    suspend fun installLatest(): Result<InstalledBinary> = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                _state.value = InstallState.Checking
                val release = fetchLatestRelease()
                val existing = _installed.value
                val binary = if (existing?.version == release.version) existing else install(release)
                _state.value = InstallState.Idle
                Result.success(binary)
            } catch (e: CancellationException) {
                _state.value = InstallState.Idle
                throw e
            } catch (e: Exception) {
                _state.value = InstallState.Failed(e.message ?: e.javaClass.simpleName)
                Result.failure(e)
            }
        }
    }

    private class Release(val version: String, val url: String, val sha256: String, val size: Long)

    private fun fetchLatestRelease(): Release {
        val connection = open(LATEST_RELEASE_URL)
        val json = try {
            when (val code = connection.responseCode) {
                200 -> JSONObject(connection.inputStream.bufferedReader().readText())
                403, 429 -> throw IOException("GitHub đang giới hạn số lần truy vấn từ mạng này, hãy thử lại sau.")
                else -> throw IOException("GitHub trả về HTTP $code khi kiểm tra phiên bản.")
            }
        } finally {
            connection.disconnect()
        }

        val version = json.getString("tag_name")
        // Tên phiên bản được dùng làm tên thư mục nên phải chặn ký tự lạ.
        if (!version.matches(Regex("[0-9]+(\\.[0-9]+)+"))) throw IOException("Tên phiên bản lạ: $version")

        val assetName = assetName()
        val assets = json.getJSONArray("assets")
        val asset = (0 until assets.length()).map(assets::getJSONObject).find { it.getString("name") == assetName }
            ?: throw IOException("Bản $version không có file $assetName.")
        val digest = asset.optString("digest")
        if (!digest.startsWith("sha256:")) throw IOException("Bản $version không có SHA-256 để kiểm tra.")
        return Release(
            version, asset.getString("browser_download_url"), digest.removePrefix("sha256:"), asset.getLong("size")
        )
    }

    private suspend fun install(release: Release): InstalledBinary {
        root.listFiles { f -> f.name.endsWith(TMP_SUFFIX) }?.forEach { it.deleteRecursively() }
        val tmpDir = File(root, release.version + TMP_SUFFIX).apply { mkdirs() }
        try {
            val tmpFile = File(tmpDir, BINARY_NAME)
            val actual = download(release, tmpFile)
            if (!actual.equals(release.sha256, ignoreCase = true)) {
                throw IOException("SHA-256 của file tải về không khớp, đã hủy cài đặt.")
            }

            _state.value = InstallState.Installing(release.version)
            // Android không có /etc/resolv.conf nên bộ phân giải DNS của Go sẽ không hoạt động.
            // Trỏ nó sang file do DnsConfigWriter ghi, tương đối theo thư mục làm việc của tiến trình.
            if (BinaryPatcher.replaceAll(tmpFile, SYSTEM_RESOLV_CONF, RESOLV_CONF) == 0) {
                throw IOException("Bản ${release.version} có cấu trúc lạ, không cấu hình được DNS.")
            }
            if (!tmpFile.setExecutable(true, true)) throw IOException("Không cấp được quyền chạy cho cloudflared.")
            smokeTest(tmpFile)

            val target = File(root, release.version)
            target.deleteRecursively()
            if (!tmpDir.renameTo(target)) throw IOException("Không ghi được file cài đặt.")
            val currentTmp = File(root, "current$TMP_SUFFIX")
            currentTmp.writeText(release.version)
            if (!currentTmp.renameTo(currentFile)) throw IOException("Không ghi được file cài đặt.")

            // Xóa bản cũ kể cả khi đang chạy: tiến trình vẫn giữ inode cho tới khi thoát.
            root.listFiles { f -> f.isDirectory && f.name != release.version }?.forEach { it.deleteRecursively() }
            return InstalledBinary(release.version, File(target, BINARY_NAME)).also { _installed.value = it }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private suspend fun download(release: Release, target: File): String {
        _state.value = InstallState.Downloading(release.version, 0)
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = open(release.url)
        try {
            if (connection.responseCode != 200) throw IOException("Tải thất bại: HTTP ${connection.responseCode}.")
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        total += read
                        val percent = (total * 100 / release.size).toInt().coerceIn(0, 100)
                        _state.value = InstallState.Downloading(release.version, percent)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun smokeTest(binary: File) {
        val log = File(binary.parentFile, "smoke.log")
        val process = ProcessBuilder(binary.path, "version")
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
        val finished = process.waitFor(20, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        val output = log.readText().trim().take(200)
        log.delete()
        if (!finished || process.exitValue() != 0) {
            throw IOException("cloudflared không chạy được trên máy này: ${output.ifEmpty { "không có thông báo" }}")
        }
    }

    private fun readInstalled(): InstalledBinary? {
        if (!currentFile.exists()) return null
        val version = currentFile.readText().trim()
        val file = File(File(root, version), BINARY_NAME)
        return if (file.canExecute()) InstalledBinary(version, file) else null
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "clf-android")
    }

    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/cloudflare/cloudflared/releases/latest"
        private const val BINARY_NAME = "cloudflared"
        private const val TMP_SUFFIX = ".tmp"
        private const val SYSTEM_RESOLV_CONF = "/etc/resolv.conf"

        /** Phải dài đúng bằng [SYSTEM_RESOLV_CONF]. */
        const val RESOLV_CONF = "./clf_resolvconf"

        private fun assetName(): String {
            for (abi in Build.SUPPORTED_ABIS) {
                val arch = when (abi) {
                    "arm64-v8a" -> "arm64"
                    "armeabi-v7a" -> "armhf"
                    "x86_64" -> "amd64"
                    "x86" -> "386"
                    else -> continue
                }
                return "cloudflared-linux-$arch"
            }
            throw IOException("Không có bản cloudflared cho CPU ${Build.SUPPORTED_ABIS.joinToString()}.")
        }
    }
}
