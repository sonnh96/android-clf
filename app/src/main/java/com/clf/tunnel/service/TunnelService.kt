package com.clf.tunnel.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.clf.tunnel.MainActivity
import com.clf.tunnel.R
import com.clf.tunnel.app
import com.clf.tunnel.core.CloudflaredProcess
import com.clf.tunnel.core.DnsConfigWriter
import com.clf.tunnel.core.InstalledBinary
import com.clf.tunnel.core.TunnelState
import com.clf.tunnel.core.TunnelStatus
import com.clf.tunnel.core.TunnelToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL

/** Foreground service giữ cloudflared chạy ngầm và tự chạy lại khi tiến trình thoát. */
class TunnelService : Service() {
    // Mọi thay đổi vòng đời đều chạy trên main thread nên không cần khóa.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tunnelJob: Job? = null
    private var stopJob: Job? = null

    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var wifiLock: WifiManager.WifiLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Trạng thái tunnel", NotificationManager.IMPORTANCE_LOW)
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clf:tunnel")
            .apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifiLock = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "clf:tunnel")
            .apply { setReferenceCounted(false) }

        scope.launch {
            app.monitor.state.map(::statusText).distinctUntilChanged().collect {
                if (tunnelJob != null) {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification(statusText(app.monitor.state.value)))
        // intent == null khi hệ thống tự tạo lại service sau khi app bị kill.
        when (intent?.action) {
            ACTION_STOP -> app.settings.tunnelEnabled = false
            ACTION_START -> app.settings.tunnelEnabled = true
        }
        if (app.settings.tunnelEnabled) startTunnel() else stopTunnel()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    private fun startTunnel() {
        val stopping = stopJob
        if (tunnelJob?.isActive == true && stopping?.isActive != true) return
        tunnelJob = scope.launch {
            stopping?.join()
            runTunnel()
        }
    }

    private fun stopTunnel() {
        if (stopJob?.isActive == true && !app.settings.tunnelEnabled && tunnelJob?.isActive != true) return
        val running = tunnelJob
        stopJob = scope.launch {
            app.monitor.update { it.copy(status = TunnelStatus.STOPPING) }
            running?.cancelAndJoin()
            app.monitor.update { TunnelState(lastError = it.lastError) }
            if (!app.settings.tunnelEnabled) shutDown()
        }
    }

    private fun shutDown() {
        tunnelJob = null
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("WakelockTimeout") // Tunnel phải sống tới khi người dùng dừng.
    private suspend fun runTunnel() {
        val monitor = app.monitor
        monitor.update { TunnelState(TunnelStatus.STARTING) }
        wakeLock.acquire()
        wifiLock.acquire()

        val workDir = File(filesDir, "runtime").apply { mkdirs() }
        val dns = DnsConfigWriter(this, workDir)
        dns.start()
        try {
            var failures = 0
            while (true) {
                val token = app.settings.loadToken()
                if (token == null) {
                    monitor.update { it.copy(lastError = "Chưa có token, hãy nhập lại token của tunnel.") }
                    app.settings.tunnelEnabled = false
                    stopTunnel()
                    return
                }
                val connected = runOnce(token, workDir)
                failures = if (connected) 0 else failures + 1
                monitor.update { it.copy(status = TunnelStatus.RECONNECTING, connections = 0) }
                val waitSeconds = (2L shl failures.coerceAtMost(5)).coerceAtMost(MAX_BACKOFF_SECONDS)
                monitor.log("[app] Thử lại sau $waitSeconds giây")
                delay(waitSeconds * 1000)
            }
        } finally {
            dns.stop()
        }
    }

    /** Chạy cloudflared một lượt; trả về true nếu trong lượt đó đã từng kết nối được. */
    private suspend fun runOnce(token: TunnelToken, workDir: File): Boolean {
        val monitor = app.monitor
        val binary: InstalledBinary = app.installer.installed.value
            ?: app.installer.installLatest().getOrElse { error ->
                monitor.update { it.copy(lastError = "Chưa tải được cloudflared: ${error.message}") }
                return false
            }
        monitor.update { it.copy(runningVersion = binary.version) }
        monitor.log("[app] Khởi động cloudflared ${binary.version}")

        var everConnected = false
        val port = withContext(Dispatchers.IO) {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }
        try {
            coroutineScope {
                val poller = launch {
                    while (true) {
                        val connections = readyConnections(port)
                        if (connections > 0) everConnected = true
                        monitor.update {
                            it.copy(
                                connections = connections,
                                status = when {
                                    connections > 0 -> TunnelStatus.CONNECTED
                                    everConnected -> TunnelStatus.RECONNECTING
                                    else -> it.status
                                },
                                lastError = if (connections > 0) null else it.lastError,
                            )
                        }
                        delay(if (connections > 0) 10_000 else 2_000)
                    }
                }
                // Truyền token qua biến môi trường để nó không lộ trong danh sách tiến trình.
                val exitCode = CloudflaredProcess(binary.file, workDir, cacheDir).run(
                    args = CloudflaredProcess.commonTunnelArgs(port) + "run",
                    env = mapOf("TUNNEL_TOKEN" to token.raw),
                ) { line ->
                    monitor.log(line)
                    if (" ERR " in line) {
                        // Khi người dùng chủ động dừng, cloudflared vẫn log ERR lúc ngắt kết nối.
                        monitor.update {
                            if (it.status == TunnelStatus.STOPPING) it
                            else it.copy(lastError = describeError(line.substringAfter(" ERR ").trim()))
                        }
                    }
                }
                poller.cancel()
                monitor.log("[app] cloudflared đã thoát (mã $exitCode)")
            }
        } catch (e: IOException) {
            monitor.update { it.copy(lastError = "Không chạy được cloudflared: ${e.message}") }
        }
        return everConnected
    }

    /** Số kết nối tới Cloudflare đang hoạt động, đọc từ endpoint /ready của cloudflared. */
    private suspend fun readyConnections(port: Int): Int = withContext(Dispatchers.IO) {
        val connection = URL("http://127.0.0.1:$port/ready").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 2_000
            connection.readTimeout = 2_000
            if (connection.responseCode != 200) 0
            else JSONObject(connection.inputStream.bufferedReader().readText()).optInt("readyConnections")
        } catch (_: IOException) {
            0
        } finally {
            connection.disconnect()
        }
    }

    private fun releaseLocks() {
        if (wakeLock.isHeld) wakeLock.release()
        if (wifiLock.isHeld) wifiLock.release()
    }

    private fun describeError(message: String) =
        if ("Unauthorized" in message) "Cloudflare từ chối token này. Hãy dừng tunnel và dán lại token mới từ dashboard."
        else message

    private fun statusText(state: TunnelState) = when (state.status) {
        TunnelStatus.STOPPED -> "Đã dừng"
        TunnelStatus.STARTING -> "Đang kết nối…"
        TunnelStatus.CONNECTED -> "Đã kết nối (${state.connections} kết nối)"
        TunnelStatus.RECONNECTING -> "Mất kết nối, đang thử lại…"
        TunnelStatus.STOPPING -> "Đang dừng…"
    }

    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TunnelService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tunnel)
            .setContentTitle("Cloudflare Tunnel")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Dừng", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "tunnel"
        private const val NOTIFICATION_ID = 1
        private const val MAX_BACKOFF_SECONDS = 60L
        private const val ACTION_START = "com.clf.tunnel.START"
        private const val ACTION_STOP = "com.clf.tunnel.STOP"

        fun start(context: Context) = send(context, ACTION_START)
        fun stop(context: Context) = send(context, ACTION_STOP)

        private fun send(context: Context, action: String) = ContextCompat.startForegroundService(
            context, Intent(context, TunnelService::class.java).setAction(action)
        )
    }
}
