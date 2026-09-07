package com.lowkeyelves.notes

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.addJavascriptInterface(JsBridge(this, webView), "AndroidBridge")
        webView.loadUrl("file:///android_asset/notes.html")

        handleOAuthIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val code = intent?.getStringExtra("oauth_code") ?: return
        thread {
            val ok = CloudSync.handleAuthCode(this, code)
            runOnUiThread {
                webView.evaluateJavascript(
                    "window.onCloudConnectResult && window.onCloudConnectResult($ok)", null
                )
            }
        }
    }
}
