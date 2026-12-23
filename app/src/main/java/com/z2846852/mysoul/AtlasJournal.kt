package com.z2846852.mysoul

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.time.Instant
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal fun JSONArray.objects()=(0 until length()).map{getJSONObject(it)}

internal data class AtlasReviewMark(val status:String,val reviewedAt:String)
internal data class AtlasReviewLedger(val baselineNodeIds:Set<String>,val records:Map<String,AtlasReviewMark>)
internal data class AtlasReviewSnapshot(val sha:String?,val ledger:AtlasReviewLedger)

internal object AtlasReviewDocument {
    const val PATH="review.json"
    private const val MAX_BYTES=8_000_000
    private const val MAX_IDS=100_000
    private fun validId(id:String)=id.length in 1..500&&id.none{it.isISOControl()}
    fun empty(baselineNodeIds:Set<String> = emptySet())=encode(baselineNodeIds,emptyMap())
    fun parse(raw:String):AtlasReviewLedger{
        require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)
        val doc=JSONObject(raw)
        require(doc.getInt("schema_version")==1)
        val baselineRows=doc.getJSONArray("baseline_node_ids")
        require(baselineRows.length()<=MAX_IDS)
        val baseline=linkedSetOf<String>()
        for(i in 0 until baselineRows.length()){
            val id=baselineRows.getString(i)
            require(validId(id)&&baseline.add(id))
        }
        val rows=doc.getJSONArray("records")
        require(rows.length()<=MAX_IDS)
        val result=linkedMapOf<String,AtlasReviewMark>()
        for(row in rows.objects()){
            val id=row.getString("node_id")
            val status=row.getString("status")
            val reviewedAt=row.getString("reviewed_at")
            require(validId(id))
            require(status=="OK"||status=="NO")
            Instant.parse(reviewedAt)
            require(result.put(id,AtlasReviewMark(status,reviewedAt))==null)
        }
        return AtlasReviewLedger(baseline,result)
    }
    fun encode(baselineNodeIds:Set<String>,records:Map<String,AtlasReviewMark>):String{
        require(baselineNodeIds.size<=MAX_IDS&&records.size<=MAX_IDS)
        val baseline=JSONArray()
        baselineNodeIds.sorted().forEach{id->require(validId(id));baseline.put(id)}
        val rows=JSONArray()
        records.toSortedMap().forEach{(id,mark)->
            require(validId(id))
            require(mark.status=="OK"||mark.status=="NO")
            Instant.parse(mark.reviewedAt)
            rows.put(JSONObject().put("node_id",id).put("status",mark.status).put("reviewed_at",mark.reviewedAt))
        }
        return JSONObject().put("schema_version",1).put("baseline_node_ids",baseline)
            .put("records",rows).toString(2)+"\n"
    }
    fun decorate(graph:JSONObject,ledger:AtlasReviewLedger):JSONObject{
        for(node in graph.getJSONArray("nodes").objects()){
            val id=node.getString("id")
            node.remove("reviewStatus")
            node.remove("reviewedAt")
            if(id !in ledger.baselineNodeIds)node.put("reviewRequired",true)
            ledger.records[id]?.let{node.put("reviewStatus",it.status).put("reviewedAt",it.reviewedAt)}
        }
        return graph
    }
}

internal object AtlasRaw {
    fun checked(raw:String,text:String):JSONObject{
        val obj=JSONObject(text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
        val nodes=JSONArray()
        val edges=JSONArray()
        val titles=mutableSetOf<String>()
        fun field(n:JSONObject,key:String,max:Int):String{
            val s=(n.get(key) as String).trim()
            require(s.length in 1..max)
            return s
        }
        require(obj.getJSONArray("nodes").length() in 1..30)
        for(n in obj.getJSONArray("nodes").objects()){
            val t=field(n,"title",100)
            val q=field(n,"quote",500)
            require(titles.add(t)&&raw.contains(q))
            nodes.put(JSONObject().put("title",t).put("quote",q).put("topic",field(n,"topic",60))
                .put("summary",field(n,"summary",800)))
        }
        require(obj.getJSONArray("edges").length()<=60)
        for(e in obj.getJSONArray("edges").objects()){
            val a=field(e,"from",100)
            val b=field(e,"to",100)
            require(a in titles&&b in titles&&a!=b)
            edges.put(JSONObject().put("from",a).put("to",b).put("label",field(e,"label",80)))
        }
        return JSONObject().put("nodes",nodes).put("edges",edges)
    }
    fun merge(graph:JSONObject,batches:JSONArray):JSONObject{
        val nodes=graph.getJSONArray("nodes")
        val edges=graph.getJSONArray("edges")
        val topics=mutableMapOf<String,String>()
        val previous=mutableMapOf<Pair<String,String>,String>()
        for(n in nodes.objects()){
            if(n.optString("kind")=="TOPIC")topics[n.getString("title")]=n.getString("id")
            if(n.optString("kind")!="RECORD")previous[n.optString("topic") to n.getString("title")]=n.getString("id")
        }
        for(batch in batches.objects()){
            val result=batch.optJSONObject("result")?:continue
            val ids=mutableMapOf<String,String>()
            val key="raw:"+batch.getString("id")
            val stamp=batch.getString("date")
            val raw=batch.getString("raw")
            nodes.put(JSONObject().put("id",key).put("title","原文 · "+stamp).put("topic","原文")
                .put("kind","RECORD").put("summary",raw))
            for(n in result.getJSONArray("nodes").objects()){
                val title=n.getString("title")
                val topic=n.getString("topic")
                val id=key+":"+ids.size
                ids[title]=id
                val ref=JSONObject().put("label","Raw").put("locator",key).put("date",stamp).put("quote",n.getString("quote"))
                nodes.put(JSONObject().put("id",id).put("title",title).put("topic",topic)
                    .put("summary",n.getString("summary")).put("sources",JSONArray().put(ref)))
                edges.put(JSONArray().put(id).put(key).put("原文证据"))
                val hub=topics.getOrPut(topic){
                    val h="rawtopic:"+topic
                    nodes.put(JSONObject().put("id",h).put("title",topic).put("topic",topic).put("kind","TOPIC"))
                    h
                }
                edges.put(JSONArray().put(hub).put(id).put("包含"))
                previous.put(topic to title,id)?.let{old->if(old!=hub)edges.put(JSONArray().put(id).put(old).put("同领域同名 · 待对照"))}
            }
            for(e in result.getJSONArray("edges").objects())
                edges.put(JSONArray().put(ids.getValue(e.getString("from"))).put(ids.getValue(e.getString("to"))).put(e.getString("label")))
        }
        return graph
    }
}

internal class AtlasJournal(context:Context,private val token:String) {
    private val cache=AtomicFile(File(context.noBackupFilesDir,"atlas-cloud-v1.json"))
    private val file=AtomicFile(File(context.noBackupFilesDir,"atlas-raw-v1.json"))
    companion object {
        private val lock=Any()
        const val REPO="z2846852/mydiary"
        private const val ROOT="https://api.github.com/repos/z2846852/mydiary"
        private const val PATH="/contents/data/knowledge/atlas/"
    }
    fun read():JSONArray=synchronized(lock){
        try{JSONArray(String(file.readFully(),Charsets.UTF_8))}catch(e:java.io.FileNotFoundException){JSONArray()}
    }
    private fun write(a:JSONArray){
        val stream=file.startWrite()
        try{stream.write(a.toString().toByteArray());file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    fun add(text:String):JSONObject=synchronized(lock){
        val raw=text.trim()
        require(raw.length in 1..16000)
        val a=read()
        a.objects().firstOrNull{it.getString("raw")==raw}?.let{
            if(!it.has("_sync")){it.put("_sync","pending");write(a)}
            return@synchronized it
        }
        val n=JSONObject().put("id",UUID.randomUUID().toString()).put("raw",raw)
            .put("date",java.time.LocalDateTime.now().withNano(0).toString())
        write(a.put(n.put("_sync","pending")))
        n
    }
    private fun request(url:String,auth:String,body:JSONObject?=null,raw:Boolean=false,missing:Boolean=false):String{
        val c=URL(url).openConnection() as HttpsURLConnection
        require(url==ROOT || url.startsWith(ROOT+PATH))
        try{
            c.instanceFollowRedirects=false
            c.connectTimeout=12000;c.readTimeout=30000
            c.setRequestProperty("Authorization","Bearer "+auth)
            c.setRequestProperty("Accept",if(raw)"application/vnd.github.raw+json" else "application/json")
            c.setRequestProperty("User-Agent","MyThink-Atlas")
            if(body!=null){
                require(url==ROOT+PATH+"raw.json"||url==ROOT+PATH+AtlasReviewDocument.PATH)
                c.requestMethod="PUT"
                c.doOutput=true
                c.setRequestProperty("Content-Type","application/json")
                val bytes=body.toString().toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use{it.write(bytes)}
            }
            val code=c.responseCode
            if(missing&&code==404)return ""
            if(code !in 200..299)throw IllegalStateException("HTTP "+code)
            return c.inputStream.bufferedReader().use{it.readText()}
        }finally{c.disconnect()}
    }
    private fun verify(){
        check(token.isNotBlank()){"请先在设置填写 My Diary 凭据"}
        val r=JSONObject(request(ROOT,token))
        check(r.getBoolean("private")&&r.getString("full_name").equals(REPO,true)&&r.getString("default_branch")=="master"){"私有仓校验失败，已停止"}
    }
    fun cached():String?=synchronized(lock){
        try{String(cache.readFully(),Charsets.UTF_8)}catch(_:java.io.IOException){null}
    }
    private fun reviewSnapshot():AtlasReviewSnapshot{
        val path=ROOT+PATH+AtlasReviewDocument.PATH
        val meta=request(path+"?ref=master",token,missing=true)
        if(meta.isBlank())return AtlasReviewSnapshot(null,AtlasReviewDocument.parse(AtlasReviewDocument.empty()))
        val info=JSONObject(meta)
        require(info.optString("type")=="file")
        val sha=info.getString("sha")
        require(sha.matches(Regex("[a-f0-9]{40}")))
        val raw=request(path+"?ref=master",token,raw=true)
        return AtlasReviewSnapshot(sha,AtlasReviewDocument.parse(raw))
    }
    fun markReviewed(nodeId:String,decision:String):String{
        require(nodeId.length in 1..500&&nodeId.none{it.isISOControl()})
        require(decision=="OK"||decision=="NO")
        verify()
        val graphRaw=request(ROOT+PATH+"graph.json?ref=master",token,raw=true,missing=true)
        check(graphRaw.isNotBlank()){"私仓图谱不存在"}
        val node=JSONObject(graphRaw).getJSONArray("nodes").objects().firstOrNull{it.optString("id")==nodeId}
        require(node!=null&&node.optString("kind")!="TOPIC"&&node.optString("kind")!="RECORD"){"只能复核 My Diary 中的知识点"}
        for(attempt in 1..3){
            verify()
            val remote=reviewSnapshot()
            if(remote.ledger.records[nodeId]?.status==decision)return download()?:error("图谱文件不存在")
            val next=LinkedHashMap(remote.ledger.records)
            next[nodeId]=AtlasReviewMark(decision,Instant.now().toString())
            val body=JSONObject().put("message","data: review atlas node").put("branch","master")
                .put("content",Base64.encodeToString(AtlasReviewDocument.encode(remote.ledger.baselineNodeIds,next).toByteArray(Charsets.UTF_8),Base64.NO_WRAP))
            remote.sha?.let{body.put("sha",it)}
            try{request(ROOT+PATH+AtlasReviewDocument.PATH,token,body)}
            catch(e:IllegalStateException){
                if(attempt<3&&e.message in listOf("HTTP 409","HTTP 422"))continue
                throw e
            }
            val verified=reviewSnapshot()
            check(verified.ledger.records[nodeId]?.status==decision){"复核状态回读不一致"}
            return download()?:error("图谱文件不存在")
        }
        error("复核状态冲突，请刷新后重试")
    }
    fun uploadNotes(){
        verify()
        val snapshot=JSONArray()
        for(row in read().objects())if(AtlasQueue.isNote(row))snapshot.put(row)
        if(snapshot.length()==0)return
        val path=ROOT+PATH+"raw.json"
        for(attempt in 1..3){
            val meta=request(path+"?ref=master",token,missing=true)
            val old=if(meta.isEmpty())"" else JSONObject(meta).getString("sha")
            val cloud=if(old.isBlank())JSONArray() else JSONArray(request(path+"?ref=master",token,raw=true))
            val size=cloud.length()
            AtlasQueue.append(cloud,snapshot,false)
            if(cloud.length()!=size){
                verify()
                val body=JSONObject().put("message","Append atlas Raw").put("branch","master")
                    .put("content",Base64.encodeToString(cloud.toString().toByteArray(),Base64.NO_WRAP))
                if(old.isNotBlank())body.put("sha",old)
                try{request(path,token,body)}
                catch(e:IllegalStateException){
                    if(attempt<3 && e.message in listOf("HTTP 409","HTTP 422"))continue
                    throw e
                }
            }
            synchronized(lock){write(AtlasQueue.reconcile(read(),cloud))}
            return
        }
    }
    fun download():String?{
        verify()
        val raw=request(ROOT+PATH+"graph.json?ref=master",token,raw=true,missing=true)
        if(raw.isBlank())return null
        val obj=JSONObject(raw)
        val ids=mutableSetOf<String>()
        for(n in obj.getJSONArray("nodes").objects()){
            require(n.get("title") is String && n.get("id") is String)
            require(n.getString("id").isNotBlank()&&ids.add(n.getString("id")))
        }
        val links=obj.getJSONArray("edges")
        for(i in 0 until links.length()){
            val pair=links.optJSONArray(i)
            val a=pair?.getString(0)?:links.getJSONObject(i).getString("from")
            val b=pair?.getString(1)?:links.getJSONObject(i).getString("to")
            require(a in ids&&b in ids)
        }
        AtlasReviewDocument.decorate(obj,reviewSnapshot().ledger)
        val text=obj.put("origin","My Diary").toString()
        synchronized(lock){
            val stream=cache.startWrite()
            try{stream.write(text.toByteArray());cache.finishWrite(stream)}
            catch(e:Exception){cache.failWrite(stream);throw e}
        }
        return text
    }
}

/** Remote fields belong to the processor. Never upload local state or replace existing entries. */
internal object AtlasQueue {
    fun isNote(n:JSONObject):Boolean{
        val raw=n.optString("raw")
        val header=raw.substringBefore('\n')
        return header.startsWith("@atlas:") && header.length in 8..507 &&
            header.none{it.isISOControl()} && raw.substringAfter('\n',"").isNotBlank()
    }
    fun pendingNotes(a:JSONArray)=a.objects().count{isNote(it)&&it.optString("_sync")=="pending"}
    fun pending(a:JSONArray)=a.objects().count{it.optString("_sync")=="pending"}
    fun append(remote:JSONArray,local:JSONArray,legacy:Boolean){
        val ids=remote.objects().associateBy{it.getString("id")}.toMutableMap()
        for(n in local.objects()){
            val id=n.getString("id")
            val found=ids[id]
            if(found!=null){
                check(found.getString("raw")==n.getString("raw")){"同编号原文不一致，未覆盖"}
                continue
            }
            if(n.optString("_sync")!="pending" && !(legacy&&!n.has("_sync")))continue
            val entry=JSONObject().put("id",id).put("date",n.getString("date")).put("raw",n.getString("raw"))
            remote.put(entry)
            ids[id]=entry
        }
    }
    fun reconcile(local:JSONArray,remote:JSONArray):JSONArray{
        val ids=remote.objects().associateBy{it.getString("id")}
        val out=JSONArray()
        for(n in local.objects())if(n.getString("id") !in ids)out.put(n)
        for(n in remote.objects()){
            val entry=JSONObject(n.toString()).put("_sync","sent")
            val result=entry.optJSONObject("result")
            if(result!=null && runCatching{AtlasRaw.checked(entry.getString("raw"),result.toString())}.isFailure)
                entry.remove("result")
            out.put(entry)
        }
        return out
    }
}
