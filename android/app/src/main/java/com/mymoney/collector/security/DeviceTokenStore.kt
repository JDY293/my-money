package com.mymoney.collector.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore AES-256-GCM 기반 기기 인증 토큰 보호 저장소.
 * - 토큰 원문을 평문 SharedPreferences나 로그에 저장/출력하지 않는다.
 */
class DeviceTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("mymoney_secure_prefs", Context.MODE_PRIVATE)
    private val keyAlias = "mymoney_device_token_key"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun saveToken(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + ct
        prefs.edit().putString("enc_device_token", Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
    }

    fun loadToken(): String? {
        val encoded = prefs.getString("enc_device_token", null) ?: return null
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        if (payload.size <= 12) return null
        val iv = payload.copyOfRange(0, 12)
        val ct = payload.copyOfRange(12, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    fun clearToken() {
        prefs.edit().remove("enc_device_token").apply()
    }

    fun saveBackendConfig(tailscaleIp: String, port: Int) {
        prefs.edit().putString("ts_ip", tailscaleIp.trim()).putInt("ts_port", port).apply()
    }

    fun getTailscaleIp(): String = prefs.getString("ts_ip", "") ?: ""
    fun getBackendPort(): Int = prefs.getInt("ts_port", 18080)
    fun getLastConnectedAt(): Long = prefs.getLong("last_connected_at", 0L)
    fun setLastConnectedAt(millis: Long) { prefs.edit().putLong("last_connected_at", millis).apply() }

    fun isBankEnabled(bankCode: String): Boolean = prefs.getBoolean("bank_$bankCode", false)
    fun setBankEnabled(bankCode: String, enabled: Boolean) {
        prefs.edit().putBoolean("bank_$bankCode", enabled).apply()
    }
}
