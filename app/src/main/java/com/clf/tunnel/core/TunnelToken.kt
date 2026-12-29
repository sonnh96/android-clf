package com.clf.tunnel.core

import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

/** Token của một tunnel tạo trên Cloudflare Zero Trust: base64 của `{"a":account,"t":tunnelId,"s":secret}`. */
class TunnelToken private constructor(val raw: String, val tunnelId: String) {

    class InvalidTokenException(message: String) : Exception(message)

    companion object {
        private const val UUID = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
        private val uuidRegex = Regex(UUID)
        private val candidateRegex = Regex("[A-Za-z0-9+/_-]{40,}={0,2}")

        /** Nhận token thuần hoặc nguyên câu lệnh `cloudflared ... <token>` copy từ dashboard. */
        fun parse(input: String): TunnelToken {
            val text = input.trim()
            if (text.isEmpty()) throw InvalidTokenException("Chưa nhập token của tunnel.")
            if (uuidRegex.matches(text)) {
                throw InvalidTokenException(
                    "Đây là Tunnel ID, chưa đủ để kết nối vì không chứa khóa bí mật. " +
                        "Hãy dán token (chuỗi dài bắt đầu bằng \"eyJ\") trong trang cài đặt connector của tunnel."
                )
            }
            return candidateRegex.findAll(text).firstNotNullOfOrNull { decode(it.value) }
                ?: throw InvalidTokenException("Token không hợp lệ. Hãy copy lại toàn bộ token từ Cloudflare.")
        }

        private fun decode(candidate: String): TunnelToken? = try {
            val normalized = candidate.replace('-', '+').replace('_', '/')
            val json = JSONObject(String(Base64.getDecoder().decode(normalized), Charsets.UTF_8))
            val tunnelId = json.optString("t")
            val complete = json.optString("a").isNotEmpty() && json.optString("s").isNotEmpty()
            if (complete && uuidRegex.matches(tunnelId)) TunnelToken(candidate, tunnelId) else null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: JSONException) {
            null
        }
    }
}
