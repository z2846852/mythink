package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkLastTabTest {
    @Test fun restoringTabsKeepsHistoryAndFallsBackFromMovedTools() {
        listOf("main:0", "main:2", "main:3", "main:4", "main:5", ThinkLastTab.GALLERY, ThinkLastTab.COMPUTER)
            .forEach { assertEquals(it, ThinkLastTab.restoredEntry(it)) }
        listOf(null, "main:6", "main:7", ThinkLastTab.BACKUP, "unknown")
            .forEach { assertEquals("main:0", ThinkLastTab.restoredEntry(it)) }
        assertTrue(ThinkLastTab.valid("main:6"))
        assertTrue(ThinkLastTab.valid("main:7"))
        assertTrue(ThinkLastTab.valid(ThinkLastTab.BACKUP))
    }

    @Test fun validDestinations() {
        for (n in listOf(0, 2, 3, 4, 5, 6, 7)) {
            assertTrue(ThinkLastTab.valid(ThinkLastTab.main(n)))
            assertEquals(n, ThinkLastTab.mainIndex(ThinkLastTab.main(n)))
        }
        for (tab in listOf(ThinkLastTab.GALLERY, ThinkLastTab.COMPUTER, ThinkLastTab.BACKUP)) {
            assertTrue(ThinkLastTab.valid(tab))
        }
        for (tab in listOf(null, "main:1", "main:-1", "main:999", "2", "main:02", "unknown")) {
            assertFalse(ThinkLastTab.valid(tab))
        }
        assertEquals(0, ThinkLastTab.mainIndex("2"))
    }
}
