package com.clf.tunnel

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.clf.tunnel.core.CloudflaredProcess
import com.clf.tunnel.core.DnsConfigWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Cần Internet. Mở một quick tunnel tạm thời (URL ngẫu nhiên trên trycloudflare.com, chỉ trả về một
 * chuỗi ngẫu nhiên) để kiểm tra toàn bộ đường đi mà không cần tài khoản Cloudflare.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    @Test
    fun serviceTrenMayTruyCapDuocQuaInternet() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val binary = context.app.installer.installLatest().getOrThrow()

        val body = UUID.randomUUID().toString()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { serve(server, body) }

        val workDir = File(context.filesDir, "runtime").apply { mkdirs() }
        val dns = DnsConfigWriter(context, workDir).apply { start() }
        val publicUrl = CompletableDeferred<String>()
        val connected = CompletableDeferred<Unit>()
        val tunnel = launch(Dispatchers.IO) {
            CloudflaredProcess(binary.file, workDir, context.cacheDir).run(
                CloudflaredProcess.commonTunnelArgs(0) + listOf("--url", "http://localhost:${server.localPort}")
            ) { line ->
                println(line)
                Regex("https://[a-z0-9-]+\\.trycloudflare\\.com").find(line)?.let { publicUrl.complete(it.value) }
                if ("Registered tunnel connection" in line) connected.complete(Unit)
            }
        }
        try {
            withTimeout(60_000) { connected.await() }
            val url = publicUrl.await()
            delay(5_000) // Chờ bản ghi DNS mới lan ra, tránh cache kết quả NXDOMAIN.
            assertEquals(body, withTimeout(90_000) { fetchUntilOk(url) })
        } finally {
            tunnel.cancelAndJoin()
            dns.stop()
            server.close()
        }
    }

    private fun serve(server: ServerSocket, body: String) {
        try {
            while (true) server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                while (!reader.readLine().isNullOrEmpty()) Unit
                socket.getOutputStream().write(
                    "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray()
                )
            }
        } catch (_: IOException) {
            // Server đã đóng.
        }
    }

    private suspend fun fetchUntilOk(url: String): String {
        while (true) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                if (connection.responseCode == 200) return connection.inputStream.bufferedReader().readText()
            } catch (_: IOException) {
                // DNS chưa sẵn sàng, thử lại.
            }
            delay(3_000)
        }
    }
}
