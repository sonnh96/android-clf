package com.clf.tunnel.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.clf.tunnel.app

/** Chạy lại tunnel sau khi khởi động máy hoặc cập nhật app, nếu trước đó người dùng đang bật. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val relevant = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (relevant && context.app.settings.tunnelEnabled) TunnelService.start(context)
    }
}
