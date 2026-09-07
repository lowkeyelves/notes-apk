package com.lowkeyelves.notes

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

enum class Provider { GOOGLE, ONEDRIVE }

/**
 * MVP设计：不做实时双向同步，只做"备份到云端 / 从云端恢复"（后写覆盖前写）。
 * Google 走 appDataFolder（对用户不可见的应用私有空间），OneDrive 走 approot。
 *
 * 已知限制（希望能帮上后续维护）：
 * 1. token 目前明文存在 SharedPreferences，生产建议换 EncryptedSharedPreferences
 *    或 androidx.security:security-crypto（这算不算"第三方SDK"你自己拿主意）。
 * 2. 没做 refresh_token 自动续期的重试封装，过期后需要重新走一遍 connect()。
 * 3. Google OAuth client 用的是 "Desktop app" 类型（自带 client_secret，但 Google
 *    官方文档承认这类 installed-app 的 secret 不算真正机密，可以内嵌）。
 */
object CloudSync {
    private const val PREFS = "cloud_sync"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- 1. 发起授权 ----------

    fun buildAuthIntentExtras(ctx: Context, provider: Provider): String {
        val verifier = Pkce.verifier()
        val challenge = Pkce.challenge(verifier)
        prefs(ctx).edit()
            .putString("pending_provider", provider.name)
            .putString("pending_verifier", verifier)
            .apply()

        val redirect = ctx.getString(R.string.oauth_redirect_uri)
        return when (provider) {
            Provider.GOOGLE -> {
                val clientId = ctx.getString(R.string.google_client_id)
                Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
                    .appendQueryParameter("client_id", clientId)
                    .appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("scope", "https://www.googleapis.com/auth/drive.appdata")
                    .appendQueryParameter("access_type", "offline")
                    .appendQueryParameter("prompt", "consent")
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .build().toString()
            }
            Provider.ONEDRIVE -> {
                val clientId = ctx.getString(R.string.ms_client_id)
                Uri.parse("https://login.microsoftonline.com/common/oauth2/v2.0/authorize").buildUpon()
                    .appendQueryParameter("client_id", clientId)
                    .appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("scope", "Files.ReadWrite.AppFolder offline_access")
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .build().toString()
            }
        }
    }

    // ---------- 2. 授权码换token ----------

    fun handleAuthCode(ctx: Context, code: String): Boolean {
        val providerName = prefs(ctx).getString("pending_provider", null) ?: return false
        val verifier = prefs(ctx).getString("pending_verifier", null) ?: return false
        val provider = Provider.valueOf(providerName)
        val redirect = ctx.getString(R.string.oauth_redirect_uri)

        val (tokenUrl, params) = when (provider) {
            Provider.GOOGLE -> "https://oauth2.googleapis.com/token" to mapOf(
                "code" to code,
                "client_id" to ctx.getString(R.string.google_client_id),
                "client_secret" to ctx.getString(R.string.google_client_secret),
                "redirect_uri" to redirect,
                "grant_type" to "authorization_code",
                "code_verifier" to verifier
            )
            Provider.ONEDRIVE -> "https://login.microsoftonline.com/common/oauth2/v2.0/token" to mapOf(
                "code" to code,
                "client_id" to ctx.getString(R.string.ms_client_id),
                "redirect_uri" to redirect,
                "grant_type" to "authorization_code",
                "code_verifier" to verifier
            )
        }

        val body = params.entries.joinToString("&") {
            "${it.key}=${Uri.encode(it.value)}"
        }
        val resp = postForm(tokenUrl, body) ?: return false
        val json = JSONObject(resp)
        val access = json.optString("access_token", null) ?: return false
        val refresh = json.optString("refresh_token", null)

        val e = prefs(ctx).edit()
        e.putString("${provider.name}_access", access)
        if (refresh != null) e.putString("${provider.name}_refresh", refresh)
        e.apply()
        return true
    }

    fun isConnected(ctx: Context, provider: Provider): Boolean =
        prefs(ctx).getString("${provider.name}_access", null) != null

    fun disconnect(ctx: Context, provider: Provider) {
        prefs(ctx).edit()
            .remove("${provider.name}_access")
            .remove("${provider.name}_refresh")
            .apply()
    }

    // ---------- 3. 备份 / 恢复 ----------

    fun backup(ctx: Context, provider: Provider, notesJson: String): Boolean {
        val token = prefs(ctx).getString("${provider.name}_access", null) ?: return false
        return when (provider) {
            Provider.GOOGLE -> googleUpload(token, notesJson)
            Provider.ONEDRIVE -> oneDriveUpload(token, notesJson)
        }
    }

    fun restore(ctx: Context, provider: Provider): String? {
        val token = prefs(ctx).getString("${provider.name}_access", null) ?: return null
        return when (provider) {
            Provider.GOOGLE -> googleDownload(token)
            Provider.ONEDRIVE -> oneDriveDownload(token)
        }
    }

    // ---------- Google Drive appDataFolder ----------

    private fun googleFindFileId(token: String): String? {
        val url = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=name%3D%27notes.json%27&fields=files(id)"
        val resp = get(url, token) ?: return null
        val files = JSONObject(resp).optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    private fun googleUpload(token: String, content: String): Boolean {
        val existingId = googleFindFileId(token)
        val url = if (existingId != null)
            "https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media"
        else
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"

        return if (existingId != null) {
            putRaw(url, token, content, "application/json", "PATCH") != null
        } else {
            // 首次创建：multipart，包含 metadata 指定 parents=appDataFolder
            val boundary = "notesboundary"
            val metadata = """{"name":"notes.json","parents":["appDataFolder"]}"""
            val body = buildString {
                append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadata)
                append("\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n")
                append(content)
                append("\r\n--$boundary--")
            }
            putRaw(url, token, body, "multipart/related; boundary=$boundary", "POST") != null
        }
    }

    private fun googleDownload(token: String): String? {
        val id = googleFindFileId(token) ?: return null
        return get("https://www.googleapis.com/drive/v3/files/$id?alt=media", token)
    }

    // ---------- OneDrive approot ----------

    private fun oneDriveUpload(token: String, content: String): Boolean {
        val url = "https://graph.microsoft.com/v1.0/me/drive/special/approot:/notes.json:/content"
        return putRaw(url, token, content, "application/json", "PUT") != null
    }

    private fun oneDriveDownload(token: String): String? {
        val url = "https://graph.microsoft.com/v1.0/me/drive/special/approot:/notes.json:/content"
        return get(url, token)
    }

    // ---------- HTTP 小工具 ----------

    private fun get(urlStr: String, token: String): String? = try {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().readText() else null
    } catch (e: Exception) { null }

    // java.net.HttpURLConnection 的合法方法白名单里没有 PATCH，
    // 用 POST + X-HTTP-Method-Override 绕过（Google API 官方支持这个头）
    private fun putRaw(urlStr: String, token: String, body: String, contentType: String, method: String): String? = try {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        if (method == "PATCH") {
            conn.requestMethod = "POST"
            conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        } else {
            conn.requestMethod = method
        }
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", contentType)
        conn.doOutput = true
        conn.outputStream.write(body.toByteArray(StandardCharsets.UTF_8))
        if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().readText() else null
    } catch (e: Exception) { null }

    private fun postForm(urlStr: String, body: String): String? = try {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.doOutput = true
        conn.outputStream.write(body.toByteArray(StandardCharsets.UTF_8))
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        stream?.bufferedReader()?.readText()
    } catch (e: Exception) { null }
}
