package com.clf.tunnel

import android.app.Application
import android.content.Context
import com.clf.tunnel.core.CloudflaredInstaller
import com.clf.tunnel.core.SettingsStore
import com.clf.tunnel.core.TunnelMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    /** Sống cùng tiến trình, để việc tải không bị ngắt khi người dùng rời màn hình. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val installer by lazy { CloudflaredInstaller(this) }
    val settings by lazy { SettingsStore(this) }
    val monitor = TunnelMonitor()
}

val Context.app: App get() = applicationContext as App
