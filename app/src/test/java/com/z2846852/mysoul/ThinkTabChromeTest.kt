package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class ThinkTabChromeTest {
    @Test fun volumeSnapshotsRequireCompatibleGenerationAndDateBuckets() {
        assertTrue(GalleryBrowseLayout.reusable("v","v",5,5,true))
        assertTrue(GalleryBrowseLayout.reusable("v","v",5,6,true))
        assertFalse(GalleryBrowseLayout.reusable("v","v2",5,6,true))
        assertFalse(GalleryBrowseLayout.reusable("v","v",5,4,true))
        assertFalse(GalleryBrowseLayout.reusable("v","v",5,6,false))
    }
    @Test fun sharedNavigationAndSelection() {
        val tabs = ThinkTabChrome.tabs
        assertEquals(listOf("概况", "日记", "图谱", "相册"), tabs.map { it.title })
        assertEquals(1, tabs.count { it.entry == ThinkLastTab.OVERVIEW && it.title == "概况" })
        assertEquals(ThinkLastTab.OVERVIEW, ThinkTabChrome.selected(ThinkLastTab.OVERVIEW))
        assertFalse(tabs.any { it.entry == "main:6" || it.title == "茧房" })
        assertEquals(1, tabs.count { it.entry == ThinkLastTab.main(3) && it.title == "图谱" })
        assertTrue(tabs.all { ThinkLastTab.valid(it.entry) })
        assertEquals(ThinkLastTab.GALLERY, ThinkTabChrome.selected(ThinkLastTab.COMPUTER))
        assertEquals(ThinkLastTab.GALLERY, ThinkTabChrome.selected(ThinkLastTab.BACKUP))
        assertEquals(ThinkLastTab.DIARY, ThinkTabChrome.selected(ThinkLastTab.CHRONICLE))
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
