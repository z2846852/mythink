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
