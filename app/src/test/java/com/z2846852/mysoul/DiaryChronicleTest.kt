package com.z2846852.mysoul

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DiaryChronicleTest {
    private val today=LocalDate.parse("2026-12-25")
    private fun row(date:LocalDate?,kind:String,title:String=kind)=SoulTimeline.Item(date,kind,title,""){}
    @Test fun exactDateNeverOpensOtherDaysOrUnknown(){
        val all=listOf(row(today,"日记"),row(today,"AI 日记"),row(today.minusDays(1),"日记"),row(null,"碎碎念"))
        val out=SoulTimeline.page(all,"2026-12-25","全部",today,0)
        assertEquals(2,out.records);assertEquals(1,out.days)
        assertEquals(setOf("日记","AI 日记"),out.groups.single().records.map{it.kind}.toSet())
        assertEquals(0,SoulTimeline.page(all,"2026-02-30","全部",today,0).records)
        assertEquals(1,SoulTimeline.page(all,today.toString(),"AI 日记",today,0).records)
        assertEquals(1,SoulTimeline.page(all,"无日期","碎碎念",today,0).records)
    }
    @Test fun busyDaysRemainBoundedWithoutLosingOrDoublingAnyRecord(){
        val all=(0..52).map{row(today,"碎碎念","r$it")}+row(today.minusDays(1),"财务","计划")+row(null,"认知","日期未知")
        val pages=(0..2).map{SoulTimeline.page(all,"全部日期","全部",today,it)}
        assertEquals(listOf(24,24,7),pages.map{p->p.groups.sumOf{it.records.size}})
        assertEquals(all.map{it.title},pages.flatMap{p->p.groups.flatMap{it.records}}.map{it.title})
        assertFalse(pages[0].groups.first().continued);assertTrue(pages[1].groups.first().continued)
        assertEquals(2,SoulTimeline.page(all,"全部日期","全部",today,15).index)
        assertEquals(0,SoulTimeline.page(all,"2020 年","全部",today,15).index)
    }
    @Test fun readingDoesNotOpenOrMutateAnyItemUntilChosen(){
        var opened=""
        val items=listOf("x","y").map{id->SoulTimeline.Item(today,"日记",id,""){opened=id}}
        val result=SoulTimeline.page(items,"全部日期","全部",today,0)
        assertEquals("",opened)
        result.groups.single().records[1].open()
        assertEquals("y",opened)
    }
    @Test fun yearlyRecallDoesNotTreatFuturePlansAsPast(){
        val items=listOf(row(today,"日记"),row(today.plusYears(1),"财务","计划"),row(today.minusYears(2),"AI 日记"))
        val out=SoulTimeline.page(items,"那年今日","全部",today,0)
        assertEquals("AI 日记",out.groups.single().records.single().kind)
    }
}
