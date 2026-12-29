package com.clf.tunnel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import com.clf.tunnel.core.TunnelToken
import com.clf.tunnel.service.TunnelService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app

    val installState = app.installer.state
    val installed = app.installer.installed
    val tunnel = app.monitor.state
    val logs = app.monitor.logs

    private val _tunnelId = MutableStateFlow(app.settings.loadToken()?.tunnelId)
    val tunnelId = _tunnelId.asStateFlow()

    private val _tokenError = MutableStateFlow<String?>(null)
    val tokenError = _tokenError.asStateFlow()

    private var lastCheck: Long? = null

    init {
        // Nối lại tunnel nếu lần trước đang bật mà app bị buộc dừng.
        if (app.settings.tunnelEnabled) start()
    }

    /** Gọi mỗi khi app được mở; giãn cách để chuyển qua lại giữa các app không gọi GitHub liên tục. */
    fun checkForUpdate(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val recentlyChecked = lastCheck?.let { now - it < CHECK_INTERVAL_MS } ?: false
        if (recentlyChecked && !force) return
        lastCheck = now
        app.scope.launch {
            if (app.installer.installLatest().isFailure) lastCheck = null
        }
    }

    /** Lưu token vừa nhập; trả về false và báo lỗi nếu không hợp lệ. */
    fun saveToken(input: String): Boolean = try {
        val token = TunnelToken.parse(input)
        app.settings.saveToken(token)
        _tunnelId.value = token.tunnelId
        _tokenError.value = null
        true
    } catch (e: TunnelToken.InvalidTokenException) {
        _tokenError.value = e.message
        false
    }

    fun clearTokenError() {
        _tokenError.value = null
    }

    fun start() = TunnelService.start(app)

    fun stop() = TunnelService.stop(app)

    fun restart() {
        stop()
        start()
    }

    fun clearLogs() = app.monitor.clearLogs()

    private companion object {
        const val CHECK_INTERVAL_MS = 15 * 60 * 1000L
    }
}
