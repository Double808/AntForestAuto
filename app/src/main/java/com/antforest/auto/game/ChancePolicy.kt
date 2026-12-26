package com.antforest.auto.game

/** 仅识别任务列表右侧的按钮。转盘本身不参与候选匹配。 */
internal object ChancePolicy {
    data class Box(val text: String, val x: Int, val y: Int, val width: Int, val height: Int)
    data class Action(val button: Box, val title: String, val seconds: Int) {
        val key get() = title + "|" + button.text
    }

    private val progress = Regex("""[(（](\d+)/(\d+)[)）]""")
    private val browseGame = Regex("""浏览30[sS秒][,，]?可得(?:1|一)次(?:抽奖)?机会""")
    private val claims = setOf("领取", "立即领取", "领取次数", "领取机会")
    private val forbidden = listOf("兑换", "消耗", "下单", "支付", "购买", "授权", "邀请", "分享",
        "抽大奖", "闯", "通关", "通过", "付费", "花费", "订阅", "捐赠", "充值", "开通", "绑定")

    enum class Theme(val marker: String) {
        SNOW("故宫文化公益林"), LANTERN("寻宝公益林")
    }

    fun theme(boxes: List<Box>): Theme? = if (!isPage(boxes)) null else
        Theme.entries.singleOrNull { theme -> boxes.any { it.text == theme.marker } }

    fun isPage(boxes: List<Box>) = boxes.any { it.text == "明细" } &&
        boxes.any { it.text.contains("次机会") || it.text.contains("一键连抽") } &&
        boxes.any { it.text.contains("抽奖机会") || it.text.contains("可得1次") || it.text.contains("更新任务") }

    fun actions(boxes: List<Box>, w: Int, h: Int): List<Action> {
        if (!isPage(boxes)) return emptyList()
        val header = boxes.first { it.text == "明细" }
        return boxes.mapNotNull { button ->
            val label = button.text
            if (label !in claims && label !in setOf("去看看", "去逛逛", "马上玩")) return@mapNotNull null
            if (button.x !in w * 74 / 100..w * 94 / 100 || button.width !in w / 12..w / 4 ||
                button.height !in w / 22..w / 9 || button.y < header.y + w / 13 ||
                button.y + button.height / 2 > h * 97 / 100) return@mapNotNull null
            val row = boxes.filter {
                it.x in w / 5..w * 7 / 10 && it.height > w / 45 &&
                    kotlin.math.abs(it.y - button.y) < w * 8 / 100
            }.sortedBy { it.y }
            val title = row.filter { it.y < button.y }.sortedBy { it.x }.joinToString("") { it.text }
            if (title.isBlank()) return@mapNotNull null
            val detail = row.firstOrNull { it.y > button.y }?.text ?: return@mapNotNull null
            if (forbidden.any { it in title || it in detail }) return@mapNotNull null
            if ("次机会" !in detail && "次抽奖" !in detail) return@mapNotNull null
            val count = progress.find(title)?.groupValues
            val seconds = when {
                label in claims -> 0
                count != null && count[1] == count[2] -> return@mapNotNull null
                label == "马上玩" -> if (browseGame.matches(detail)) 40 else return@mapNotNull null
                else -> DailyRewardsPolicy.parseDwellSeconds(detail) + 2
            }
            Action(button, title, seconds)
        }.distinctBy { it.key }.sortedBy { if (it.seconds == 0) 0 else 1 }
    }
}
