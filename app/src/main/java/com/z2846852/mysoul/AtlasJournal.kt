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

/** Additive human review history. Legacy review.json stays readable by older apps. */
internal data class AtlasReviewEvent(val id:String,val nodeId:String,val status:String,val reviewedAt:String,
                                     val note:String="",val source:String="human",val fingerprint:String="")
internal object AtlasReviewEvents {
    const val PATH="review_events.json"
    val decisions=setOf("OK","NO","DENIED","MISATTRIBUTED","UNVERIFIED")
    private val order=compareBy<AtlasReviewEvent>{Instant.parse(it.reviewedAt)}
        .thenBy{if(it.source=="legacy")0 else 1}.thenBy{it.id}
    fun valid(e:AtlasReviewEvent):Boolean =
        e.id.length in 1..100 && e.id.none{it.isISOControl()} &&
        (e.fingerprint.isEmpty()||e.fingerprint.matches(Regex("[a-f0-9]{64}"))) &&
        e.nodeId.length in 1..500 && e.nodeId.none{it.isISOControl()} &&
        e.status in decisions && e.note.length<=16000 && e.source in setOf("human","legacy") &&
        (e.source!="legacy" || (e.status in setOf("OK","NO") && e.note.isEmpty())) &&
        runCatching{Instant.parse(e.reviewedAt)}.isSuccess
    fun row(e:AtlasReviewEvent)=JSONObject().put("event_id",e.id).put("node_id",e.nodeId)
        .put("status",e.status).put("reviewed_at",e.reviewedAt).put("note",e.note).put("source",e.source)
        .apply{if(e.fingerprint.isNotEmpty())put("evidence_fingerprint",e.fingerprint)}
    fun event(r:JSONObject)=AtlasReviewEvent(r.getString("event_id"),r.getString("node_id"),
        r.getString("status"),r.getString("reviewed_at"),r.getString("note"),r.getString("source"),r.optString("evidence_fingerprint"))
        .also{require(valid(it))}
    fun merge(vararg lists:List<AtlasReviewEvent>):List<AtlasReviewEvent>{
        val events=linkedMapOf<String,AtlasReviewEvent>()
        for(e in lists.asSequence().flatten()){
            require(valid(e))
            val old=events.putIfAbsent(e.id,e)
            check(old==null||old==e){"同编号复核历史不一致，未覆盖"}
        }
        require(events.size<=100_000)
        return events.values.sortedWith(order)
    }
    fun parse(raw:String):List<AtlasReviewEvent> = AtlasCloudLedger.read(null,raw).let{
        check(it.canRewrite){"复核历史含未知字段；旧版不能安全重写"}
        it.events
    }
    fun encode(events:List<AtlasReviewEvent>):String {
        val rows=JSONArray()
        merge(events).forEach{rows.put(row(it))}
        return JSONObject().put("schema_version",1).put("events",rows).toString(2).plus("\n")
            .also{require(it.toByteArray(Charsets.UTF_8).size<=8_000_000)}
    }
    fun legacy(ledger:AtlasReviewLedger)=ledger.records.map{(node,mark)->
        val key=JSONArray().put(node).put(mark.status).put(mark.reviewedAt).toString()
        AtlasReviewEvent("legacy-"+UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)),
            node,mark.status,mark.reviewedAt,source="legacy")
    }
    fun decorate(graph:JSONObject,events:List<AtlasReviewEvent>,pending:Set<String> = emptySet(),
                 previous:JSONObject?=null):JSONObject{
        val old=previous?.optJSONArray("nodes")?.objects()?.associateBy{it.getString("id")}.orEmpty()
        val byNode=merge(previous?.let(::cachedEvents).orEmpty(),events).groupBy{it.nodeId}
        for(node in graph.getJSONArray("nodes").objects()){
            val rows=byNode[node.getString("id")].orEmpty()
            val prior=old[node.getString("id")]
            val priorEvent=prior?.optJSONArray("reviewHistory")?.optJSONObject(0)?.optString("event_id")
            val remembered=node.optString("legacyChangedFor")
            node.remove("reviewHistory");node.remove("reviewPending");node.remove("reviewSource")
            node.remove("legacyChangedFor");node.remove("humanReviewStale")
            if(rows.isNotEmpty()){
                val latest=rows.last()
                val stale=if(latest.fingerprint.isNotEmpty())latest.fingerprint!=AtlasAIReview.fingerprint(node)
                    else {
                        // Legacy decisions cannot prove what the person saw. Track only observed changes.
                        val changed=remembered==latest.id || (prior!=null && priorEvent==latest.id &&
                            (prior.optString("legacyChangedFor")==latest.id || AtlasAIReview.fingerprint(prior)!=AtlasAIReview.fingerprint(node)))
                        if(changed)node.put("legacyChangedFor",latest.id)
                        changed || (latest.status=="OK" && node.optString("status") in setOf("过期","疑似过期"))
                    }
                node.put("humanReviewStale",stale)
                val history=JSONArray()
                rows.asReversed().forEach{history.put(row(it).put("pending",it.id in pending))}
                node.put("reviewStatus",latest.status).put("reviewedAt",latest.reviewedAt)
                    .put("reviewHistory",history).put("reviewPending",latest.id in pending).put("reviewSource",latest.source)
            }
        }
        return graph
    }
    fun cachedEvents(graph:JSONObject)=graph.getJSONArray("nodes").objects().flatMap{node->
        node.optJSONArray("reviewHistory")?.objects()?.map(::event) ?: run {
            val status=node.optString("reviewStatus")
            val stamp=node.optString("reviewedAt")
            val id=node.getString("id")
            if(status in setOf("OK","NO") && runCatching{Instant.parse(stamp)}.isSuccess)
                legacy(AtlasReviewLedger(emptySet(),mapOf(id to AtlasReviewMark(status,stamp))))
            else emptyList()
        }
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
    private val intakeContext=context.applicationContext
    @Volatile var cocoonTransferWarning=false
        private set
    fun retainedGraph(raw:JSONObject):JSONObject {
        runCatching{CocoonGraphIntake.local(intakeContext)}
        runCatching{CocoonGraphIntake.sameDevice(intakeContext)}
        val demo=intakeContext.assets.open("cocoon/legacy-demo-sha256.txt").bufferedReader().useLines{it.toSet()}
        return CocoonGraphIntake.overlay(raw,runCatching{CocoonIntake.held(intakeContext)}.getOrDefault(emptyList()),demo)
    }
    private val cache=AtomicFile(File(context.noBackupFilesDir,"atlas-cloud-v1.json"))
    private val correctionsFile=AtomicFile(File(context.noBackupFilesDir,"atlas-corrections-v1.json"))
    private val file=AtomicFile(File(context.noBackupFilesDir,"atlas-raw-v1.json"))
    private val reviewFile=AtomicFile(File(context.noBackupFilesDir,"atlas-review-events-v1.json"))
    // Distinct from the upload queue. Includes acknowledged nodes temporarily absent from graph.json.
    private val receivedFile=AtomicFile(File(context.noBackupFilesDir,"atlas-received-review-events-v1.json"))
    private fun cachedGraph()=try{JSONObject(String(cache.readFully(),Charsets.UTF_8))}
        catch(_:java.io.FileNotFoundException){null}
    private fun received(prior:JSONObject?, local:List<AtlasReviewEvent>):List<AtlasReviewEvent>{
        val saved=try{AtlasReviewEvents.parse(String(receivedFile.readFully(),Charsets.UTF_8))}
            catch(_:java.io.FileNotFoundException){emptyList()}
        // Old app versions kept receipts only within graph nodes. Never promote a pending item to a receipt.
        val queued=local.map{it.id}.toSet()
        return AtlasReviewEvents.merge(saved,prior?.let{AtlasReviewEvents.cachedEvents(it)}.orEmpty().filterNot{it.id in queued})
    }
    private fun saveReceived(rows:List<AtlasReviewEvent>){
        val bytes=AtlasReviewEvents.encode(rows).toByteArray(Charsets.UTF_8)
        val out=receivedFile.startWrite()
        try{out.write(bytes);receivedFile.finishWrite(out)}catch(e:Throwable){receivedFile.failWrite(out);throw e}
    }
    private fun pendingReviews():List<AtlasReviewEvent> = synchronized(lock){
        try{AtlasReviewEvents.parse(String(reviewFile.readFully(),Charsets.UTF_8))}
        catch(_:java.io.FileNotFoundException){emptyList()}
    }
    private fun writeReviews(events:List<AtlasReviewEvent>){
        val stream=reviewFile.startWrite()
        try{stream.write(AtlasReviewEvents.encode(events).toByteArray(Charsets.UTF_8));reviewFile.finishWrite(stream)}
        catch(e:Exception){reviewFile.failWrite(stream);throw e}
    }
    fun pendingReviewCount()=pendingReviews().size
    companion object {
        private val lock=Any()
        private val correctionsLock=Any()
        private val networkLock=Any()
        const val REPO="z2846852/mydiary"
        private const val ROOT="https://api.github.com/repos/z2846852/mydiary"
        private const val RESULTS="/contents/data/mytodo/action-results/v1/"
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
    private fun request(url:String,auth:String,body:JSONObject?=null,raw:Boolean=false,missing:Boolean=false,
                        limit:Int?=null):String{
        val c=URL(url).openConnection() as HttpsURLConnection
        val treePrefix=ROOT+"/git/trees/"
        val archiveTree=url.startsWith(treePrefix)&&url.removePrefix(treePrefix).matches(Regex("master|[a-f0-9]{40}"))
        require(url==ROOT || (body==null && url==ROOT+"/git/ref/heads/master") || url.startsWith(ROOT+PATH) || (body==null && (url.startsWith(ROOT+RESULTS)||archiveTree)))
        try{
            c.instanceFollowRedirects=false
            c.connectTimeout=12000;c.readTimeout=30000
            c.setRequestProperty("Authorization","Bearer "+auth)
            c.setRequestProperty("Accept",if(raw)"application/vnd.github.raw+json" else "application/json")
            c.setRequestProperty("User-Agent","MyThink-Atlas")
            if(body!=null){
                require(url==ROOT+PATH+"raw.json"||url==ROOT+PATH+AtlasReviewEvents.PATH||url==ROOT+PATH+CorrectionDecisions.PATH)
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
            if(limit!=null){
                val out=java.io.ByteArrayOutputStream()
                c.inputStream.use{input->
                    val buffer=ByteArray(8192)
                    while(true){
                        val size=input.read(buffer)
                        if(size<0)break
                        require(out.size()+size<=limit)
                        out.write(buffer,0,size)
                    }
                }
                return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
            }
            return c.inputStream.bufferedReader().use{it.readText()}
        }finally{c.disconnect()}
    }
    private fun verify(){
        check(token.isNotBlank()){"请先在设置填写 My Diary 凭据"}
        val r=JSONObject(request(ROOT,token))
        check(r.getBoolean("private")&&r.getString("full_name").equals(REPO,true)&&r.getString("default_branch")=="master"){"私有仓校验失败，已停止"}
    }
    // 纠偏原文与图谱、家庭共享、投稿和人工复核队列完全分开。
    private val decisionFile=AtomicFile(File(context.noBackupFilesDir,"atlas-human-correction-decisions-v1.json"))
    fun decisions():List<CorrectionDecision> = synchronized(correctionsLock) {
        try{CorrectionDecisions.parse(String(decisionFile.readFully(),Charsets.UTF_8))}
        catch(_:java.io.FileNotFoundException){emptyList()}
    }
    private fun saveDecisions(rows:List<CorrectionDecision>){
        val bytes=CorrectionDecisions.encode(rows).toByteArray(Charsets.UTF_8)
        val stream=decisionFile.startWrite()
        try{stream.write(bytes);decisionFile.finishWrite(stream)}catch(e:Throwable){decisionFile.failWrite(stream);throw e}
    }
    fun decide(source:String,kind:String,note:String)=synchronized(correctionsLock){
        require(cachedCorrections()?.events?.containsKey(source)==true){"原记录不可用"}
        saveDecisions(CorrectionDecisions.merge(decisions(),listOf(CorrectionDecisions.new(source,kind,note))))
    }
    // Only a read-back from the verified private repository acknowledges an event.
    private val decisionReceipts=AtomicFile(File(context.noBackupFilesDir,"atlas-correction-receipts-v1.json"))
    private fun acknowledged():Set<String> = try{
        val a=JSONArray(String(decisionReceipts.readFully(),Charsets.UTF_8))
        (0 until a.length()).map{a.getString(it)}.toSet()
    }catch(_:java.io.FileNotFoundException){emptySet()}
    fun pendingDecisionCount():Int=synchronized(correctionsLock){
        val known=acknowledged()
        decisions().count{it.id !in known}
    }
    private fun acknowledge(rows:List<CorrectionDecision>)=synchronized(correctionsLock){
        val old=acknowledged();val next=old+rows.map{it.id}
        if(old!=next){
            val out=decisionReceipts.startWrite()
            try{out.write(JSONArray(next.sorted()).toString().toByteArray(Charsets.UTF_8));decisionReceipts.finishWrite(out)}
            catch(e:Exception){decisionReceipts.failWrite(out);throw e}
        }
    }
    fun pendingSyncCount()=AtlasQueue.pendingNotes(read())+pendingReviewCount()+pendingDecisionCount()
    private fun decisionSnapshot():Pair<String?,List<CorrectionDecision>>{
        val path=ROOT+PATH+CorrectionDecisions.PATH+"?ref=master"
        val meta=request(path,token,missing=true,limit=2_000_000)
        if(meta.isBlank())return null to emptyList()
        val info=JSONObject(meta);val sha=info.getString("sha")
        require(info.optString("type")=="file" && info.getString("path")=="data/knowledge/atlas/"+CorrectionDecisions.PATH &&
            sha.matches(Regex("[a-f0-9]{40}")) && info.getInt("size") in 1..CorrectionDecisions.MAX_BYTES)
        val raw=request(path,token,raw=true,limit=CorrectionDecisions.MAX_BYTES)
        val b=raw.toByteArray(Charsets.UTF_8)
        val md=java.security.MessageDigest.getInstance("SHA-1")
        md.update(("blob "+b.size+"\u0000").toByteArray(Charsets.US_ASCII))
        require(md.digest(b).joinToString(""){"%02x".format(it)}==sha){"私仓已变化，请再同步"}
        return sha to CorrectionDecisions.parse(raw)
    }
    fun syncDecisions(upload:Boolean){
        verify()
        CorrectionSync.run(upload,::decisionSnapshot,{remote->synchronized(correctionsLock){
            val original=decisions()
            CorrectionDecisions.merge(remote,original).also{if(it!=original)saveDecisions(it)}
        }},::acknowledge){sha,all->
            val body=JSONObject().put("branch","master").put("message","data: append human correction decisions")
                .put("content",Base64.encodeToString(CorrectionDecisions.encode(all).toByteArray(Charsets.UTF_8),Base64.NO_WRAP))
            sha?.let{body.put("sha",it)}
            request(ROOT+PATH+CorrectionDecisions.PATH,token,body)
        }

    }

    private fun archiveNames(id:String):List<String>{
        verify()
        val dir=ROOT+RESULTS+id
        val raw=request(dir+"?ref=master",token,missing=true,limit=2_000_000)
        if(raw.isBlank())return emptyList()
        val files=JSONArray(raw).objects()
        val names=if(files.size<1000)files.map{
            require(it.getString("type")=="file");it.getString("name")
        } else {
            // Contents stops at 1,000 entries. Walk only the linked task directory, not the private repository recursively.
            var tree="master"
            fun entries():List<JSONObject>{
                require(tree=="master"||tree.matches(Regex("[a-f0-9]{40}")))
                val result=JSONObject(request(ROOT+"/git/trees/"+tree,token,limit=8_000_000))
                check(!result.getBoolean("truncated")){"目录清单不完整；未当作完整历史"}
                return result.getJSONArray("tree").objects()
            }
            for(segment in listOf("data","mytodo","action-results","v1",id)){
                tree=entries().single{it.getString("type")=="tree"&&it.getString("path")==segment}.getString("sha")
            }
            entries().map{require(it.getString("type")=="blob");it.getString("path")}
        }
        return ActionArchive.index(names)
    }
    fun actionHistory(source:String,kind:String,catalog:List<String>?,offset:Int):ActionArchivePage{
        val direct=ActionBridge.taskId(source,kind)
        val card=source.removePrefix("horizon:").takeIf{kind=="node"&&source.startsWith("horizon:")&&it.matches(Regex("[a-zA-Z0-9_-]{1,100}"))}
        val legacy=card?.let{java.util.UUID.nameUUIDFromBytes(("mytodo:cocoon:v1:"+it).toByteArray(Charsets.UTF_8)).toString()}
        val byName=linkedMapOf<String,String>()
        if(legacy!=null)archiveNames(legacy).forEach{byName[it]=legacy}
        archiveNames(direct).forEach{byName[it]=direct}
        val names=catalog?:ActionArchive.index(byName.keys.toList())
        return ActionArchive.page(names,offset){name->
            val id=byName[name]?:error("原行动记录不可读取")
            val row=JSONObject(request(ROOT+RESULTS+id+"/"+name+"?ref=master",token,raw=true,limit=32000))
            val provenance=if(id==legacy)row.optString("todo_source_id")==card&&row.optString("todo_source_kind")=="cocoon"
                else row.optString("think_source_id")==source&&row.optString("think_source_kind")==kind
            require(row.getInt("schema")==1 && row.getString("type")=="mytodo_action_history" &&
                row.getString("task_id")==id && provenance && row.getString("event_id")+".json"==name)
            val status=mapOf("open" to "重新打开","done" to "已完成","closed" to "未完成").getValue(row.getString("status"))
            val at=row.getLong("changed_at_ms")
            at to (java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at))+" · "+status+"\n"+
                row.getString("title")+row.getString("note").let{if(it.isBlank())"" else "\n"+it})
        }
    }
    fun cachedCorrections():AtlasCorrections?=synchronized(correctionsLock){
        try{AtlasCorrections.parse(String(correctionsFile.readFully(),Charsets.UTF_8))}
        catch(_:java.io.FileNotFoundException){null}
    }
    fun downloadCorrections():AtlasCorrections?{
        verify()
        val raw=request(ROOT+PATH+AtlasCorrections.PATH+"?ref=master",token,raw=true,missing=true,
            limit=AtlasCorrections.MAX_BYTES)
        if(raw.isEmpty())return null
        val data=AtlasCorrections.parse(raw)
        synchronized(correctionsLock){
            cachedCorrections()?.let{data.requireExtensionOf(it)}
            val stream=correctionsFile.startWrite()
            try{stream.write(raw.toByteArray(Charsets.UTF_8));correctionsFile.finishWrite(stream)}
            catch(e:Exception){correctionsFile.failWrite(stream);throw e}
        }
        return data
    }
    fun cached():String?=synchronized(lock){
        try{
            val graph=retainedGraph(JSONObject(String(cache.readFully(),Charsets.UTF_8)))
            val pending=pendingReviews()
            AtlasReviewEvents.decorate(graph,AtlasReviewEvents.merge(received(graph,pending),pending),
                pending.map{it.id}.toSet())
            AtlasAIReview.refresh(graph).toString()
        }catch(_:java.io.IOException){
            val local=retainedGraph(CocoonGraphIntake.bare())
            local.takeIf{it.getJSONArray("nodes").length()>0}?.toString()
        }
    }
    private fun pinned()=AtlasPinnedRead({
        val ref=JSONObject(request(ROOT+"/git/ref/heads/master",token,limit=16000))
        check(ref.getString("ref")=="refs/heads/master")
        ref.getJSONObject("object").let{check(it.getString("type")=="commit");it.getString("sha")}
    }){name,rev,raw->
        request(ROOT+PATH+name+"?ref="+rev,token,raw=raw,missing=true,
            limit=if(!raw)2_000_000 else if(name==AtlasReviewEvents.PATH||name==AtlasReviewDocument.PATH)8_000_000 else null)
    }
    private fun legacy(view:AtlasPinnedRead):List<AtlasReviewEvent> = AtlasReviewEvents.legacy(legacyLedger(view))
    private fun legacyLedger(view:AtlasPinnedRead):AtlasReviewLedger{
        val raw=view.read(AtlasReviewDocument.PATH)
        return if(raw.isEmpty())AtlasReviewLedger(emptySet(),emptyMap()) else AtlasReviewDocument.parse(raw)
    }
    private fun snapshot(view:AtlasPinnedRead,name:String):Pair<String?,String?>{
        val meta=view.read(name,false)
        if(meta.isEmpty())return null to null
        val info=JSONObject(meta)
        require(info.getString("type")=="file" && info.getString("path")=="data/knowledge/atlas/"+name)
        val sha=info.getString("sha").also{require(it.matches(Regex("[a-f0-9]{40}")))}
        val text=view.read(name)
        check(text.isNotEmpty()){ "云端文件内容缺失或为空，未覆盖" }
        return sha to text
    }
    private fun eventsSnapshot(view:AtlasPinnedRead):AtlasCloudLedger{
        val (sha,text)=snapshot(view,AtlasReviewEvents.PATH)
        return AtlasCloudLedger.read(sha,text)
    }
    fun markReviewed(nodeId:String,decision:String,note:String,seenFingerprint:String):String=synchronized(lock){
        require(decision in AtlasReviewEvents.decisions)
        val graph=JSONObject(cached()?:error("先同步私仓图谱"))
        val node=graph.getJSONArray("nodes").objects().firstOrNull{it.optString("id")==nodeId}
        require(node!=null&&node.optString("kind")!="TOPIC"&&node.optString("kind")!="RECORD"){"只能复核知识点"}
        require(seenFingerprint==AtlasAIReview.fingerprint(node)){"证据已更新，请重新查看"}
        val event=AtlasReviewEvent(UUID.randomUUID().toString(),nodeId,decision,Instant.now().toString(),note.trim(),fingerprint=seenFingerprint)
        require(AtlasReviewEvents.valid(event))
        val rows=AtlasReviewEvents.merge(pendingReviews(),listOf(event))
        AtlasReviewEvents.decorate(graph,AtlasReviewEvents.merge(AtlasReviewEvents.cachedEvents(graph),rows),
            rows.map{it.id}.toSet())
        val updated=AtlasAIReview.refresh(graph).toString()
        writeReviews(rows)
        updated
    }
    fun uploadReviews()=synchronized(networkLock){
        verify()
        val (known,local)=synchronized(lock){val rows=pendingReviews();received(cachedGraph(),rows) to rows}
        AtlasHistorySync.upload(known,local,{
            val view=pinned(); eventsSnapshot(view) to legacy(view)
        }){sha,text->put(AtlasReviewEvents.PATH,"data: append atlas human review events",sha,text)}
    }
    private fun put(name:String,message:String,sha:String?,text:String){
        val body=JSONObject().put("message",message).put("branch","master")
            .put("content",Base64.encodeToString(text.toByteArray(Charsets.UTF_8),Base64.NO_WRAP))
        sha?.let{body.put("sha",it)}
        request(ROOT+PATH+name,token,body)
    }
    fun uploadNotes()=synchronized(networkLock){
        verify()
        val local=JSONArray()
        for(row in read().objects())if(AtlasQueue.isNote(row))local.put(row)
        AtlasNoteSync.run(local,{
            val (sha,text)=snapshot(pinned(),"raw.json"); AtlasRawSnapshot(sha,text)
        },{sha,text->verify();put("raw.json","Append atlas Raw",sha,text)},
            {receipt->synchronized(lock){write(AtlasQueue.reconcile(read(),receipt))}})
    }
    fun download():String?=synchronized(networkLock){
        verify()
        val view=pinned()
        cocoonTransferWarning=runCatching{CocoonGraphIntake.pull(intakeContext,token)}.isFailure
        val raw=view.read("graph.json")
        if(raw.isBlank())return cached()
        val obj=retainedGraph(JSONObject(raw))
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
        val legacy=legacyLedger(view)
        AtlasReviewDocument.decorate(obj,legacy)
        val remote=AtlasReviewEvents.merge(eventsSnapshot(view).events,AtlasReviewEvents.legacy(legacy))
        val remoteById=remote.associateBy{it.id}
        val aiRaw=view.read(AtlasAIReview.PATH)
        val aiEvents=if(aiRaw.isBlank())emptyList() else AtlasAIReview.parse(aiRaw)
        synchronized(lock){
            val local=pendingReviews()
            val pending=local.filter{remoteById[it.id]==null}
            // Never accept derived review state from graph.json.
            obj.getJSONArray("nodes").objects().forEach{it.remove("legacyChangedFor")}
            val previous=cachedGraph()
            val known=received(previous,local)
            AtlasHistorySync.extension(known,remote)
            // Out-of-order or incomplete cloud data never turns a previously confirmed decision back into pending.
            AtlasReviewEvents.decorate(obj,AtlasReviewEvents.merge(remote,local),pending.map{it.id}.toSet(),previous)
            AtlasAIReview.fromCloud(obj,aiEvents,previous)
            val text=obj.put("origin","My Diary").toString()
            if(known!=remote || !receivedFile.baseFile.exists())saveReceived(remote)
            val stream=cache.startWrite()
            try{stream.write(text.toByteArray());cache.finishWrite(stream)}
            catch(e:Exception){cache.failWrite(stream);throw e}
            if(pending!=local)writeReviews(pending)
            return text
        }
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
        val ids=index(remote).toMutableMap()
        for(n in local.objects()){
            val id=n.getString("id")
            val found=ids[id]
            if(found!=null){
                check(sameOriginal(found,n)){"同编号原文不一致，未覆盖"}
                continue
            }
            if(n.optString("_sync")!="pending" && !(legacy&&!n.has("_sync")))continue
            val entry=JSONObject().put("id",id).put("date",n.getString("date")).put("raw",n.getString("raw"))
            remote.put(entry)
            ids[id]=entry
        }
    }
    fun sameOriginal(a:JSONObject,b:JSONObject)=a.getString("raw")==b.getString("raw") && a.getString("date")==b.getString("date")
    fun index(rows:JSONArray):Map<String,JSONObject> = rows.objects().associateBy{it.getString("id")}
        .also{check(it.size==rows.length()){ "云端原文编号重复，未覆盖" }}
    fun reconcile(local:JSONArray,remote:JSONArray):JSONArray{
        val ids=index(remote)
        val out=JSONArray()
        for(n in local.objects()){
            val found=ids[n.getString("id")]
            if(found==null)out.put(n) else check(sameOriginal(n,found)){"同编号原文不一致，未覆盖"}
        }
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
