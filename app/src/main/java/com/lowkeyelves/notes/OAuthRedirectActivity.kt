package com.lowkeyelves.notes

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        val code = uri?.getQueryParameter("code")
        val error = uri?.getQueryParameter("error")

        val forward = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("oauth_code", code)
            putExtra("oauth_error", error)
        }
        startActivity(forward)
        finish()
    }
}
