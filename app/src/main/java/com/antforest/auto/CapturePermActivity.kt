package com.antforest.auto

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import com.antforest.auto.vision.FastCapture

/** 透明授权页：请求 MediaProjection 令牌（ADB 放行 PROJECT_MEDIA 后自动无感通过）。 */
class CapturePermActivity : Activity() {
    companion object {
        private const val REQ_CAPTURE = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            FastCapture.onAuthResult(applicationContext, resultCode, data)
            finish()
        }
    }
}
