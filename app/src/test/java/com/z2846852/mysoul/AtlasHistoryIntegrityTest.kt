package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic only: no token, personal records, or provider required. */
class AtlasHistoryIntegrityTest {
    private val event=AtlasReviewEvent("event-1","n","OK","2026-01-01T00:00:00Z","first opinion")
    private fun graph()=JSONObject().put("nodes",JSONArray().put(JSONObject().put("id","n"))).put("edges",JSONArray())
    @Test fun refreshCannotEraseAnAcknowledgedHistory() {
        val old=AtlasReviewEvents.decorate(graph(),listOf(event))
        val now=AtlasReviewEvents.decorate(graph(),emptyList(),previous=old)
        assertEquals(listOf(event),AtlasReviewEvents.cachedEvents(now))
    }
    @Test fun oldCodecMustPreserveExtensionsOrRefuseRoundTrip() {
        val doc=JSONObject(AtlasReviewEvents.encode(listOf(event)))
        doc.put("future_root",JSONArray().put("keep"))
        doc.getJSONArray("events").getJSONObject(0).put("future_event",JSONObject().put("value",37))
        val result=runCatching { JSONObject(AtlasReviewEvents.encode(AtlasReviewEvents.parse(doc.toString()))) }
        if(result.isSuccess) {
            assertTrue(result.getOrThrow().has("future_root"))
            assertTrue(result.getOrThrow().getJSONArray("events").getJSONObject(0).has("future_event"))
        }
    }
    @Test fun aReceiptMustIdentifyTheSameOriginalNotOnlyItsId() {
        fun row(raw:String)=JSONObject().put("id","n-1").put("date","2000-01-01").put("raw",raw)
        val mine=JSONArray().put(row("@atlas:n\nsynthetic original").put("_sync","pending"))
        val other=JSONArray().put(row("@atlas:n\ndifferent text"))
        assertTrue(runCatching { AtlasQueue.reconcile(mine,other) }.isFailure)
        assertEquals(1,AtlasQueue.pendingNotes(mine))
    }
    @Test fun anOptionalFileCanBeAbsentOnlyBeforeFirstReceipt() {
        val first=AtlasCloudLedger.read(null,null)
        assertTrue(AtlasHistorySync.extension(emptyList(),first.events).isEmpty())
        assertTrue(runCatching { AtlasHistorySync.extension(listOf(event),first.events) }.isFailure)
        assertTrue(runCatching { AtlasHistorySync.extension(listOf(event),listOf(event.copy(note="different"))) }.isFailure)
        val record=AtlasReviewEvents.legacy(AtlasReviewLedger(emptySet(),mapOf("n" to AtlasReviewMark("NO","2025-01-01T00:00:00Z"))))
        assertEquals(record,AtlasHistorySync.extension(record,record))
    }
    @Test fun receivedLedgerSurvivesNodeTemporarilyLeavingAndProcessRestart() {
        val absent=JSONObject().put("nodes",JSONArray()).put("edges",JSONArray())
        val ack=AtlasReviewEvents.encode(listOf(event))
        AtlasReviewEvents.decorate(absent,AtlasReviewEvents.parse(ack))
        assertTrue(AtlasReviewEvents.cachedEvents(absent).isEmpty())
        // Independent receipt file, not the graph projection or an invitation to upload.
        val ledger=AtlasReviewEvents.parse(ack)
        val restored=AtlasReviewEvents.decorate(graph(),AtlasHistorySync.extension(ledger,listOf(event)))
        assertEquals(listOf(event),AtlasReviewEvents.cachedEvents(restored))
        assertFalse(restored.getJSONArray("nodes").getJSONObject(0).getBoolean("reviewPending"))
    }
    @Test fun extendedLedgerIsStillReadableButWillNotBeReplacedByOlderApp() {
        val document=JSONObject(AtlasReviewEvents.encode(listOf(event)))
        document.put("future",JSONArray().put(4))
        document.getJSONArray("events").getJSONObject(0).put("futureEvent",JSONObject().put("nested",true))
        val remote=AtlasCloudLedger.read("blob",document.toString());assertEquals(listOf(event),remote.events)
        var writes=0
        val local=listOf(event.copy(id="pending",note="later"))
        assertTrue(runCatching {
            AtlasHistorySync.upload(listOf(event),local,{remote to emptyList()},{_,_->writes++})
        }.isFailure)
        assertEquals(0,writes)
        assertEquals("pending",local.single().id)
        AtlasHistorySync.upload(listOf(event),listOf(event),{remote to emptyList()},{_,_->fail()})
    }
    @Test fun missingCloudDoesNotTurnReceiptsIntoAnImplicitReupload() {
        var puts=0
        assertTrue(runCatching {
            AtlasHistorySync.upload(listOf(event),listOf(event.copy(id="pending")),
                {AtlasCloudLedger.read(null,null) to emptyList()},{_,_->puts++})
        }.isFailure)
        assertEquals(0,puts)
    }
    @Test fun allSnapshotComponentsUseOneRevisionWhenMasterMovesBetweenReads() {
        val a="a".repeat(40);val b="b".repeat(40);var master=a;var resolves=0
        val view=AtlasPinnedRead({resolves++;master}){name,revision,_->master=b;"$name@$revision"}
        for(name in listOf("graph.json","review.json","review_events.json","ai_review_events.json")) {
            assertEquals("$name@$a",view.read(name))
        }
        assertEquals(1,resolves)
        val next=AtlasPinnedRead({master}){_,rev,_->rev}; assertEquals(b,next.read("graph.json"))
    }
    @Test fun simultaneousAppendsAndCASRetriesKeepAllHumanEventsAndNoDuplicates() {
        val other=event.copy(id="concurrent",note="their independent note")
        val mine=event.copy(id="mine",note="my independent note")
        var remote=listOf(event);var writes=0;var sha="s0"
        fun snapshot()=AtlasCloudLedger.read(sha,AtlasReviewEvents.encode(remote)) to emptyList<AtlasReviewEvent>()
        AtlasHistorySync.upload(listOf(event),listOf(mine),::snapshot){old,text->
            assertEquals(sha,old);writes++
            if(writes==1){remote=AtlasReviewEvents.merge(remote,listOf(other));sha="s1";error("HTTP 409")}
            if(writes==2){sha="s2";error("HTTP 422")}
            remote=AtlasReviewEvents.parse(text)
        }
        assertEquals(setOf("event-1","concurrent","mine"),remote.map{it.id}.toSet())
        assertEquals(3,writes)
        AtlasHistorySync.upload(listOf(event),listOf(mine),::snapshot){_,_->fail("redundant PUT")}
    }
    @Test fun reviewReadbackMissingNewItemIsNotASuccess() {
        val remote=AtlasCloudLedger.read("s",AtlasReviewEvents.encode(listOf(event)))
        var puts=0
        assertTrue(runCatching { AtlasHistorySync.upload(listOf(event),listOf(event.copy(id="new")),
            {remote to emptyList()},{_,_->puts++}) }.isFailure)
        assertEquals(1,puts)
    }
    private fun note(id:String,text:String="@atlas:n\nsynthetic")=JSONObject().put("id",id)
        .put("date","2000-01-02").put("raw",text).put("_sync","pending")
    @Test fun notesAcknowledgeOnlyAnActualReadbackAndNeverLoseLocalOnFailure() {
        for(kind in listOf("missing","different","offline")) {
            val mine=JSONArray().put(note("n"))
            var gets=0;var acks=0
            val result=runCatching {
                AtlasNoteSync.run(mine,{
                    gets++
                    if(gets==2 && kind=="offline")error("synthetic network failure")
                    AtlasRawSnapshot(null,if(gets==2 && kind=="different") JSONArray().put(note("n","other")).toString() else "[]")
                },{_,_->},{_->acks++})
            }
            assertTrue(result.isFailure);assertEquals(0,acks);assertEquals(1,AtlasQueue.pendingNotes(mine))
        }
    }
    @Test fun lostPutResponseFollowedByRestartFindsSameNoteAndOnlyWritesOnce() {
        var local=JSONArray().put(note("n"));var remote:String?=null;var writes=0
        fun run()=AtlasNoteSync.run(local,{AtlasRawSnapshot(null,remote)}, {_,text->
            writes++;remote=text;error("synthetic dropped response after PUT")
        },{local=AtlasQueue.reconcile(local,it)})
        assertTrue(runCatching{run()}.isFailure)
        local=JSONArray(local.toString()) // restart with old pending marker
        assertEquals(1,AtlasQueue.pendingNotes(local))
        run();assertEquals(1,writes);assertEquals(0,AtlasQueue.pendingNotes(local))
        assertEquals(1,JSONArray(remote!!).length())
    }
    @Test fun notesRetryConflictsBoundedlyAndPreserveOpaqueRemoteOriginalBytes() {
        val opaque="""{"id":"theirs","date":"2000-01-01","raw":"other","future":98765432109876543210987654,"space":  1}"""
        var upstream="[$opaque]";var writes=0;var receipt=""
        val mine=JSONArray().put(note("mine"))
        AtlasNoteSync.run(mine,{AtlasRawSnapshot("s",upstream)},{_,text->
            writes++;if(writes==1)error("HTTP 409");if(writes==2)error("HTTP 422");upstream=text
        },{receipt=it.objects().last().getString("id")})
        assertTrue(upstream.contains(opaque));assertEquals(3,writes);assertEquals("mine",receipt)
        writes=0
        assertTrue(runCatching{AtlasNoteSync.run(mine,{AtlasRawSnapshot(null,"[]")},{_,_->writes++;error("HTTP 409")},{fail()})}.isFailure)
        assertEquals(3,writes)
    }
}
