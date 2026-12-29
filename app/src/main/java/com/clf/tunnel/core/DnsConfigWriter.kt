package com.clf.tunnel.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Giữ file resolv.conf của cloudflared khớp với DNS của mạng hiện tại (Wi-Fi, 4G, VPN).
 * Bộ phân giải của Go tự đọc lại file khi nó thay đổi nên không cần khởi động lại tiến trình.
 */
class DnsConfigWriter(context: Context, workDir: File) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val file = File(workDir, CloudflaredInstaller.RESOLV_CONF.removePrefix("./"))

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) =
            write(properties.dnsServers)
    }

    fun start() {
        val active = connectivity.activeNetwork?.let(connectivity::getLinkProperties)
        write(active?.dnsServers.orEmpty())
        connectivity.registerDefaultNetworkCallback(callback)
    }

    fun stop() = connectivity.unregisterNetworkCallback(callback)

    @Synchronized
    private fun write(servers: List<InetAddress>) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(render(servers))
        tmp.renameTo(file)
    }

    companion object {
        private const val FALLBACK = "1.1.1.1"

        /** Go chỉ dùng tối đa 3 nameserver: 2 của mạng hiện tại (ưu tiên IPv4) và 1 dự phòng. */
        fun render(servers: List<InetAddress>): String {
            val addresses = servers.sortedBy { it !is Inet4Address }.mapNotNull { it.hostAddress }.take(2) + FALLBACK
            return addresses.distinct().joinToString("") { "nameserver $it\n" } + "options timeout:3 attempts:2\n"
        }
    }
}
