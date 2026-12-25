package com.antforest.auto

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.core.net.toUri
import com.antforest.auto.core.AppLog
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 透明唤醒/跳板页：
 * 1) 在锁屏之上显示 + 点亮屏幕 + 请求系统解散锁屏；
 * 2) 作为「前台跳板」拉起支付宝 —— 澎湃 OS 会拦截后台 App 拉起其他 App（关联启动），
 *    但允许前台 Activity 跳转，所以所有外部跳转都经由本页发出。
 */
class WakeActivity : Activity() {

    companion object {
        const val EXTRA_URI = "uri"
        val result = MutableStateFlow<String?>(null)

        fun intent(ctx: Context, uri: String? = null): Intent =
            Intent(ctx, WakeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .apply { uri?.let { putExtra(EXTRA_URI, it) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            done("not_locked", i)
            return
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = done("dismissed", i)
            override fun onDismissError() = done("error", i)
            override fun onDismissCancelled() = done("cancelled", i)
        })
    }

    private fun done(r: String, i: Intent) {
        result.value = r
        AppLog.i("WakeActivity: $r")
        i.getStringExtra(EXTRA_URI)?.let { uri ->
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                AppLog.i("WakeActivity: 前台跳板已发出 $uri")
            }.onFailure { AppLog.e("WakeActivity: 跳转失败", it) }
        }
        window.decorView.postDelayed({ finish() }, 300)
    }
}
