package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

/** Resolve one immutable Git commit before reading any snapshot component. */
internal class AtlasPinnedRead(head:()->String, private val load:(String,String,Boolean)->String) {
    val revision=head().also { require(it.matches(Regex("[0-9a-f]{40}"))) { "无法确定私仓快照版本" } }
    fun read(name:String,raw:Boolean=true)=load(name,revision,raw)
}

/** Projection is safe to display. Re-encoding an extended v1 document with the old schema is not. */
internal data class AtlasCloudLedger(val sha:String?,val events:List<AtlasReviewEvent>,val canRewrite:Boolean) {
    fun forWrite(next:List<AtlasReviewEvent>):String {
        check(canRewrite) { "云端复核含本版本不认识的字段，未覆盖；本地待传记录已保留，请升级后重试" }
        return AtlasReviewEvents.encode(next)
    }
    companion object {
        fun read(sha:String?,raw:String?):AtlasCloudLedger {
            if(raw==null)return AtlasCloudLedger(null,emptyList(),true)
            require(raw.toByteArray(Charsets.UTF_8).size<=8_000_000)
            val doc=JSONObject(raw)
            require(doc.get("schema_version")==1) { "复核历史版本不受支持，保留本地记录" }
            val rows=doc.getJSONArray("events")
            require(rows.length()<=100_000)
            var safe=doc.keys().asSequence().all{it=="schema_version"||it=="events"}
            val allowed=setOf("event_id","node_id","status","reviewed_at","note","source","evidence_fingerprint")
            val events=rows.objects().map { r->
                val keys=r.keys().asSequence().toList()
                if(keys.any{it !in allowed})safe=false
                require(keys.filter{it in allowed}.all{r.get(it) is String}) { "复核历史字段格式异常，未覆盖" }
                AtlasReviewEvents.event(r)
            }
            require(events.map{it.id}.toSet().size==events.size)
            return AtlasCloudLedger(sha,AtlasReviewEvents.merge(events),safe)
        }
    }
}

internal object AtlasHistorySync {
    /** An optional file may be absent on a fresh install, never silently after we saw its records. */
    fun extension(known:List<AtlasReviewEvent>,remote:List<AtlasReviewEvent>):List<AtlasReviewEvent> {
        val all=AtlasReviewEvents.merge(known,remote) // reject reused ids even when counts match
        val missing=all.size-remote.map{it.id}.toSet().size
        check(missing==0) { "云端复核历史缺少之前已收到的 ${missing} 条记录；已保留本机上次快照，未回写云端" }
        return remote
    }

    fun upload(known:List<AtlasReviewEvent>,local:List<AtlasReviewEvent>,
               read:()->Pair<AtlasCloudLedger,List<AtlasReviewEvent>>, write:(String?,String)->Unit) {
        for(attempt in 1..3) {
            val (cloud,legacy)=read()
            val remote=AtlasReviewEvents.merge(cloud.events,legacy)
            extension(known,remote)
            val next=AtlasReviewEvents.merge(remote,local)
            if(next==cloud.events)return // actual snapshot already contains the rows, no unsafe rewrite
            val text=cloud.forWrite(next)
            try { write(cloud.sha,text) }
            catch(e:IllegalStateException) {
                if(attempt<3 && e.message in setOf("HTTP 409","HTTP 422"))continue
                throw e
            }
            // A PUT acknowledgement is not evidence of file contents. Leave queue until download persists.
            extension(next,read().first.events)
            return
        }
    }
}

internal data class AtlasRawSnapshot(val sha:String?,val raw:String?) {
    val rows=raw?.let(::JSONArray)?:JSONArray()
    /** Existing raw text & arbitrary downstream metadata (including unknown JSON values) stay byte-for-byte. */
    fun withAdded(additions:List<JSONObject>,already:Int):String {
        val input=raw?:"[]"
        val end=input.indexOfLast{!it.isWhitespace()}
        require(end>=0&&input[end]==']')
        return input.substring(0,end)+(if(already>0)"," else "")+
            additions.joinToString(","){it.toString()}+input.substring(end)
    }
}

internal object AtlasNoteSync {
    fun run(local:JSONArray,read:()->AtlasRawSnapshot,write:(String?,String)->Unit,ack:(JSONArray)->Unit) {
        val required=local.objects().filter { AtlasQueue.isNote(it)&&it.optString("_sync")=="pending" }
        for(attempt in 1..3) {
            val cloud=read()
            val rows=cloud.rows
            val size=rows.length()
            AtlasQueue.append(rows,local,false)
            val receipt=if(size==rows.length()) rows else {
                val text=cloud.withAdded((size until rows.length()).map{rows.getJSONObject(it)},size)
                try { write(cloud.sha,text) }
                catch(e:IllegalStateException) {
                    if(attempt<3 && e.message in setOf("HTTP 409","HTTP 422"))continue
                    throw e
                }
                read().rows // never acknowledge our constructed in-memory copy
            }
            val byId=AtlasQueue.index(receipt)
            for(n in required) {
                val r=byId[n.getString("id")]
                check(r!=null && AtlasQueue.sameOriginal(n,r)) { "云端未回读到一致的原文，保留本地待传记录" }
            }
            ack(receipt)
            return
        }
    }
}
