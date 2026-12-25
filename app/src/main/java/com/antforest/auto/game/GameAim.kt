package com.antforest.auto.game

/** 同一目标消失后淘汰历史。手势完成只表示系统执行了手势，不代表游戏命中。 */
class GameAim(private val rain: Boolean) {
    private class Seen(val first: Long, var last: Long, var tap: Long = -1000, var attempts: Int = 0)

    private val seen = HashMap<Int, Seen>()

    fun update(scene: GameScene, now: Long) {
        seen.entries.removeAll { now - it.value.last > 105 }
        for (t in scene.targets) seen.getOrPut(t.id) { Seen(now, now) }.last = now
    }

    fun choose(scene: GameScene, now: Long, frameAge: Long): GameTarget? {
        if (!scene.active || frameAge > 95) return null
        var best: GameTarget? = null
        var priority = Float.NEGATIVE_INFINITY
        for (t in scene.targets) {
            val history = seen[t.id] ?: continue
            if (history.attempts >= 2 || now - history.tap < if (rain) 175L else 215L) continue
            val y = t.y + t.vy * (frameAge + 36L)
            if (rain && y !in 0.14f..0.88f) continue
            // 新目标优先。能量雨先收下方的球，地鼠先打较早出现的头像。
            val score = (if (rain) y else (now - history.first) / 1000f) - history.attempts * 2f
            if (score > priority) {
                priority = score
                best = t.copy(y = y)
            }
        }
        return best
    }

    fun sent(target: GameTarget, now: Long) {
        seen[target.id]?.let {
            it.tap = now
            it.attempts++
        }
    }
}
