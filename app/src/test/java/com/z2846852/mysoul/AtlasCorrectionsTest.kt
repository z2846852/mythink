package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AtlasCorrectionsTest {
    private val thread="00000000-1111-2222-3333-444444444444"
    private fun fixture():JSONObject{
        fun msg(id:String,role:String,origin:String)=JSONObject()
            .put("id",id).put("source","codex").put("thread_id",thread).put("message_id","msg-$id")
            .put("at","2025-01-01T01:02:03.123456+00:00").put("time_basis","turn_completed")
            .put("role",role).put("origin",origin).put("model",JSONObject.NULL).put("text","synthetic\n<example> 🟢")
        val event=JSONObject().put("id","first").put("at","2025-01-01T01:03:03.000Z")
            .put("title","test").put("kind","requirement").put("scope","fixture").put("interpretation","AI")
            .put("quote","<example>").put("before_id","b").put("correction_id","c").put("after_id",JSONObject.NULL)
            .put("verification","pending").put("source_group","test").put("gap","unknown")
        return JSONObject().put("schema_version",1).put("messages",JSONArray()
            .put(msg("b","assistant","ai_reply")).put(msg("c","user","mixed").put("self_quotes",JSONArray().put("<example>")))
            .put(msg("a","assistant","ai_summary"))).put("events",JSONArray().put(event))
    }
    private fun JSONObject.event()=getJSONArray("events").getJSONObject(0)
    private fun JSONObject.message(i:Int)=getJSONArray("messages").getJSONObject(i)
    private fun read(doc:JSONObject)=AtlasCorrections.parse(doc.toString())
    private fun invalid(change:JSONObject.()->Unit){
        assertThrows(Exception::class.java){read(fixture().apply(change))}
    }

    @Test fun appendPreservesOriginalsAndSortsByInstant(){
        val doc=fixture()
        val old=read(doc)
        assertNull(old.events.getValue("first").after)
        val revision=JSONObject(doc.event().toString()).put("id","second")
            .put("supersedes","first").put("after_id","a").put("context_ids",JSONArray().put("b"))
            .put("at","2025-01-01T01:03:03.000002Z")
        doc.getJSONArray("events").put(revision)
        val next=read(doc)
        next.requireExtensionOf(old)
        assertEquals(listOf("second","first"),next.newestFirst.map{it.id})
        assertEquals("synthetic\n<example> 🟢",next.messages.getValue("c").text)
        assertThrows(Exception::class.java){old.requireExtensionOf(next)}
        doc.message(1).put("text","changed <example>")
        assertThrows(Exception::class.java){read(doc).requireExtensionOf(old)}
        val revised=fixture().apply{event().put("title","new")}
        assertThrows(Exception::class.java){read(revised).requireExtensionOf(old)}
        doc.getJSONArray("events").put(JSONObject(revision.toString()).put("id","branch"))
        assertThrows(Exception::class.java){read(doc)}
    }

    @Test fun onlyRevisionHeadsAreCurrentEvenIfAnOlderRowHasLaterClock(){
        val doc=fixture()
        val events=doc.getJSONArray("events")
        fun copy(id:String)=JSONObject(doc.event().toString()).put("id",id)
        events.put(copy("independent")) // same source group and message: real second event, not another witness
        events.put(copy("revision").put("supersedes","first").put("at","2024-12-31T00:00:00Z"))
        val parsed=read(doc)
        assertEquals(listOf("independent","revision"),parsed.currentVersions.map{it.id})
        assertEquals(3,parsed.events.size)
        assertEquals(1,parsed.sourceGroupCount)
        assertEquals(listOf("first"),parsed.olderVersions.map{it.id})
        assertEquals("revision",parsed.currentVersion("first").id)
        assertNull(parsed.successor("independent"))
    }

    @Test fun reopeningReorderedSnapshotPreservesEveryVersionsOwnOriginalMessage(){
        val doc=fixture()
        val earlier=read(doc)
        val messages=doc.getJSONArray("messages")
        val revisionMsg=JSONObject(doc.message(1).toString()).put("id","new-message")
            .put("message_id","new-source-id").put("text","context + revised")
            .put("self_quotes",JSONArray().put("revised"))
        messages.put(revisionMsg)
        val start=doc.event()
        val mid=JSONObject(start.toString()).put("id","middle").put("supersedes","first")
        val last=JSONObject(mid.toString()).put("id","last").put("supersedes","middle")
            .put("quote","revised").put("correction_id","new-message").put("node_id","no-local-node")
        doc.put("events",JSONArray().put(last).put(start).put(mid))
        val fresh=AtlasCorrections.parse(doc.toString())
        fresh.requireExtensionOf(earlier)
        assertEquals("last",fresh.currentVersion("first").id)
        assertEquals(mid.getString("id"),fresh.successor("first")?.id)
        assertEquals("middle",fresh.events.getValue("last").supersedes)
        val oldMessage=fresh.messages.getValue(fresh.events.getValue("first").correction)
        val newMessage=fresh.messages.getValue(fresh.events.getValue("last").correction)
        assertEquals("msg-c",oldMessage.message)
        assertEquals(listOf("<example>"),oldMessage.selfQuotes)
        assertEquals("new-source-id",newMessage.message)
        assertEquals(listOf("revised"),newMessage.selfQuotes)
        assertEquals(oldMessage.link(),newMessage.link()) // Same conversation, different messages.
        assertEquals("ai_summary",fresh.messages.getValue("a").origin)
        assertNull(fresh.messages.getValue("a").model)
        assertNotNull(newMessage.link()) // No graph node lookup required to reach the original.
    }

    @Test fun rejectsUnattributedQuotesBrokenLinksAndCycles(){
        invalid{put("schema_version","1")}
        invalid{message(1).put("origin","quoted")}
        invalid{message(1).remove("self_quotes")}
        invalid{message(1).put("self_quotes",JSONArray().put("synthetic"))}
        invalid{message(0).put("thread_id","other")}
        invalid{event().put("quote","invented")}
        invalid{event().put("quote",123)}
        invalid{event().put("before_id","c")}
        invalid{event().put("after_id","c")}
        invalid{event().put("context_ids",JSONArray().put("gone"))}
        invalid{event().put("supersedes","first")}
        invalid{event().put("assessment_id","gone")}
        invalid{getJSONArray("events").put(event())}
        invalid{getJSONArray("messages").put(message(0))}
    }

    @Test fun namedGapNeedsAnIdentifiedReplyInContext(){
        invalid{event().put("gap","B")}
        invalid{event().put("gap","B").put("assessment_id","b")}
        invalid{event().put("gap","B").put("assessment_id","a").put("after_id","a");message(2).put("model","test")}
        invalid{event().put("gap","B").put("assessment_id","a");message(2).put("model","test").put("origin","ai_reply")}
        val doc=fixture()
        doc.event().put("gap","B").put("assessment_id","b")
        doc.message(0).put("model","test")
        assertEquals("B",read(doc).newestFirst.single().gap)
    }

    @Test fun onlyKnownThreadLinksAreGenerated(){
        val m=read(fixture()).messages.getValue("c")
        assertEquals("codex://threads/$thread",m.link())
        assertEquals("https://chatgpt.com/c/$thread",m.copy(source="chatgpt").link())
        assertNull(m.copy(source="unknown").link())
        assertNull(m.copy(thread="$thread?next=other").link())
        assertNull(m.copy(thread="../other").link())
    }
}
