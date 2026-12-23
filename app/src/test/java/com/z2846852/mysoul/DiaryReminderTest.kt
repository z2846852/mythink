package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class DiaryReminderTest {
    @Test fun beforeEleven() {
        assertEquals(ZonedDateTime.parse("2026-12-23T23:00:00+08:00[Asia/Shanghai]"),
            DiaryReminder.nextTime(ZonedDateTime.parse("2026-12-23T22:59:00+08:00[Asia/Shanghai]")))
    }
    @Test fun afterEleven() {
        assertEquals(ZonedDateTime.parse("2026-12-24T23:00:00+08:00[Asia/Shanghai]"),
            DiaryReminder.nextTime(ZonedDateTime.parse("2026-12-23T23:00:00+08:00[Asia/Shanghai]")))
    }
}
