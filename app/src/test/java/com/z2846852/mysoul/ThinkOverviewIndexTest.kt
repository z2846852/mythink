package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ThinkOverviewIndexTest {
    @Test fun exactSourceDatesDeduplicateByNodeAndExcludeUnknown() {
        val graph=ThinkOverviewIndex.graph("""{"nodes":[{"id":"a","kind":"RECORD","sources":[{"date":"2026-01-01"},{"date":"2026-01-01"},{"date":"2026-01-02"}]},{"id":"b","lifeDate":"2026-01-01","kind":"TOPIC"},{"id":"c","date":"2026-01"},{"id":"a","date":"2026-01-03"}]}""")
        assertEquals(3,graph.total)
        assertEquals(1,graph.undated)
        assertEquals(listOf(0,1),graph.days[LocalDate.parse("2026-01-01")]!!.map{it.category})
        assertEquals(1,graph.days[LocalDate.parse("2026-01-02")]!!.size)
        assertEquals(ThinkLastTab.OVERVIEW,ThinkLastTab.restore(ThinkLastTab.main(8)))
        assertEquals(8,ThinkLastTab.mainIndex(ThinkLastTab.OVERVIEW))
    }
}
