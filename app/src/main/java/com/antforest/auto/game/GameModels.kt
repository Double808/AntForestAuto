package com.antforest.auto.game

/** 归一化屏幕坐标，速度单位为屏高/毫秒。 */
data class GameTarget(val id: Int, val x: Float, val y: Float, val vy: Float = 0f)
data class GameScene(val active: Boolean, val targets: List<GameTarget> = emptyList())
