package com.antforest.auto.collect

import android.content.Context
import com.antforest.auto.data.Config
import com.antforest.auto.data.DoubleClickMode

/**
 * 双击卡激活与「一键收」二次复查纯策略。
 */
object DoubleClickPolicy {

    fun detectActive(mode: DoubleClickMode, texts: List<String>): Boolean =
        when (mode) {
            DoubleClickMode.ON -> true
            DoubleClickMode.OFF -> false
            DoubleClickMode.AUTO -> texts.any { it.contains("双击卡") && !it.contains("已过期") }
        }

    fun detectActive(ctx: Context, texts: List<String>): Boolean =
        detectActive(Config.doubleClickModeEnum(ctx), texts)

    /**
     * 第 1 次点击「一键收」后，只要模式不是 OFF，均复查按钮是否仍在：
     * 兼容通知栏被「我的森林消息」覆盖导致的 AUTO 漏判。
     */
    fun shouldVerifySecondOneKey(doubleClickActive: Boolean, mode: DoubleClickMode): Boolean =
        doubleClickActive || mode != DoubleClickMode.OFF
}
