package com.antforest.auto

import org.junit.Assert.*
import org.junit.Test

class GameLabelsTest {
    @Test fun invitationIsNotAStartButton() {
        val invite = "送好友机会，再来一场能量雨"
        assertTrue(GameLabels.rainInvite(invite))
        assertFalse(GameLabels.rainStart(invite))
        assertFalse(GameLabels.rainInvite("能量雨赠送好友呢称(留空送首"))
        assertTrue(GameLabels.rainStart("再来一场！"))
        assertTrue(GameLabels.rainStart("去开启"))
    }

    @Test fun sendActionIsNotAnInvitationEntry() {
        assertTrue(GameLabels.sendButton("送TA机会"))
        assertFalse(GameLabels.rainInvite("送TA机会"))
        assertFalse(GameLabels.sendButton("已赠送"))
    }

    @Test fun autoStartNeedsLiveTimer() {
        assertTrue(GameLabels.moleRunning(listOf("剩余时间", "00：13")))
        assertFalse(GameLabels.moleRunning(listOf("返回蚂蚁森林")))
        assertFalse(GameLabels.moleRunning(listOf("剩余时间 00:00")))
    }

    @Test fun readCounter() {
        assertEquals(0, GameLabels.steps(listOf("×0")))
        assertEquals(12, GameLabels.steps(listOf("Go!", "x 12")))
        assertNull(GameLabels.steps(listOf("×0", "×1")))
    }

    @Test fun stalledPatrolStopsEvenWithMissingFrames() {
        val p = PatrolProgress()
        repeat(3) { assertTrue(p.canRoll(2)) }
        assertTrue(p.canRoll(1))
        assertTrue(p.canRoll(null))
        assertTrue(p.canRoll(1))
        assertFalse(p.canRoll(1))
        assertFalse(PatrolProgress().canRoll(0))
    }
}
