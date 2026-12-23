package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class IndexedDiaryTest {
    @Test fun indexAndYearVolumesKeepOriginalOffsets(){
        val text="\uFEFF【回填索引｜更新】\r\n| 进度 |\r\n\r\n"+
            "【卷｜2024年】\r\n【日记｜2024-01-01｜「AI 自动生成」甲】\r\n内容甲\r\n"+
            "【卷｜2025年】\r\n【日记｜2025-02-01｜乙】\r\n内容乙\r\n"+
            "【日记｜2025-02-01｜丙】\r\n内容丙"
        val parsed=DiaryFormat.parse(text)
        assertEquals(listOf("2024年","2025年"),parsed.volumes.map{it.title})
        assertEquals("索引",parsed.sections.first().kind)
        assertEquals(text,parsed.sections.joinToString(""){text.substring(it.start,it.end)})
        val es=DiaryIndex.entries(mapOf("AI日记" to text))
        assertEquals(listOf("内容甲","内容乙","内容丙"),es.map{it.body.trim()})
        assertEquals(2,DiaryIndex.daily(es).size)
        assertEquals("丙",DiaryDirectory.order(parsed.sections,true).first{it.chapter}.title)
        assertFalse(DiaryFormat.canEdit("AI日记",text))
        assertFalse(DiaryFormat.canEdit("AI日记",text.substringAfter("| 进度 |\r\n\r\n")))
        assertTrue(DiaryFormat.canEdit("梦","【卷｜示例】\n"))
    }

    @Test fun largeIndexedBookKeepsEveryChapter(){
        val text=buildString {
            append("【回填索引｜示例】\n说明\n")
            for(year in 2021..2023){
                append("【卷｜"+year+"年】\n")
                repeat(210){append("【日记｜"+year+"-12-01｜题"+it+"】\n文\n")}
            }
        }
        val entries=DiaryIndex.entries(mapOf("AI日记" to text))
        assertEquals(630,entries.size)
        assertTrue(entries.all{it.date!=null&&it.body.trim()=="文"})
    }
}
