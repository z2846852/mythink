package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkTabChromeTest {
    @Test fun sharedNavigationAndSelection() {
        val tabs = ThinkTabChrome.tabs
        assertEquals(listOf("时间线", "日记", "相册", "备份", "认知", "财务", "TXT"), tabs.map { it.title })
        assertFalse(tabs.any { it.entry == "main:6" || it.title == "茧房" })
        assertEquals(1, tabs.count { it.entry == ThinkLastTab.main(3) && it.title == "认知" })
        assertTrue(tabs.all { ThinkLastTab.valid(it.entry) })
        assertEquals(ThinkLastTab.GALLERY, ThinkTabChrome.selected(ThinkLastTab.COMPUTER))
        assertEquals(ThinkLastTab.BACKUP, ThinkTabChrome.selected(ThinkLastTab.BACKUP))
    }

    @Test fun fingerUpEntersImmersiveAndFingerDownRestoresControls() {
        assertEquals(true, ThinkImmersiveGesture.target(3f, -80f, 44f))
        assertEquals(false, ThinkImmersiveGesture.target(3f, 80f, 44f))
    }

    @Test fun ignoresShortOrNonVerticalDrags() {
        assertNull(ThinkImmersiveGesture.target(3f, 20f, 44f))
        assertNull(ThinkImmersiveGesture.target(3f, -20f, 44f))
        assertNull(ThinkImmersiveGesture.target(90f, 50f, 44f))
    }
}
