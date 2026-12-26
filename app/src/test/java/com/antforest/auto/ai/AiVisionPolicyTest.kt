package com.antforest.auto.ai

import com.antforest.auto.data.AiUsageFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiVisionPolicyTest {

    @Test
    fun normalizesLocalAndRemoteOpenAiEndpoints() {
        assertEquals(
            "http://192.168.1.10:8080/v1/chat/completions",
            AiVisionPolicy.normalizeChatCompletionsUrl("http://192.168.1.10:8080")
        )
        assertEquals(
            "http://192.168.1.10:8080/v1/chat/completions",
            AiVisionPolicy.normalizeChatCompletionsUrl("192.168.1.10:8080/v1/")
        )
        assertEquals(
            "https://gw.example.com/v1/chat/completions",
            AiVisionPolicy.normalizeChatCompletionsUrl("https://gw.example.com/v1/chat/completions")
        )
        assertEquals("", AiVisionPolicy.normalizeChatCompletionsUrl("   "))
    }

    @Test
    fun enforcesSensitiveScreenAndDangerousActionGuardrails() {
        assertTrue(AiVisionPolicy.isSensitiveScreen(listOf("支付宝", "请输入支付密码")))
        assertTrue(AiVisionPolicy.isSensitiveScreen(listOf("拖动滑块完成安全验证")))
        assertFalse(AiVisionPolicy.isSensitiveScreen(listOf("蚂蚁森林", "领奖励", "我的活力值")))

        assertTrue(AiVisionPolicy.isDangerousTarget("去下单"))
        assertTrue(AiVisionPolicy.isDangerousTarget("完成1笔话费充值"))
        assertFalse(AiVisionPolicy.isDangerousTarget("逛支付宝会员中心"))
        assertFalse(AiVisionPolicy.isDangerousTarget("去森林寻宝抽1t能量"))
    }

    @Test
    fun parsesUsageFromStandardAndInputOutputSchemas() {
        val std = """{"id":"1","usage":{"prompt_tokens":812,"completion_tokens":45,"total_tokens":857}}"""
        assertEquals(AiVisionPolicy.TokenUsage(812, 45, 857), AiVisionPolicy.parseUsage(std))

        val alt = """{"usage":{"input_tokens":500,"output_tokens":30}}"""
        assertEquals(AiVisionPolicy.TokenUsage(500, 30, 530), AiVisionPolicy.parseUsage(alt))
    }

    @Test
    fun parsesActionAndRewardTaskJsonWithThinkTagsAndCodeFences() {
        val fenced = """
            <think>先观察弹窗按钮，2号是关闭。</think>
            ```json
            {"action":"tap","id":2,"reason":"关闭无关弹窗"}
            ```
        """.trimIndent()
        assertEquals(
            AiVisionPolicy.ActionDecision.Tap(2, "关闭无关弹窗"),
            AiVisionPolicy.parseActionDecision(fenced, setOf(1, 2, 3))
        )
        assertNull(AiVisionPolicy.parseActionDecision(fenced, setOf(1, 3)))

        val taskJson = """{"action":"run","id":1,"title":"去森林寻宝抽1t能量","external":false,"mini_game":false,"treasure":true,"dwell":15,"reason":"进页退出即可"}"""
        val pick = AiVisionPolicy.parseRewardTaskPick(taskJson, setOf(1, 2))!!
        assertEquals(1, pick.id)
        assertEquals("去森林寻宝抽1t能量", pick.title)
        assertTrue(pick.isTreasure)
        assertEquals(6, pick.dwellSeconds)

        // 本地硬护栏：即便模型误选下单任务也被拒绝
        val dangerJson = """{"action":"run","id":2,"title":"1分起团茶咖去下单","external":false,"mini_game":false,"treasure":false,"dwell":16,"reason":"便宜"}"""
        assertNull(AiVisionPolicy.parseRewardTaskPick(dangerJson, setOf(1, 2)))
    }

    @Test
    fun parsesStepsAndFormatsTokens() {
        assertEquals(2, AiVisionPolicy.parseStepsNumber("""{"steps":2}"""))
        assertEquals(0, AiVisionPolicy.parseStepsNumber("剩余次数为 0"))
        assertNull(AiVisionPolicy.parseStepsNumber("""{"steps":null}"""))

        assertEquals("950", AiUsageFormatter.formatTokens(950))
        assertEquals("1,234", AiUsageFormatter.formatTokens(1_234))
        assertEquals("12.5K", AiUsageFormatter.formatTokens(12_500))
        assertEquals("1.25M", AiUsageFormatter.formatTokens(1_250_000))
    }
}
