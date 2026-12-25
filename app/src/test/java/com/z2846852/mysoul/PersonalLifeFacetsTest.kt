package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PersonalLifeFacetsTest {
    private val zone=ZoneId.of("UTC")
    private val day=LocalDate.of(2026,1,2)
    private val p=PersonalLifeFacets
    private fun snap(day:Long,cat:List<WelfareCatalog.Option> = WelfareCatalog.options,
        selected:Set<Int> = emptySet(),notes:Map<Int,String> = emptyMap())=
        WelfareHistory.Snapshot(day*86400000,cat,selected,notes)

    @Test fun neverTreatAvailableCatalogAsPersonallyChosen() {
        assertEquals(100,WelfareCatalog.options.size)
        assertTrue(p.welfare(listOf(snap(1)),snap(2),zone).isEmpty())
        val blank=p.overlay(null,PersonalLifeFacets.Snapshot(emptyList()))
        assertEquals(0,JSONObject(blank).getJSONArray("nodes").length())
    }

    @Test fun intentionalRecordOnlyAndDistinctRevisionsOfReusedCatalogNumber() {
        val old=WelfareCatalog.Option(3,"旧域","同名","一")
        val fresh=WelfareCatalog.Option(3,"新域","同名","二")
        val history=listOf(snap(1,listOf(old),setOf(3)),snap(2,listOf(old)),
            snap(3,listOf(fresh),notes=mapOf(3 to "local note")))
        val rows=p.welfare(history,snap(0,listOf(fresh),notes=mapOf(3 to "latest")),zone)
        assertEquals(2,rows.size);assertEquals(2,rows.map{it.key}.distinct().size)
        assertEquals(setOf("过去","现在"),rows.map{it.phase}.toSet())
        assertTrue(rows.first{it.phase=="过去"}.refs.any{"无点亮" in it.quote})
        assertTrue(rows.first{it.phase=="现在"}.refs.any{"latest" in it.quote})
        assertEquals(rows.map{it.key},p.welfare(history,snap(0,listOf(fresh),notes=mapOf(3 to "edited")),zone).map{it.key})
    }

    @Test fun datedForecastRemainsAPlanAfterItsDateAndUndatedSourceRemainsUndated() {
        val forecast=FinanceDiary.Evidence("引用",day.minusDays(1),true,"预计支出 70 元","本机草稿")
        val undated=forecast.copy(date=null,planned=false,text="原文70元")
        val upcoming=forecast.copy(date=day.plusDays(1))
        val rows=p.finance(emptyList(),listOf(forecast,forecast,upcoming,undated),day)
        assertEquals(3,rows.size)
        assertEquals(setOf("时间未注明","过去","将来"),rows.map{it.phase}.toSet())
        assertTrue(rows.filter{"计划" in it.title}.all{"实际结果未确认" in it.summary})
        assertTrue(rows.all{it.refs.single().locator.contains("引用")})
    }

    @Test fun actualLedgerIdentityAndIsolatedPrivatePayload() {
        val e=FinanceLedger.Entry("005d9708-f452-4857-9c85-a150ab54bf20",day,FinanceLedger.Kind.TRANSFER,3741,"fixture A","fixture B","PRIVATE_SENTINEL")
        val b="【卷｜卷】\n【日记｜无｜财务流水】\n\n"
        val raw=FinanceLedger.append(b,e);val rows=p.finance(FinanceLedger.read(raw),emptyList(),day)
        val original=JSONObject().put("origin","My Diary").put("nodes",JSONArray().put(JSONObject().put("id","up").put("title","个人财务").put("kind","TOPIC")))
            .put("edges",JSONArray()).toString()
        val overlay=JSONObject(p.overlay(original,PersonalLifeFacets.Snapshot(rows,listOf("LOCAL_WARNING"))))
        val src=overlay.getJSONArray("nodes").objects().single{it.optString("lifeFacet")=="财务"}
        assertEquals("RECORD",src.getString("kind"));assertEquals("现在",src.getString("lifePhase"))
        assertTrue(src.getJSONArray("sources").toString().contains(e.id));assertTrue(src.toString().contains("37.41 元"))
        assertTrue(overlay.toString().contains("PRIVATE_SENTINEL"))
        assertEquals(2,overlay.getJSONArray("edges").length())
        p.stripFromShared(overlay)
        assertFalse(overlay.toString().contains("PRIVATE_SENTINEL"));assertFalse(overlay.toString().contains("LOCAL_WARNING"))
        assertEquals(JSONObject(original).getJSONArray("nodes").toString(),overlay.getJSONArray("nodes").toString())
        assertEquals(0,overlay.getJSONArray("edges").length());assertEquals(listOf(e),FinanceLedger.read(raw))
    }
}
