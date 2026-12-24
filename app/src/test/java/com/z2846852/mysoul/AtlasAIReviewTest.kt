package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AtlasAIReviewTest {
    private fun node()=JSONObject("""{"id":"sample","kind":"CLAIM","title":"合成🙂","status":"冲突","sources":[{"locator":"example","quote":"source","weight":1.5}]}""")
    private fun graph(n:JSONObject)=JSONObject().put("nodes",JSONArray().put(n))
    private fun row(n:JSONObject,id:String="ai1",status:String="FALSE_POSITIVE",time:String="2026-01-01T00:00:00Z",
                    human:String=AtlasAIReview.humanContext(n))=JSONObject()
        .put("event_id",id).put("node_id","sample").put("status",status).put("reviewed_at",time)
        .put("model","synthetic-model-for-test").put("graph_sha","a".repeat(40))
        .put("evidence_fingerprint",AtlasAIReview.fingerprint(n)).put("human_event_id",human)
        .put("basis","synthetic review basis").put("evidence",JSONArray().put(JSONObject().put("locator","example").put("quote","source")))
    private fun parse(vararg rows:JSONObject)=AtlasAIReview.parse(JSONObject().put("schema_version",1).put("events",JSONArray(rows.toList())).toString())
    @Test fun fingerprintIsCrossLanguageAndIgnoresDisplayFields(){
        val n=node()
        assertEquals("55c04a6128e0c7f11f816c9cca59845e4fb5f27d69823c2aff9f3678de6d7c8f",AtlasAIReview.fingerprint(n))
        val initial=AtlasAIReview.fingerprint(n)
        n.put("reviewStatus","NO").put("aiReviewState","VERIFIED")
        assertEquals(initial,AtlasAIReview.fingerprint(n))
        n.getJSONArray("sources").getJSONObject(0).put("weight",1.6)
        assertNotEquals(initial,AtlasAIReview.fingerprint(n))
    }
    @Test fun separateAIHistoryAndEvidenceChangeInvalidate(){
        val n=node();val first=row(n);val second=row(n,"ai2","UNRESOLVED","2026-01-02T00:00:00Z")
        val orphan=row(n,"ai3").put("node_id","old-node")
        val events=parse(second,first,orphan)
        val g=graph(n)
        AtlasAIReview.decorate(g,events)
        assertEquals(3,g.getInt("aiReviewTotal"))
        assertEquals(1,g.getInt("aiReviewOrphanCount"))
        assertEquals("UNRESOLVED",n.getString("aiReviewState"))
        assertEquals(2,n.getInt("aiReviewCount"))
        assertEquals("冲突",n.getString("status"));assertFalse(n.has("reviewStatus"))
        n.getJSONArray("sources").getJSONObject(0).put("quote","new source")
        AtlasAIReview.refresh(g)
        assertEquals(3,g.getInt("aiReviewTotal"))
        assertEquals("STALE",n.getString("aiReviewState"))
        assertEquals("EVIDENCE",n.getString("aiReviewStaleReason"));assertEquals(2,n.getInt("aiReviewCount"))
    }
    @Test fun humanRevisionInvalidatesButLegacyContextIsStable(){
        val n=node();val g=graph(n)
        val a=AtlasReviewEvent("legacy-example","sample","NO","2025-01-01T00:00:00Z",source="legacy")
        AtlasReviewEvents.decorate(g,listOf(a))
        assertEquals("legacy:NO:2025-01-01T00:00:00Z",AtlasAIReview.humanContext(n))
        val ai=row(n,status="VERIFIED")
        AtlasAIReview.decorate(g,parse(ai))
        assertEquals("VERIFIED",n.getString("aiReviewState"))
        assertEquals("NO",n.getString("reviewStatus"))
        val b=AtlasReviewEvent("new-human-event","sample","DENIED","2026-01-02T00:00:00Z","new")
        AtlasReviewEvents.decorate(g,listOf(a,b),setOf(b.id))
        AtlasAIReview.refresh(g)
        assertEquals("STALE",n.getString("aiReviewState"))
        assertEquals("HUMAN",n.getString("aiReviewStaleReason"))
        assertEquals("DENIED",n.getString("reviewStatus"))
        assertEquals(2,n.getJSONArray("reviewHistory").length())
    }
    @Test fun noLedgerCannotFabricateReviewAndInvalidEventsReject(){
        val n=node().put("aiReviewState","VERIFIED").put("aiReviewCount",99)
        n.put("aiReviewHistory",JSONArray().put(row(n)))
        AtlasAIReview.refresh(graph(n))
        assertEquals("UNREVIEWED",n.getString("aiReviewState"));assertFalse(n.has("aiReviewHistory"));assertFalse(n.has("aiReviewCount"))
        val event=row(n)
        assertTrue(runCatching{parse(event,event)}.isFailure)
        assertTrue(runCatching{parse(row(n).put("model",""))}.isFailure)
        assertTrue(runCatching{parse(row(n).put("evidence",JSONArray()))}.isFailure)
        assertTrue(runCatching{parse(row(n,status="OK"))}.isFailure)
    }
}
