package com.mymoney.collector.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mymoney.collector.parser.AutoSendPolicy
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

    // Auto-send is strictly opt-in (default false) and restricted to AutoSendPolicy.ALLOWED_BANKS (currently KAKAOBANK only)
    fun isAutoSendEnabled(bankCode: String): Boolean =
        AutoSendPolicy.isAutoSendEligibleBank(bankCode) && prefs.getBoolean("autosend_$bankCode", false)

    fun setAutoSendEnabled(bankCode: String, enabled: Boolean) {
        if (!AutoSendPolicy.isAutoSendEligibleBank(bankCode)) return
        prefs.edit().putBoolean("autosend_$bankCode", enabled).apply()
    }

    // KakaoBank operational auto-send mode (migrated once to ON; subsequent user OFF persists across updates/restarts)
    fun applyKakaoAutoSendDefaultOnMigration() {
        if (!prefs.getBoolean("kakao_auto_send_v2_migrated", false)) {
            prefs.edit()
                .putBoolean("kakao_pilot_auto_send_enabled", true)
                .putBoolean("kakao_auto_send_v2_migrated", true)
                .commit()
        }
    }

    fun isKakaoPilotAutoSendEnabled(): Boolean {
        applyKakaoAutoSendDefaultOnMigration()
        return prefs.getBoolean("kakao_pilot_auto_send_enabled", true)
    }

    fun setKakaoPilotAutoSendEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean("kakao_auto_send_v2_migrated", true)
            .putBoolean("kakao_pilot_auto_send_enabled", enabled)
            .commit()
    }

    // Independent per-bank operational auto-send toggles (IBK & WOORI default OFF; HANA & others always false)
    fun isOperationalAutoSendEnabled(bankCode: String): Boolean = when (bankCode) {
        "KAKAOBANK" -> isKakaoPilotAutoSendEnabled()
        "IBK" -> prefs.getBoolean("auto_send_IBK", false)
        "WOORI" -> prefs.getBoolean("auto_send_WOORI", false)
        else -> false
    }

    fun setOperationalAutoSendEnabled(bankCode: String, enabled: Boolean) {
        when (bankCode) {
            "KAKAOBANK" -> setKakaoPilotAutoSendEnabled(enabled)
            "IBK" -> prefs.edit().putBoolean("auto_send_IBK", enabled).commit()
            "WOORI" -> prefs.edit().putBoolean("auto_send_WOORI", enabled).commit()
            else -> Unit
        }
    }

    fun getKakaoPilotSentCount(): Int = prefs.getInt("kakao_pilot_sent_count", 0)
    fun getKakaoPilotSentAmount(): Long = prefs.getLong("kakao_pilot_sent_amount", 0L)
    fun getKakaoPilotLastStatus(): String = prefs.getString("kakao_pilot_last_status", "대기") ?: "대기"

    fun setKakaoPilotLastStatus(status: String) {
        prefs.edit().putString("kakao_pilot_last_status", status).apply()
    }

    fun markKakaoPilotEventPending(eventId: String) {
        val current = prefs.getStringSet("kakao_pilot_pending_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(eventId)
        prefs.edit().putStringSet("kakao_pilot_pending_ids", current).apply()
    }

    fun isKakaoPilotEventPending(eventId: String): Boolean =
        prefs.getStringSet("kakao_pilot_pending_ids", emptySet())?.contains(eventId) == true

    fun recordKakaoPilotOutcome(eventId: String, amount: Long, isSuccess: Boolean, isDuplicate: Boolean, statusMessage: String) {
        val pending = prefs.getStringSet("kakao_pilot_pending_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val editor = prefs.edit().putString("kakao_pilot_last_status", statusMessage)
        if (isSuccess) {
            pending.remove(eventId)
            editor.putStringSet("kakao_pilot_pending_ids", pending)
            if (!isDuplicate) {
                editor.putInt("kakao_pilot_sent_count", getKakaoPilotSentCount() + 1)
                editor.putLong("kakao_pilot_sent_amount", getKakaoPilotSentAmount() + amount)
            }
        }
        editor.commit()
    }

    fun resetKakaoPilotStats() {
        prefs.edit()
            .putInt("kakao_pilot_sent_count", 0)
            .putLong("kakao_pilot_sent_amount", 0L)
            .putStringSet("kakao_pilot_pending_ids", emptySet())
            .putString("kakao_pilot_last_status", "초기화됨")
            .apply()
    }

    // Non-sensitive integer counters only (never stores raw text, counterparty, account, or amount)
    fun incrementDropCount(reason: String) {
        val key = "drop_cnt_$reason"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    }

    fun getDropCounts(): Map<String, Int> = listOf(
        "GROUP_SUMMARY",
        "STRONG_IGNORED",
        "TYPE_NULL",
        "TYPE_CONFLICT",
        "AMOUNT_NULL"
    ).associateWith { prefs.getInt("drop_cnt_$it", 0) }

    // Non-sensitive recent fingerprint check to prevent repost duplicates on Tier C postTime fallback (fail-closed on clock rollback)
    fun isRecentPilotFingerprint(fingerprint: String, nowMillis: Long, windowMs: Long): Boolean {
        val lastAt = prefs.getLong("pilot_fp_$fingerprint", 0L)
        return isWithinDuplicateWindow(lastAt, nowMillis, windowMs)
    }

    fun recordPilotFingerprint(fingerprint: String, nowMillis: Long) {
        // Use commit() so fingerprint survives abrupt process kill / reboot immediately;
        // prune entries older than 24h (only when clock is not behind the stored timestamp)
        val editor = prefs.edit().putLong("pilot_fp_$fingerprint", nowMillis)
        val maxAgeMs = 24L * 60L * 60L * 1000L
        for ((k, v) in prefs.all) {
            if (k.startsWith("pilot_fp_") && k != "pilot_fp_$fingerprint" && v is Long) {
                if (nowMillis >= v && (nowMillis - v) > maxAgeMs) {
                    editor.remove(k)
                }
            }
        }
        editor.commit()
    }

    fun setLastPilotDecision(reason: String) {
        prefs.edit().putString("kakao_pilot_last_decision", reason).apply()
    }

    fun getLastPilotDecision(): String =
        prefs.getString("kakao_pilot_last_decision", "NONE") ?: "NONE"

    // Non-sensitive per-bank diagnostic snapshot (no raw text, account number, counterparty, or amount)
    fun recordBankDiagnostic(
        bankCode: String,
        txType: String,
        amountOk: Boolean,
        counterpartyOk: Boolean,
        reviewFlags: String,
        decision: String,
        finalStatus: String
    ) {
        val summary = "유형=$txType · 금액=${if (amountOk) "OK" else "FAIL"} · 거래처=${if (counterpartyOk) "OK" else "FAIL"} · flags=$reviewFlags · 판정=$decision · 상태=$finalStatus"
        prefs.edit().putString("bank_diag_$bankCode", summary).apply()
    }

    fun getBankDiagnostic(bankCode: String): String =
        prefs.getString("bank_diag_$bankCode", "수신 대기") ?: "수신 대기"

    companion object {
        fun resolveDefaultOnMigration(alreadyMigrated: Boolean, currentEnabled: Boolean): Pair<Boolean, Boolean> =
            if (!alreadyMigrated) true to true else true to currentEnabled

        fun isWithinDuplicateWindow(lastAtMillis: Long, nowMillis: Long, windowMs: Long): Boolean {
            if (lastAtMillis <= 0L) return false
            // Fail-closed: if system clock moved backwards, treat as potential duplicate
            if (nowMillis < lastAtMillis) return true
            return (nowMillis - lastAtMillis) <= windowMs
        }
    }
}
