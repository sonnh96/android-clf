package com.clf.tunnel.core

import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Chạy cloudflared như tiến trình con. [workDir] phải chứa file resolv.conf của [DnsConfigWriter]. */
class CloudflaredProcess(private val binary: File, private val workDir: File, private val cacheDir: File) {

    /** Chạy tới khi tiến trình thoát và trả về exit code; nếu coroutine bị hủy thì dừng tiến trình trước. */
    suspend fun run(
        args: List<String>,
        env: Map<String, String> = emptyMap(),
        onLine: (String) -> Unit,
    ): Int = coroutineScope {
        val process = withContext(Dispatchers.IO) {
            ProcessBuilder(listOf(binary.path) + args)
                .directory(workDir)
                .redirectErrorStream(true)
                .apply {
                    environment() += mapOf(
                        "HOME" to workDir.path,
                        "TMPDIR" to cacheDir.path,
                        "SSL_CERT_DIR" to CA_DIRS,
                    ) + env
                }
                .start()
        }
        try {
            launch(Dispatchers.IO) {
                try {
                    process.inputStream.bufferedReader().forEachLine(onLine)
                } catch (_: IOException) {
                    // Luồng bị đóng khi tiến trình dừng.
                }
            }
            runInterruptible(Dispatchers.IO) { process.waitFor() }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { terminate(process) }
        }
    }

    private fun terminate(process: Process) {
        if (!process.isAlive) return
        // Process.destroy() đóng luôn stdout, khiến cloudflared chết vì SIGPIPE trước khi kịp ngắt
        // kết nối tử tế. Vì vậy gửi thẳng SIGTERM khi lấy được pid.
        val pid = Regex("pid=(\\d+)").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()
        try {
            if (pid != null) Os.kill(pid, OsConstants.SIGTERM) else process.destroy()
        } catch (_: Exception) {
            process.destroy()
        }
        if (!process.waitFor(GRACE_SECONDS + 3L, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    companion object {
        private const val GRACE_SECONDS = 5

        /** Android 14+ đặt CA trong APEX conscrypt; các bản cũ hơn đặt trong /system. */
        private const val CA_DIRS = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"

        fun commonTunnelArgs(metricsPort: Int) = listOf(
            "tunnel", "--no-autoupdate",
            "--metrics", "127.0.0.1:$metricsPort",
            "--grace-period", "${GRACE_SECONDS}s",
        )
    }
}
