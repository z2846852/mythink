package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AtlasReviewEventsTest {
    private fun event(id:String,status:String,time:String="2026-01-01T00:00:00Z",note:String="")=
        AtlasReviewEvent(id,"synthetic",status,time,note)
    private fun graph()=JSONObject().put("nodes",JSONArray().put(JSONObject().put("id","synthetic")
        .put("status","冲突").put("sources",JSONArray().put("原始示例")))).put("edges",JSONArray())

    @Test fun legacyNoRemainsExpiryAndCannotOverwriteNewerHumanEvent(){
        val legacy=AtlasReviewDocument.parse(AtlasReviewDocument.encode(setOf("synthetic"),
            mapOf("synthetic" to AtlasReviewMark("NO","2026-01-01T00:00:00Z"))))
        val before=AtlasReviewEvents.legacy(legacy)
        assertEquals("NO",before.single().status)
        val next=event("human","DENIED","2026-01-01T00:00:00Z","修订")
        val events=AtlasReviewEvents.merge(before,listOf(next),before)
        assertEquals(2,events.size)
        val g=AtlasReviewEvents.decorate(graph(),events)
        val node=g.getJSONArray("nodes").getJSONObject(0)
        assertEquals("DENIED",node.getString("reviewStatus"))
        assertEquals("冲突",node.getString("status"))
        assertEquals("原始示例",node.getJSONArray("sources").getString(0))
        assertEquals("NO",node.getJSONArray("reviewHistory").getJSONObject(1).getString("status"))
    }
    @Test fun revisionsAndRetriesPreserveHistoryAndPendingState(){
        val a=event("one","MISATTRIBUTED",note="初次备注")
        val b=event("two","UNVERIFIED","2026-01-02T00:00:00Z","再次核对")
        val c=event("three","OK","2026-01-03T00:00:00Z")
        val cloud=AtlasReviewEvents.merge(listOf(a),listOf(a,b,c))
        assertEquals(cloud,AtlasReviewEvents.parse(AtlasReviewEvents.encode(cloud)))
        assertEquals(cloud,AtlasReviewEvents.merge(cloud,listOf(b,c)))
        assertTrue(runCatching{AtlasReviewEvents.merge(cloud,listOf(a.copy(note="overwrite")))}.isFailure)
        val g=AtlasReviewEvents.decorate(graph(),cloud,setOf(c.id))
        val node=g.getJSONArray("nodes").getJSONObject(0)
        assertTrue(node.getBoolean("reviewPending"))
        assertEquals(cloud,AtlasReviewEvents.merge(AtlasReviewEvents.cachedEvents(g)))
        assertEquals(3,node.getJSONArray("reviewHistory").length())
        AtlasReviewEvents.decorate(g,cloud)
        assertFalse(node.getBoolean("reviewPending"))
        assertEquals("OK",node.getString("reviewStatus"))
    }
    @Test fun oldCacheCanRecoverLegacyEventAndLaterRevisionWins(){
        val g=graph()
        g.getJSONArray("nodes").getJSONObject(0).put("reviewStatus","NO").put("reviewedAt","2025-01-01T00:00:00Z")
        val history=AtlasReviewEvents.cachedEvents(g)
        assertEquals("NO",history.single().status)
        val next=event("new","OK")
        AtlasReviewEvents.decorate(g,AtlasReviewEvents.merge(history,listOf(next)),setOf(next.id))
        assertEquals("OK",g.getJSONArray("nodes").getJSONObject(0).getString("reviewStatus"))
    }

    @Test fun humanJudgmentAppliesToSeenEvidenceNotJustNodeId(){
        val g=graph();val n=g.getJSONArray("nodes").getJSONObject(0)
        val first=event("one","OK").copy(fingerprint=AtlasAIReview.fingerprint(n))
        assertEquals(first,AtlasReviewEvents.parse(AtlasReviewEvents.encode(listOf(first))).single())
        AtlasReviewEvents.decorate(g,listOf(first))
        assertFalse(n.getBoolean("humanReviewStale"))
        n.put("status","疑似过期")
        AtlasReviewEvents.decorate(g,listOf(first))
        assertTrue(n.getBoolean("humanReviewStale"))
        assertEquals(1,n.getJSONArray("reviewHistory").length())
        val second=event("two","NO","2026-01-02T00:00:00Z").copy(fingerprint=AtlasAIReview.fingerprint(n))
        AtlasReviewEvents.decorate(g,listOf(first,second))
        assertFalse(n.getBoolean("humanReviewStale"));assertEquals(2,n.getJSONArray("reviewHistory").length())
    }
    @Test fun unversionedJudgmentsOnlyReopenWithConcreteReason(){
        val old=event("old","OK");val g=graph();val n=g.getJSONArray("nodes").getJSONObject(0)
        n.put("status","普通");AtlasReviewEvents.decorate(g,listOf(old))
        assertFalse(n.getBoolean("humanReviewStale"));assertFalse(AtlasReviewEvents.row(old).has("evidence_fingerprint"))
        val next=JSONObject(g.toString());val nn=next.getJSONArray("nodes").getJSONObject(0)
        nn.put("summary","different evidence")
        AtlasReviewEvents.decorate(next,listOf(old),previous=g);assertTrue(nn.getBoolean("humanReviewStale"))
        AtlasReviewEvents.decorate(next,listOf(old));assertTrue(nn.getBoolean("humanReviewStale"))
        n.put("status","疑似过期");AtlasReviewEvents.decorate(g,listOf(old));assertTrue(n.getBoolean("humanReviewStale"))
    }
}
