package com.z2846852.mysoul

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiaryJotTest{
    private fun payload(vararg parts:Triple<String,String,String>)=JSONObject().put("parts",JSONArray(parts.map{(b,t,s)->
        JSONObject().put("book",b).put("title",t).put("text",s)
    })).toString()
    @Test fun splitKeepsVerbatimTextAndOriginalDate(){
        val text="梦见海水。\n\n今天散步。"
        val parts=DiaryJotPlan.parse(text,payload(Triple("梦","海", "梦见海水。"),Triple("杂记","散步","今天散步。")))
        assertEquals(listOf("梦","杂记"),parts.map{it.book})
        val day=LocalDate.of(2026,12,6)
        val out=DiaryJotPlan.append("【卷｜旧卷】\n\n【日记｜20201201｜旧内容】\n\n旧有正文\n",day,listOf(parts[0]))
        val chapters=DiaryFormat.parse(out).sections.filter{it.chapter}
        assertEquals(2,chapters.size)
        assertEquals(day,DiaryFormat.dateOf(chapters.last().date))
        assertEquals("梦见海水。",DiaryFormat.displayBody(out,chapters.last()).trim())
        assertEquals("旧有正文",DiaryFormat.displayBody(out,chapters.first()).trim())
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsOmittedSource(){
        DiaryJotPlan.parse("第一段。第二段。",payload(Triple("梦","第一","第一段。")))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsChangedSource(){
        DiaryJotPlan.parse("今天散步。",payload(Triple("杂记","散步","今天跑步。")))
    }
}
