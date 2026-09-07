package com.lowkeyelves.notes

import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import kotlin.concurrent.thread

class JsBridge(private val ctx: Context, private val webView: WebView) {

    private fun prefs() = ctx.getSharedPreferences("notes_store", Context.MODE_PRIVATE)

    private fun runOnUi(js: String) {
        webView.post { webView.evaluateJavascript(js, null) }
    }

    // ---------- 本地便签存储（取代之前 artifact 里的 window.storage） ----------

    @JavascriptInterface
    fun getNotes(): String = prefs().getString("notes-v1", "[]") ?: "[]"

    @JavascriptInterface
    fun saveNotes(json: String) {
        prefs().edit().putString("notes-v1", json).apply()
    }

    // ---------- AI API 配置（兼容 Anthropic / OpenAI 及任意 OpenAI 协议第三方） ----------

    @JavascriptInterface
    fun getAiConfig(): String =
        prefs().getString("ai_config", """{"provider":"anthropic","endpoint":"","apiKey":"","model":""}""")!!

    @JavascriptInterface
    fun saveAiConfig(json: String) {
        prefs().edit().putString("ai_config", json).apply()
    }

    // ---------- 云同步 ----------

    @JavascriptInterface
    fun cloudStatus(): String {
        val obj = JSONObject()
        obj.put("google", CloudSync.isConnected(ctx, Provider.GOOGLE))
        obj.put("onedrive", CloudSync.isConnected(ctx, Provider.ONEDRIVE))
        return obj.toString()
    }

    @JavascriptInterface
    fun cloudConnect(providerName: String) {
        val provider = if (providerName == "google") Provider.GOOGLE else Provider.ONEDRIVE
        val url = CloudSync.buildAuthIntentExtras(ctx, provider)
        val intent = android.content.Intent(ctx, OAuthActivity::class.java)
        intent.putExtra("authUrl", url)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    @JavascriptInterface
    fun cloudDisconnect(providerName: String) {
        val provider = if (providerName == "google") Provider.GOOGLE else Provider.ONEDRIVE
        CloudSync.disconnect(ctx, provider)
    }

    @JavascriptInterface
    fun cloudBackup(providerName: String) {
        val provider = if (providerName == "google") Provider.GOOGLE else Provider.ONEDRIVE
        thread {
            val ok = CloudSync.backup(ctx, provider, getNotes())
            runOnUi("window.onCloudResult && window.onCloudResult('backup','$providerName',$ok)")
        }
    }

    @JavascriptInterface
    fun cloudRestore(providerName: String) {
        val provider = if (providerName == "google") Provider.GOOGLE else Provider.ONEDRIVE
        thread {
            val json = CloudSync.restore(ctx, provider)
            if (json != null) saveNotes(json)
            val payload = json?.replace("'", "\\'") ?: "null"
            runOnUi("window.onCloudResult && window.onCloudResult('restore','$providerName',${json != null},'$payload')")
        }
    }
}
