package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AtlasRawTest {
    private val raw="示例甲对应示例乙"
    private val text="""{"nodes":[{"title":"甲","topic":"演示","summary":"第一项","quote":"示例甲"},{"title":"乙","topic":"演示","summary":"第二项","quote":"示例乙"}],"edges":[{"from":"甲","to":"乙","label":"对应"}]}"""
    @Test fun rejectUnquotedAndDangling(){
        for(s in listOf(text.replace("示例甲","不存在"),text.replace("乙","甲"),text.replace("\"to\":\"乙\"","\"to\":\"丙\""))){
            assertTrue(runCatching{AtlasRaw.checked(raw,s)}.isFailure)
        }
    }
    @Test fun onlyReviewedItemsReachGraph(){
        val pending=JSONObject().put("id","one").put("date","2000-01-01").put("raw",raw)
        val batches=JSONArray().put(pending)
        fun graph()=AtlasRaw.merge(JSONObject().put("nodes",JSONArray()).put("edges",JSONArray()),batches)
        assertEquals(0,graph().getJSONArray("nodes").length())
        pending.put("result",AtlasRaw.checked(raw,text))
        val g=graph()
        val ids=g.getJSONArray("nodes").objects().map{it.getString("id")}.toSet()
        assertEquals(4,ids.size)
        val edges=g.getJSONArray("edges")
        assertEquals(5,edges.length())
        for(i in 0 until edges.length()){
            val e=edges.getJSONArray(i)
            assertTrue(e.getString(0) in ids && e.getString(1) in ids)
        }
        assertEquals("z2846852/mydiary",AtlasJournal.REPO)
    }
}
