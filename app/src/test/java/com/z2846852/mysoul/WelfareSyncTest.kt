package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WelfareSyncTest {
    @Test
    fun independentLocalAndRemoteEditsSurvivePull() {
        val base = WelfareSync.State(setOf(4), mapOf(8 to "old"))
        val local = WelfareSync.State(setOf(4, 1), mapOf(8 to "local", 9 to "mine"))
        val remote = WelfareSync.State(setOf(2), mapOf(8 to "old", 10 to "theirs"))
        assertEquals(
            WelfareSync.State(setOf(1, 2), mapOf(8 to "local", 9 to "mine", 10 to "theirs")),
            WelfareSync.merge(base, local, remote),
        )
    }

    @Test
    fun divergentSameNoteEditsDoNotSelectAWinner() {
        val base = WelfareSync.State(notes = mapOf(8 to "old"))
        val local = WelfareSync.State()
        val remote = WelfareSync.State(notes = mapOf(8 to "changed remotely"))
        assertThrows(WelfareSync.Conflict::class.java) { WelfareSync.merge(base, local, remote) }
    }

    @Test
    fun sameRevisionFromBothDevicesDoesNotConflict() {
        val changed = WelfareSync.State(notes = mapOf(8 to "same"))
        assertEquals(changed, WelfareSync.merge(WelfareSync.State(), changed, changed))
    }
}
