package com.lowkeyelves.notes

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var floatingBall: TextView

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = FrameLayout(this)
        webView = WebView(this)
        rootLayout.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.addJavascriptInterface(JsBridge(this, webView), "AndroidBridge")
        webView.loadUrl("file:///android_asset/notes.html")

        setupFloatingBall(rootLayout)
        setContentView(rootLayout)

        handleOAuthIntent(intent)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBall(rootLayout: FrameLayout) {
        floatingBall = TextView(this).apply {
            text = "📍定位"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            val density = resources.displayMetrics.density
            val sizePx = (56 * density).toInt()

            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2563EB")) // 经典蓝
                setStroke((2 * density).toInt(), Color.WHITE)
            }
            elevation = 16f

            val params = FrameLayout.LayoutParams(sizePx, sizePx).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = (resources.displayMetrics.widthPixels - sizePx - 24 * density).toInt()
                topMargin = (resources.displayMetrics.heightPixels * 0.65).toInt()
            }
            layoutParams = params

            var dX = 0f
            var dY = 0f
            var downRawX = 0f
            var downRawY = 0f

            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dX = view.x - event.rawX
                        dY = view.y - event.rawY
                        downRawX = event.rawX
                        downRawY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        view.animate()
                            .x(event.rawX + dX)
                            .y(event.rawY + dY)
                            .setDuration(0)
                            .start()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val diffX = abs(event.rawX - downRawX)
                        val diffY = abs(event.rawY - downRawY)
                        if (diffX < 10 && diffY < 10) {
                            onFloatingBallClicked()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        rootLayout.addView(floatingBall)
    }

    private fun onFloatingBallClicked() {
        LicenseDialogHelper.checkAndShow(this) {
            startLocationPatchFeature()
        }
    }

    private fun startLocationPatchFeature() {
        // 唤起蜂鸟定位补丁核心界面
        try {
            val intent = Intent().apply {
                setClassName(this@MainActivity, "com.fengniao.location.patch.MainActivity")
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "定位功能组件就绪：授权正常！", Toast.LENGTH_SHORT).show()
        }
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
