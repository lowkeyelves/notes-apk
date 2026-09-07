package com.lowkeyelves.notes

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object LicenseManager {
    private const val TAG = "LicenseManager"
    const val APP_SIGN_SECRET = "REPLACE_WITH_YOUR_STRONG_SIGN_SECRET"
    const val VERIFY_URL = "https://cs.htxdqkm.top/activate"

    private const val PREF_NAME = "card_auth_secure_pref"
    private const val KEY_CARD = "saved_card_key"
    private const val KEY_PAYLOAD = "cached_payload"

    data class VerifyResult(
        val success: Boolean,
        val expireTime: Long,
        val message: String
    )

    fun isLicenseValid(context: Context): Boolean {
        val savedCard = getSavedCardKey(context)
        if (savedCard.isEmpty()) return false
        return verifyInternal(context, savedCard, false).success
    }

    fun activate(context: Context, cardKey: String): VerifyResult {
        if (cardKey.trim().isEmpty()) {
            return VerifyResult(false, 0, "卡密不能为空")
        }
        val cleanKey = cardKey.trim().uppercase()
        saveCardKey(context, cleanKey)
        return verifyInternal(context, cleanKey, true)
    }

    private fun verifyInternal(context: Context, cardKey: String, forceNetwork: Boolean): VerifyResult {
        val deviceId = getDeviceId(context)
        val now = System.currentTimeMillis()

        if (!forceNetwork) {
            val cache = loadLocalCache(context, deviceId)
            if (cache != null && cache.isValid(cardKey, deviceId, now)) {
                return VerifyResult(true, cache.expireTime, "本地缓存验证通过")
            }
        }

        var conn: HttpURLConnection? = null
        return try {
            val urlStr = Uri.parse(VERIFY_URL).buildUpon()
                .appendQueryParameter("code", cardKey)
                .appendQueryParameter("device", deviceId)
                .build().toString()

            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                doInput = true
                connect()
            }

            val code = conn.responseCode
            val inputStream: InputStream? = if (code in 200..399) conn.inputStream else conn.errorStream
            val respStr = inputStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }?.trim() ?: ""

            try {
                val respJson = JSONObject(respStr)
                val valid = respJson.optBoolean("valid", false) || respJson.optBoolean("success", false)
                val expireTime = respJson.optLong("expireTime", 0)
                val reason = respJson.optString("reason", respJson.optString("message", ""))

                if (valid && (expireTime == 0L || expireTime > now)) {
                    saveLocalCache(context, deviceId, cardKey, expireTime)
                    return VerifyResult(true, expireTime, "验证通过: $reason")
                } else {
                    return VerifyResult(false, expireTime, if (reason.isEmpty()) "卡密无效" else reason)
                }
            } catch (ignored: Exception) {
            }

            if (code == 200) {
                saveLocalCache(context, deviceId, cardKey, 0)
                VerifyResult(true, 0, if (respStr.isEmpty()) "验证通过" else respStr)
            } else {
                VerifyResult(false, 0, if (respStr.isEmpty()) "服务器返回状态码 $code" else respStr)
            }
        } catch (e: Exception) {
            Log.e(TAG, "验证网络异常: ", e)
            VerifyResult(false, 0, "网络请求异常: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    fun getDeviceId(context: Context): String {
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        return if (!id.isNullOrEmpty()) id else "UNKNOWN_DEVICE_ID"
    }

    fun getSavedCardKey(context: Context): String {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_CARD, "") ?: ""
    }

    fun saveCardKey(context: Context, cardKey: String) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_CARD, cardKey).apply()
    }

    private fun saveLocalCache(context: Context, deviceId: String, cardKey: String, expireTime: Long) {
        try {
            val obj = JSONObject().apply {
                put("k", cardKey)
                put("d", deviceId)
                put("e", expireTime)
            }
            val keyBytes = deriveKey(context, deviceId)
            val iv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val cipherText = cipher.doFinal(obj.toString().toByteArray(StandardCharsets.UTF_8))

            val combined = ByteArray(iv.size + cipherText.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherText, 0, combined, iv.size, cipherText.size)

            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            sp.edit().putString(KEY_PAYLOAD, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
        } catch (ignored: Exception) {}
    }

    private fun loadLocalCache(context: Context, deviceId: String): CachedData? {
        return try {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = sp.getString(KEY_PAYLOAD, null) ?: return null
            val combined = Base64.decode(raw, Base64.NO_WRAP)
            if (combined.size < 12 + 16) return null

            val iv = ByteArray(12)
            val cipherText = ByteArray(combined.size - 12)
            System.arraycopy(combined, 0, iv, 0, 12)
            System.arraycopy(combined, 12, cipherText, 0, cipherText.size)

            val keyBytes = deriveKey(context, deviceId)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(cipherText)

            val obj = JSONObject(String(plain, StandardCharsets.UTF_8))
            CachedData(obj.getString("k"), obj.getString("d"), obj.getLong("e"))
        } catch (e: Exception) {
            null
        }
    }

    private fun deriveKey(context: Context, deviceId: String): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val seed = "${context.packageName}:$deviceId:$APP_SIGN_SECRET"
        return sha.digest(seed.toByteArray(StandardCharsets.UTF_8))
    }

    private data class CachedData(
        val cardKey: String,
        val deviceId: String,
        val expireTime: Long
    ) {
        fun isValid(reqKey: String, reqDev: String, now: Long): Boolean {
            return reqKey.equals(cardKey, ignoreCase = true) &&
                    reqDev == deviceId &&
                    (expireTime == 0L || now < expireTime)
        }
    }
}
