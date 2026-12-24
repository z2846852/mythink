package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** A human decision about an interpretation, not a mutation of any message or model review. */
internal data class CorrectionDecision(val id:String,val source:String,val at:Instant,val kind:String,val note:String)

internal object CorrectionDecisions {
    const val PATH="correction_decisions.json"
    const val MAX_BYTES=4_000_000
    val labels=linkedMapOf("CONFIRM" to "确认","DENY" to "否认","REVISE" to "修正表述","EVIDENCE" to "补充证据")
    fun new(source:String,kind:String,note:String,at:Instant=Instant.now(),id:String=UUID.randomUUID().toString())=
        checkRow(CorrectionDecision(id,source,at,kind,note.trim()))
    private fun checkRow(d:CorrectionDecision):CorrectionDecision {
        require(UUID.fromString(d.id).toString()==d.id && ActionBridge.valid(d.source) && d.kind in labels)
        require(d.note.length<=4000 && (d.kind !in setOf("REVISE","EVIDENCE") || d.note.isNotBlank()))
        return d
    }
    fun merge(vararg lists:List<CorrectionDecision>):List<CorrectionDecision>{
        val rows=linkedMapOf<String,CorrectionDecision>()
        lists.forEach{list->list.forEach{d->checkRow(d);val old=rows.put(d.id,d);require(old==null||old==d)}}
        require(rows.size<=10000)
        return rows.values.sortedWith(compareBy<CorrectionDecision>{it.at}.thenBy{it.id})
    }
    fun forSource(rows:List<CorrectionDecision>,id:String)=merge(rows.filter{it.source==id}).reversed()
    fun decision(rows:List<CorrectionDecision>)=rows.firstOrNull{it.kind!="EVIDENCE"}
    // Each list is one event's decisions, newest first. A denial retires the preceding wording;
    // evidence never changes a verdict and a later confirm cannot revive withdrawn wording.
    fun currentRevision(newestFirst:List<CorrectionDecision>)=newestFirst.asSequence()
        .takeWhile{it.kind!="DENY"}.firstOrNull{it.kind=="REVISE"}
    fun bySource(rows:List<CorrectionDecision>)=merge(rows).asReversed().groupBy{it.source}
    fun verdictLabel(rows:List<CorrectionDecision>):String=when(decision(rows)?.kind){
        "DENY"->"本人已否认"
        "REVISE"->"本人已修正"
        "CONFIRM"->if(currentRevision(rows)!=null)"本人已确认修正版" else "本人已确认原解读"
        else->"本人未确认"
    }
    fun parse(raw:String):List<CorrectionDecision>{
        require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)
        val obj=JSONObject(raw);require(obj.getInt("schema")==1 && obj.getString("type")=="mythink_human_correction_decisions")
        require(obj.keys().asSequence().toSet()==setOf("schema","type","events")){"未知格式，不覆盖"}
        return merge(obj.getJSONArray("events").objects().map{
            require(it.keys().asSequence().toSet()==setOf("id","source_id","author","at","kind","note")){"未知字段，不覆盖"}
            require(it.getString("author")=="human")
            CorrectionDecision(it.getString("id"),it.getString("source_id"),Instant.parse(it.getString("at")),it.getString("kind"),it.getString("note"))
        })
    }
    fun encode(events:List<CorrectionDecision>):String{
        val body=JSONObject().put("schema",1).put("type","mythink_human_correction_decisions").put("events",JSONArray(merge(events).map{
            JSONObject().put("id",it.id).put("source_id",it.source).put("author","human").put("at",it.at.toString())
                .put("kind",it.kind).put("note",it.note)
        })).toString()
        require(body.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)
        return body
    }
}

/** Upload is complete only after a verified snapshot contains every event we sent. */
internal object CorrectionSync {
    fun run(upload:Boolean,snapshot:()->Pair<String?,List<CorrectionDecision>>,
            mergeLocal:(List<CorrectionDecision>)->List<CorrectionDecision>,
            receipt:(List<CorrectionDecision>)->Unit,
            write:(String?,List<CorrectionDecision>)->Unit){
        for(attempt in 1..3){
            val (sha,remote)=snapshot()
            val all=mergeLocal(remote);receipt(remote)
            if(!upload||all==remote)return
            try{write(sha,all)}
            catch(e:IllegalStateException){if(attempt<3&&e.message in listOf("HTTP 409","HTTP 422"))continue else throw e}
            val verified=snapshot().second
            check(CorrectionDecisions.merge(verified,all)==verified){"私仓回读未确认"}
            mergeLocal(verified);receipt(verified);return
        }
    }
}
