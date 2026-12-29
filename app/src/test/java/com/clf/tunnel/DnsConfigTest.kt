package com.clf.tunnel

import com.clf.tunnel.core.DnsConfigWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

class DnsConfigTest {
    private fun ip(text: String) = InetAddress.getByName(text)
    private val options = "options timeout:3 attempts:2\n"

    @Test fun `uu tien ipv4 va luon co du phong`() = assertEquals(
        "nameserver 192.168.1.1\nnameserver 2001:db8:0:0:0:0:0:1\nnameserver 1.1.1.1\n$options",
        DnsConfigWriter.render(listOf(ip("2001:db8::1"), ip("192.168.1.1"), ip("2001:db8::2"))),
    )

    @Test fun `khong co mang van dung du phong`() =
        assertEquals("nameserver 1.1.1.1\n$options", DnsConfigWriter.render(emptyList()))
}
