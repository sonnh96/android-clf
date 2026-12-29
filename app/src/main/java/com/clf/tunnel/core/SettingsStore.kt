package com.clf.tunnel.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Lưu token (mã hóa bằng khóa trong Android Keystore) và trạng thái "người dùng muốn tunnel chạy". */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Còn true sau khi app bị kill hoặc máy khởi động lại, để service biết cần chạy tiếp. */
    var tunnelEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    fun saveToken(token: TunnelToken) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val payload = cipher.iv + cipher.doFinal(token.raw.toByteArray())
        prefs.edit().putString(KEY_TOKEN, Base64.getEncoder().encodeToString(payload)).apply()
    }

    fun loadToken(): TunnelToken? {
        val payload = prefs.getString(KEY_TOKEN, null)?.let(Base64.getDecoder()::decode) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, payload, 0, IV_SIZE))
            TunnelToken.parse(String(cipher.doFinal(payload, IV_SIZE, payload.size - IV_SIZE)))
        } catch (_: GeneralSecurityException) {
            null // Khóa Keystore đã mất: coi như chưa có token, người dùng nhập lại.
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ALIAS = "tunnel_token"
        const val IV_SIZE = 12
        const val KEY_TOKEN = "token"
        const val KEY_ENABLED = "tunnel_enabled"
    }
}
