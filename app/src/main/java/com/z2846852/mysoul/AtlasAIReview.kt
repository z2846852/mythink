package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant

/** Independent AI assessments. They are read-only on Android and never become human marks. */
internal object AtlasAIReview {
    const val PATH="ai_review_events.json"
    val statuses=setOf("VERIFIED","FALSE_POSITIVE","UNRESOLVED")
    private val identityFields=listOf("id","kind","title","topic","summary","basis","scope","status",
        "conflictAt","confirmedAt","domains","sources")
    // Cross-platform, typed, length-prefixed canonical representation. Object keys are sorted
    // lexicographically by UTF-16 units, arrays keep their source order.
    private fun token(value:Any?):String=when(value){
        null,JSONObject.NULL -> "N"
        is String -> "S"+value.toByteArray(Charsets.UTF_8).size+":"+value
        is Boolean -> if(value)"T" else "F"
        is Number -> "D"+BigDecimal(value.toString()).stripTrailingZeros().toPlainString()+":"
        is JSONArray -> "A"+value.length()+":"+(0 until value.length()).joinToString(""){token(value.get(it))}
        is JSONObject -> {
            val keys=value.keys().asSequence().toList().sorted()
            "O"+keys.size+":"+keys.joinToString(""){token(it)+token(value.get(it))}
        }
        else -> error("Unsupported fingerprint value")
    }
    fun fingerprint(node:JSONObject):String {
        val selected=JSONObject()
        for(field in identityFields)if(node.has(field))selected.put(field,node.get(field))
        val bytes=("mythink-atlas-evidence-v1:"+token(selected)).toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun humanContext(node:JSONObject):String{
        val latest=node.optJSONArray("reviewHistory")?.optJSONObject(0)?:return ""
        if(latest.optString("source")=="legacy")
            return "legacy:"+latest.getString("status")+":"+latest.getString("reviewed_at")
        return latest.getString("event_id")
    }
    private fun valid(row:JSONObject){
        for(key in listOf("event_id","node_id","status","reviewed_at","model","graph_sha","evidence_fingerprint","human_event_id","basis"))
            require(row.get(key) is String)
        require(row.getString("event_id").length in 1..100&&row.getString("event_id").none{it.isISOControl()})
        require(row.getString("node_id").length in 1..500&&row.getString("node_id").none{it.isISOControl()})
        require(row.getString("status") in statuses)
        Instant.parse(row.getString("reviewed_at"))
        require(row.getString("model").isNotBlank()&&row.getString("model").length<=240)
        require(row.getString("graph_sha").matches(Regex("[a-f0-9]{40}")))
        require(row.getString("evidence_fingerprint").matches(Regex("[a-f0-9]{64}")))
        require(row.getString("human_event_id").length<=200)
        require(row.getString("basis").isNotBlank()&&row.getString("basis").length<=16000)
        val evidence=row.getJSONArray("evidence")
        require(evidence.length() in 1..100)
        for(ref in evidence.objects()){
            require(ref.get("locator") is String&&ref.getString("locator").isNotBlank()&&ref.getString("locator").length<=2000)
            require(ref.get("quote") is String&&ref.getString("quote").isNotBlank()&&ref.getString("quote").length<=16000)
        }
    }
    private val order=compareBy<JSONObject>{Instant.parse(it.getString("reviewed_at"))}
        .thenBy{it.getString("event_id")}
    fun parse(raw:String):List<JSONObject>{
        require(raw.toByteArray(Charsets.UTF_8).size<=8_000_000)
        val doc=JSONObject(raw)
        require(doc.getInt("schema_version")==1)
        val events=doc.getJSONArray("events").objects()
        require(events.size<=100_000&&events.map{it.getString("event_id")}.toSet().size==events.size)
        events.forEach(::valid)
        return events.sortedWith(order)
    }
    fun cachedEvents(graph:JSONObject):List<JSONObject>{
        if(graph.optInt("atlasAIReviewCacheVersion")!=1)return emptyList()
        val rows=graph.getJSONArray("nodes").objects().flatMap{it.optJSONArray("aiReviewHistory")?.objects().orEmpty()}+
            graph.optJSONArray("aiReviewOrphanHistory")?.objects().orEmpty()
        require(rows.size<=100_000&&rows.map{it.getString("event_id")}.toSet().size==rows.size)
        rows.forEach(::valid)
        return rows
    }
    /** A missing optional file is normal on first use, but not evidence that previously
     * read events never existed. Do not combine an inconsistent cloud ledger with its
     * cached predecessor or upload a repair. Always rebind to today's evidence/decision. */
    fun fromCloud(graph:JSONObject,events:List<JSONObject>,previous:JSONObject?):JSONObject{
        val known=previous?.let(::cachedEvents).orEmpty()
        val byId=events.associateBy{it.getString("event_id")}
        val regressed=known.any{old->
            val remote=byId[old.getString("event_id")]
            remote==null||token(remote)!=token(old)
        }
        if(regressed){
            val warnings=graph.optJSONArray("warnings")?:JSONArray().also{graph.put("warnings",it)}
            val message="云端 AI 复核历史缺少或改写旧记录，保留上次读到的历史；按本次证据重新核对，不回写。"
            if((0 until warnings.length()).none{warnings.optString(it)==message})warnings.put(message)
        }
        return decorate(graph,if(regressed)known else events)
    }
    fun decorate(graph:JSONObject,events:List<JSONObject>):JSONObject{
        val byNode=events.sortedWith(order).groupBy{it.getString("node_id")}
        val nodes=graph.getJSONArray("nodes").objects()
        val ids=nodes.map{it.getString("id")}.toSet()
        val orphan=events.filter{it.getString("node_id") !in ids}
        graph.put("atlasAIReviewCacheVersion",1).put("aiReviewTotal",events.size)
            .put("aiReviewOrphanCount",orphan.size).put("aiReviewOrphanHistory",JSONArray(orphan))
        for(node in nodes){
            val history=byNode[node.getString("id")].orEmpty().asReversed()
            // Ignore fields in raw graph that could masquerade as a separate AI review.
            node.remove("aiReviewHistory");node.remove("aiReviewState");node.remove("aiReviewCount");node.remove("aiReviewStaleReason")
            val latest=history.firstOrNull()
            if(latest==null){node.put("aiReviewState","UNREVIEWED");continue}
            val sameEvidence=latest.getString("evidence_fingerprint")==fingerprint(node)
            val sameHuman=latest.getString("human_event_id")==humanContext(node)
            val matches=sameEvidence&&sameHuman
            if(!matches)node.put("aiReviewStaleReason",if(!sameEvidence&&!sameHuman)"BOTH" else if(!sameEvidence)"EVIDENCE" else "HUMAN")
            val rows=JSONArray()
            history.forEach{rows.put(it)}
            node.put("aiReviewHistory",rows).put("aiReviewCount",history.size)
                .put("aiReviewState",if(matches)latest.getString("status") else "STALE")
        }
        return graph
    }
    fun refresh(graph:JSONObject)=decorate(graph,cachedEvents(graph))
}
