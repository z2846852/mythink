package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumIngestPreviewTest {
    @Test fun currentItemUsesRelativeFolderAndKeepsTrialSeparate() {
        val movie = IngestPreviewItem("content://media/synthetic/1", "海滩.mp4",
            "Movies/Thailand/Trip/海滩.mp4", false, false)
        assertEquals("Movies/Thailand/Trip", movie.folder)
        assertFalse(movie.image)
        val trial = IngestPreviewItem("content://media/synthetic/2", "sample.png",
            "手动试传/sample.png", true, true)
        assertEquals("手动试传", trial.folder)
        assertTrue(trial.trial)
        assertEquals("相册根目录",
            IngestPreviewItem("content://media/synthetic/3", "sample.png", "sample.png", true, false).folder)
    }

    @Test fun currentItemIsNotRedecodedOnByteProgressAndFastItemsDoNotAccumulate() {
        val gate = AlbumPreviewGate<Any>()
        val first = Any()
        assertTrue(gate.show(first, 0))
        assertNull(gate.begin(349))
        val load = gate.begin(350)!!
        assertSame(first, load.item)
        assertFalse(gate.show(first, 400))
        assertNull(gate.begin(800))
        assertTrue(gate.finish(load))
        assertNull(gate.begin(1_000))
        gate.show(Any(), 1_000)
        assertNull(gate.begin(1_100))
        val last = Any()
        gate.show(last, 1_200)
        assertNull(gate.begin(1_400))
        assertSame(last, gate.begin(1_550)?.item)
    }

    @Test fun pausedOrChangedItemRejectsResultsEvenWhenDecoderIgnoresCancellation() {
        val gate = AlbumPreviewGate<Any>()
        val first = Any()
        gate.show(first, 0)
        val stale = gate.begin(400)!!
        assertTrue(gate.show(null, 500))
        gate.show(first, 700)
        assertNull(gate.begin(1_200))
        assertFalse(gate.finish(stale))
        val retry = gate.begin(1_200)!!
        assertFalse(gate.finish(stale))
        assertTrue(gate.finish(retry))
    }

    @Test fun decodeCadenceIsStrictlyBoundEvenAfterInstantCompletion() {
        val gate = AlbumPreviewGate<Any>(stableMs = 0)
        gate.show(Any(), 0)
        assertTrue(gate.finish(checkNotNull(gate.begin(0))))
        gate.show(Any(), 1)
        assertNull(gate.begin(749))
        assertNotNull(gate.begin(750))
    }
}
