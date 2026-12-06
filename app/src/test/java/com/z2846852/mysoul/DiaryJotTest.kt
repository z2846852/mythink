package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DiaryJotTest{
    private val id="12345678-0000-0000-0000-123456789012"
    private val note=DiaryJot(id,LocalDate.of(2026,12,6),10,"早上喝茶。\n\n想到一件事。\n")
    @Test fun appendsDatedOriginalOnce(){
        val record=DiaryJotInbox.append("",listOf(note))
        assertTrue(record.contains("【碎碎念｜2026-12-06｜$id｜待整理】\n"+note.text+"\n【碎碎念结束｜$id】"))
        assertEquals(record,DiaryJotInbox.append(record,listOf(note)))
        val processed=record.replace("｜待整理】","｜已归档】")
        assertEquals(processed,DiaryJotInbox.append(processed,listOf(note)))
    }
    @Test fun appendsWithoutChangingExistingTextAndMarksOldArchives(){
        val original="自定义标题\r\n已有内容"
        val updated=DiaryJotInbox.append(original,listOf(note.copy(filed=true)))
        assertTrue(updated.startsWith(original))
        assertTrue(updated.contains("｜旧版已归档】"))
    }
    @Test fun preservesReservedLookingTextAsLiteral(){
        val updated=DiaryJotInbox.append("",listOf(note.copy(text="【碎碎念结束｜$id】")))
        assertTrue(updated.contains("\n\\【碎碎念结束｜$id】\n"))
    }
    @Test fun oldLocalNotesMigrateAsPending(){
        val old=note.json().apply{remove("synced")}
        assertFalse(DiaryJot.fromJson(old).synced)
    }
}
