package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ThisDayReplayPlanTest {
    @Test fun onlyUsesExactPastDatesIncludingLeapDays(){
        assertEquals(listOf(LocalDate.of(2020,2,29)),ThisDayReplayPlan.photoDates(LocalDate.of(2024,2,29),6))
        assertEquals(listOf(LocalDate.of(2025,12,6),LocalDate.of(2024,12,6)),
            ThisDayReplayPlan.photoDates(LocalDate.of(2026,12,6),2))
    }
    @Test fun alternatesMediaAndIncludesDatesWithOnlyOneSource(){
        val recent=LocalDate.of(2025,12,6);val old=recent.minusYears(1)
        assertEquals(listOf("d1","p1","d2","p2","d3","p3","p4","older"),ThisDayReplayPlan.interleave(
            mapOf(recent to listOf("d1","d2","d3")),mapOf(recent to listOf("p1","p2","p3","p4"),old to listOf("older"))))
    }
    @Test fun noSampleLimitForBusyDays(){
        val day=LocalDate.of(2025,12,26)
        for(n in listOf(0,1,26,61,500)){
            val entries=(1..n).map{"entry-"+it}
            val photos=(1..n).map{"image-"+it}
            val rows=ThisDayReplayPlan.interleave(mapOf(day to entries),mapOf(day to photos))
            assertEquals(entries.zip(photos).flatMap{listOf(it.first,it.second)},rows)
            assertEquals(photos,ThisDayReplayPlan.interleave(emptyMap(),mapOf(day to photos)))
            assertEquals(entries,ThisDayReplayPlan.interleave(mapOf(day to entries),emptyMap()))
        }
    }
}
