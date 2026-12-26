package com.antforest.auto.ui

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayTimeTest {
    @Test
    fun maturityUsesLocalDateAcrossMidnight() {
        val instant = Instant.parse("2026-12-31T16:01:02Z").toEpochMilli()
        assertEquals("1月1日 00:01:02", DisplayTime.maturity(instant, ZoneId.of("Asia/Shanghai")))
        assertEquals("12月31日 16:01:02", DisplayTime.maturity(instant, ZoneId.of("UTC")))
    }

    @Test
    fun loginWindowSupportsMidnightAndRejectsEmptyOrInvalidValues() {
        assertTrue(DisplayTime.validWindow("06:45", "08:30"))
        assertTrue(DisplayTime.validWindow("23:30", "07:30"))
        assertFalse(DisplayTime.validWindow("07:30", "07:30"))
        assertFalse(DisplayTime.validWindow("25:00", "07:30"))
        assertFalse(DisplayTime.validWindow("07:00", ""))
    }
}
