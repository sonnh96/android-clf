package com.clf.tunnel

import com.clf.tunnel.core.TunnelToken
import com.clf.tunnel.core.TunnelToken.InvalidTokenException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class TunnelTokenTest {
    private val id = "11111111-2222-3333-4444-555555555555"
    private fun encode(json: String) = Base64.getEncoder().encodeToString(json.toByteArray())
    private val token = encode("""{"a":"0123456789abcdef0123456789abcdef","t":"$id","s":"c2VjcmV0"}""")

    @Test fun `nhan token thuan`() {
        val parsed = TunnelToken.parse("  $token\n")
        assertEquals(token, parsed.raw)
        assertEquals(id, parsed.tunnelId)
    }

    @Test fun `nhan ca cau lenh tu dashboard`() {
        for (command in listOf(
            "sudo cloudflared service install $token",
            "cloudflared tunnel run --token $token",
            "docker run cloudflare/cloudflared:latest tunnel --no-autoupdate run --token=$token",
        )) assertEquals(token, TunnelToken.parse(command).raw)
    }

    @Test fun `chi co tunnel id thi giai thich can token`() {
        val error = assertThrows(InvalidTokenException::class.java) { TunnelToken.parse(id) }
        assertTrue(error.message!!.contains("Tunnel ID"))
    }

    @Test fun `tu choi token hong`() {
        for (bad in listOf("", "abc", token.dropLast(12), encode("""{"a":"x","t":"$id"}""" + " ".repeat(40)))) {
            assertThrows(InvalidTokenException::class.java) { TunnelToken.parse(bad) }
        }
    }
}
