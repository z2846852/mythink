package com.z2846852.mysoul

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class GalleryTagOrderTest {
    @Test fun pinsWrapEachSortAndFrequencyIsDifferentFromMatchCount(){
        val pin=GalleryTagOrder.Rank(-1,0,0,"Pinned")
        val bottom=GalleryTagOrder.Rank(1,999,999,"Last")
        val frequent=GalleryTagOrder.Rank(0,30,3,"Used")
        val commonImage=GalleryTagOrder.Rank(0,2,80,"Forest")
        val entries=listOf(bottom,frequent,pin,commonImage)
        assertEquals(listOf(pin,frequent,commonImage,bottom),
            entries.sortedWith(GalleryTagOrder.comparator(GalleryTagOrder.Mode.FREQUENT)))
        assertEquals(listOf(pin,commonImage,frequent,bottom),
            entries.sortedWith(GalleryTagOrder.comparator(GalleryTagOrder.Mode.MATCHES)))
    }
    @Test fun officialLabelsEachHaveBothLanguages(){
        val name="src/main/assets/gallery-model-labels.tsv"
        val path=listOf(File(name),File("app",name)).first{it.isFile}
        val rows=path.readLines().map{it.split('\t')}
        assertEquals(430,rows.size)
        assertEquals(430,rows.map{it[0].toInt()}.toSet().size)
        assertTrue(rows.all{it.size==3&&it[1].isNotBlank()&&it[2].any{c->c in '\u4e00'..'\u9fff'}})
    }
}
