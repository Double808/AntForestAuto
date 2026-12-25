package com.antforest.auto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.antforest.auto.core.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 无障碍执行器：手势、零弹窗截屏（takeScreenshot）、控件树读取、全局动作（Home / 返回 / 锁屏）。
 */
class AutoService : AccessibilityService() {

    companion object {
        private const val SCREENSHOT_MIN_INTERVAL_MS = 1050L

        @Volatile
        var instance: AutoService? = null
            private set
        val connected = MutableStateFlow(false)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        connected.value = true
        AppLog.i("无障碍服务已连接")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        markGone("onUnbind")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        markGone("onDestroy")
        super.onDestroy()
    }

    private fun markGone(why: String) {
        if (instance === this) instance = null
        connected.value = false
        AppLog.w("无障碍服务断开 ($why)")
    }

    // ---------------- 手势 ----------------

    suspend fun tap(x: Float, y: Float, durationMs: Long = 60): Boolean =
        gesture(Path().apply { moveTo(x, y) }, durationMs)

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350): Boolean =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, durationMs)

    suspend fun dispatchPath(path: Path, durationMs: Long): Boolean = gesture(path, durationMs)

    private suspend fun gesture(path: Path, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()
            val accepted = dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(d: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
            if (!accepted && cont.isActive) cont.resume(false)
        }

    // ---------------- 截屏（Android 11+，零弹窗，系统限频约 1 次/秒，内置节流防 errorCode=3） ----------------

    @Volatile
    private var lastShotMs = 0L

    suspend fun screenshot(): Bitmap? {
        val wait = SCREENSHOT_MIN_INTERVAL_MS - (System.currentTimeMillis() - lastShotMs)
        if (wait > 0) delay(wait)
        lastShotMs = System.currentTimeMillis()
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val bmp = try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            val copy = hw?.copy(Bitmap.Config.RGB_565, false)
                            hw?.recycle()
                            hb.close()
                            copy
                        } catch (t: Throwable) {
                            AppLog.e("截图转换失败", t)
                            null
                        }
                        if (cont.isActive) cont.resume(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        AppLog.w("截图失败 errorCode=$errorCode")
                        if (cont.isActive) cont.resume(null)
                    }
                })
            } catch (t: Throwable) {
                AppLog.e("takeScreenshot 异常", t)
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    // ---------------- 控件树 ----------------

    fun activePackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** 收集窗口内所有可见文字（text + contentDescription）。pkg 为空时收集所有窗口。 */
    fun collectTexts(pkg: String? = null, limit: Int = 4000): List<String> {
        val out = ArrayList<String>()
        for (root in roots(pkg)) walk(root, 0) { n, _ ->
            n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            out.size < limit
        }
        return out
    }

    /** 查找满足条件的第一个节点及其屏幕坐标。 */
    fun findNode(
        pkg: String? = null,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): Pair<AccessibilityNodeInfo, Rect>? {
        var found: Pair<AccessibilityNodeInfo, Rect>? = null
        for (root in roots(pkg)) {
            walk(root, 0) { n, _ ->
                if (predicate(n)) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    found = n to r
                    false
                } else true
            }
            if (found != null) break
        }
        return found
    }

    /** 收集满足条件的所有节点及其屏幕坐标。 */
    fun findAllNodes(
        pkg: String? = null,
        limit: Int = 200,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): List<Pair<AccessibilityNodeInfo, Rect>> {
        val out = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        for (root in roots(pkg)) {
            walk(root, 0) { n, _ ->
                if (predicate(n)) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    out += n to r
                }
                out.size < limit
            }
        }
        return out
    }

    /** 向输入框写入文本（用于自动重登输入密码，日志中绝不打印内容）。 */
    fun setNodeText(node: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** 导出控件树（调试 / 适配用）。 */
    fun dumpTree(maxNodes: Int = 5000): String {
        val sb = StringBuilder()
        var count = 0
        val r = Rect()
        for (w in windows) {
            val root = w.root ?: continue
            sb.append("### window type=${w.type} layer=${w.layer} pkg=${root.packageName} title=${w.title}\n")
            walk(root, 0) { n, depth ->
                n.getBoundsInScreen(r)
                sb.append("  ".repeat(depth))
                    .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
                n.viewIdResourceName?.let { sb.append(" id=").append(it.substringAfter(":id/")) }
                n.text?.let { sb.append(" text=\"").append(it.toString().replace("\n", "\\n")).append('"') }
                n.contentDescription?.let { sb.append(" desc=\"").append(it.toString().replace("\n", "\\n")).append('"') }
                if (n.isClickable) sb.append(" [click]")
                if (n.isScrollable) sb.append(" [scroll]")
                sb.append(" ").append(r.toShortString()).append('\n')
                ++count < maxNodes
            }
        }
        return sb.toString()
    }

    private fun roots(pkg: String?): List<AccessibilityNodeInfo> {
        val list = windows.mapNotNull { it.root }
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
        return if (pkg == null) list else list.filter { it.packageName?.toString() == pkg }
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        depth: Int,
        visit: (AccessibilityNodeInfo, Int) -> Boolean
    ): Boolean {
        if (!visit(node, depth)) return false
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            if (!walk(c, depth + 1, visit)) return false
        }
        return true
    }

    // ---------------- 全局动作 ----------------

    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun lockScreen(): Boolean = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
}
