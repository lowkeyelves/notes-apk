package com.lowkeyelves.notes

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * 注意：Google 从2016年起禁止在内嵌 WebView 里走 OAuth 登录（会被识别为
 * "embedded user-agent" 并拒绝登录），所以这里调起系统浏览器/自定义标签页，
 * 授权完成后浏览器会跳回 notes-oauth://callback，由 OAuthRedirectActivity 接住。
 */
class OAuthActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val authUrl = intent.getStringExtra("authUrl")
        if (authUrl == null) { finish(); return }
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
        finish()
    }
}
