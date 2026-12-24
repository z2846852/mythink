package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkLastTabTest {
    @Test fun validDestinations() {
        for (n in listOf(0, 2, 3, 4, 5, 7)) {
            assertTrue(ThinkLastTab.valid(ThinkLastTab.main(n)))
            assertEquals(n, ThinkLastTab.mainIndex(ThinkLastTab.main(n)))
        }
        // Persisted pre-migration Cocoon links remain valid, but open Cognition.
        assertTrue(ThinkLastTab.valid("main:6"))
        assertEquals(3, ThinkLastTab.mainIndex("main:6"))
        assertEquals("main:3", ThinkLastTab.main(ThinkLastTab.mainIndex("main:6")))
        for (tab in listOf(ThinkLastTab.GALLERY, ThinkLastTab.COMPUTER, ThinkLastTab.BACKUP)) {
            assertTrue(ThinkLastTab.valid(tab))
        }
        for (tab in listOf(null, "main:1", "main:-1", "main:999", "2", "main:02", "unknown")) {
            assertFalse(ThinkLastTab.valid(tab))
        }
        assertEquals(0, ThinkLastTab.mainIndex("2"))
    }
}
