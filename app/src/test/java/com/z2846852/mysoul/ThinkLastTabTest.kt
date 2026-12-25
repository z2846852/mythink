package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkLastTabTest {
    @Test fun currentDestinationsAndTheirParents() {
        assertEquals(2, ThinkLastTab.mainIndex(null))
        assertEquals(0, ThinkLastTab.mainIndex("main:0"))
        assertEquals(2, ThinkLastTab.mainIndex("main:2"))
        assertEquals(3, ThinkLastTab.mainIndex("main:3"))
        assertEquals(4, ThinkLastTab.mainIndex("main:4"))
        assertEquals(ThinkLastTab.DIARY, ThinkLastTab.restore("main:4"))
        assertEquals(ThinkLastTab.DIARY, ThinkLastTab.restore("invalid"))
        assertEquals(ThinkLastTab.DIARY, ThinkLastTab.parent("main:0"))
        assertEquals(ThinkLastTab.GALLERY, ThinkLastTab.parent(ThinkLastTab.COMPUTER))
    }
    @Test fun upgradeRedirectsRetiredDestinationsWithoutOpeningTheirScreens() {
        val cases=mapOf("main:5" to ThinkLastTab.GRAPH, "main:6" to ThinkLastTab.GRAPH,
            "main:7" to ThinkLastTab.DIARY, ThinkLastTab.BACKUP to ThinkLastTab.GALLERY)
        for((old,destination) in cases) {
            assertTrue(ThinkLastTab.valid(old))
            assertEquals(destination, ThinkLastTab.canonical(old))
            assertEquals(destination, ThinkLastTab.canonical(ThinkLastTab.canonical(old)))
        }
        for(key in listOf(null,"main:1","main:-1","main:999","2","main:02","unknown"))
            assertFalse(ThinkLastTab.valid(key))
    }
}
