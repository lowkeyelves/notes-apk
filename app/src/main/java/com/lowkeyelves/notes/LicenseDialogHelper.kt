package com.lowkeyelves.notes

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import java.util.concurrent.Executors

object LicenseDialogHelper {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    fun checkAndShow(activity: Activity, onAuthorized: () -> Unit) {
        val context = activity.applicationContext
        executor.execute {
            val valid = try {
                LicenseManager.isLicenseValid(context)
            } catch (e: Exception) {
                false
            }
            mainHandler.post {
                if (valid) {
                    onAuthorized()
                } else {
                    showPrompt(activity, onAuthorized)
                }
            }
        }
    }

    private fun showPrompt(activity: Activity, onAuthorized: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val context = activity.applicationContext

        val input = EditText(activity).apply {
            isSingleLine = true
            hint = "请输入卡密"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(LicenseManager.getSavedCardKey(context))
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("定位功能授权验证")
            .setMessage("请输入卡密以开启和使用定位补丁功能：")
            .setView(input)
            .setPositiveButton("验证", null)
            .setNegativeButton("取消", null)
            .create()

        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val card = input.text.toString().trim()
            if (card.isEmpty()) {
                input.error = "卡密不能为空"
                return@setOnClickListener
            }

            input.isEnabled = false
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.setMessage("正在联网验证卡密…")

            executor.execute {
                val res = try {
                    LicenseManager.activate(context, card)
                } catch (e: Exception) {
                    LicenseManager.VerifyResult(false, 0, "网络异常，请重试")
                }

                mainHandler.post {
                    if (res.success) {
                        dialog.dismiss()
                        Toast.makeText(context, "卡密授权成功！", Toast.LENGTH_SHORT).show()
                        onAuthorized()
                    } else {
                        input.isEnabled = true
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        val failMsg = if (!res.message.isNullOrEmpty()) res.message else "卡密无效"
                        dialog.setMessage("验证失败：$failMsg\n请检查后重试：")
                    }
                }
            }
        }
    }
}
