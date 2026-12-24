package com.z2846852.mysoul
import android.content.Context
import org.json.JSONObject
import org.json.JSONArray

internal object CocoonGraphIntake {
    fun local(c:Context):CocoonIntake.Payload {
        val p=c.getSharedPreferences("horizon_notes",Context.MODE_PRIVATE)
        val cache=p.getString("facts_catalog_v1",null)?.let(HorizonFacts::parse).orEmpty()
        // Old Think fallback was a bundled sample catalog. Exclude exact shipped samples only
        // unless explicitly downloaded by this version; remote originals are fetched separately.
        val demo=runCatching{c.assets.open("cocoon/legacy-demo-sha256.txt").bufferedReader().useLines{it.toSet()}}.getOrDefault(emptySet())
        val reacted=HorizonLocal(c).state().events.mapTo(hashSetOf()){it.card}
        val visible=cache.filter { fingerprint(it) !in demo || it.id in reacted }
        return CocoonIntake.retain(c,CocoonIntake.capture(c,"com.z2846852.mythink",visible))
    }
    fun fingerprint(e:HorizonFacts.Entry):String {
        val md=java.security.MessageDigest.getInstance("SHA-256")
        for(f in listOf(e.id,e.keyword,e.title,e.detail,e.source,e.extraSource.orEmpty(),e.topic)){
            val b=f.toByteArray(Charsets.UTF_8);md.update((b.size.toString()+":").toByteArray(Charsets.US_ASCII));md.update(b)
        }
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun sameDevice(c:Context) {
        if(!ActionBridge.official(c.packageManager,ActionBridge.TODO))return
        val base=android.net.Uri.parse("content://com.z2846852.mytodo.cocoon.intake/v1/snapshots")
        c.contentResolver.query(base,arrayOf("sha256"),null,null,null)?.use { cursor ->
            val index=cursor.getColumnIndexOrThrow("sha256")
            while(cursor.moveToNext()){
                val sha=cursor.getString(index);require(sha.matches(Regex("[0-9a-f]{64}")))
                if(CocoonIntake.held(c).any{it.sha==sha})continue
                val raw=requireNotNull(c.contentResolver.openInputStream(android.net.Uri.withAppendedPath(base,sha))).use{
                    readBounded(it)
                }
                require(CocoonIntake.parse(raw).sha==sha)
                CocoonIntake.retain(c,raw)
            }
        }
    }
    fun readBounded(input:java.io.InputStream):String {
        val b=ByteArray(8192);val out=java.io.ByteArrayOutputStream()
        while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=CocoonIntake.MAX);out.write(b,0,n)}
        return String(out.toByteArray(),Charsets.UTF_8)
    }

    // Opening or refreshing a graph only receives already-authorized private sources.
    fun pull(c:Context,token:String) {
        val cloud=CocoonIntake.PrivateRepo(token)
        receiveSources({cloud.download(c)},{CocoonIntake.retain(c,cloud.oldSources())})
    }
    internal fun receiveSources(readTransfers:()->Unit, readOriginals:()->Unit) {
        readTransfers()
        readOriginals()
    }
    // Only the positive button in the one-shot consent dialog may call this.
    fun backupLocalOnce(c:Context,token:String):Int {
        val cloud=CocoonIntake.PrivateRepo(token)
        local(c)
        val sent=c.getSharedPreferences("cocoon-intake-sent-v1",Context.MODE_PRIVATE)
        var added=0
        for(item in CocoonIntake.held(c).filter{it.source=="com.z2846852.mythink"&&CocoonIntake.hasData(it)}){
            if(!sent.getBoolean(item.sha,false)){
                cloud.upload(item)
                check(sent.edit().putBoolean(item.sha,true).commit())
                added++
            }
        }
        return added
    }
    fun bare()=JSONObject().put("origin","My Diary").put("nodes",JSONArray()).put("edges",JSONArray())
    private fun rows(a:JSONArray)=(0 until a.length()).map{a.getJSONObject(it)}
    /** Adds source-scoped evidence only, never a confirmed assertion. Exact card IDs collapse.
     * Inconsistent old revisions are kept separately as quoted source evidence, not silently resolved. */
    fun overlay(base:JSONObject,payloads:List<CocoonIntake.Payload>,demo:Set<String> = emptySet()):JSONObject {
        val graph=JSONObject(base.toString())
        val nodes=graph.getJSONArray("nodes")
        val byId=rows(nodes).associateBy{it.getString("id")}.toMutableMap()
        val notes=sortedMapOf<String,MutableList<JSONObject>>()
        val facts=sortedMapOf<String,MutableList<JSONObject>>()
        val eventRows=sortedMapOf<String,MutableList<JSONObject>>()
        val linked=sortedSetOf<String>()
        fun add(map:MutableMap<String,MutableList<JSONObject>>,id:String,s:JSONObject){
            val group=map.getOrPut(id){mutableListOf()}
            if(group.none{it.toString()==s.toString()})group.add(s)
        }
        for(p in payloads){
            for(n in rows(p.body.getJSONArray("notes")))add(notes,n.getString("id"),JSONObject(n.toString()))
            for(f in rows(p.body.getJSONArray("catalog")))add(facts,f.getString("id"),JSONObject(f.toString()))
            for(e in rows(p.body.getJSONObject("reactions").getJSONArray("events")))add(eventRows,e.getString("card"),JSONObject(e.toString()))
            for(link in rows(p.body.getJSONArray("linked_actions")))linked.add(link.getString("card_id"))
        }
        val ids=(notes.keys+facts.keys+eventRows.keys+linked).distinct().sorted()
        for(id in ids){
            val noteRows=notes[id].orEmpty().sortedBy{it.toString()}
            val factRows=facts[id].orEmpty().sortedBy{it.toString()}
            val events=eventRows[id].orEmpty().sortedWith(compareBy<JSONObject>{it.optLong("time_ms")}.thenBy{it.toString()})
            val acted=noteRows.isNotEmpty()||events.isNotEmpty()||id in linked
            if(!acted && factRows.all{row->runCatching {
                val one=HorizonFacts.parse(JSONObject().put("schema",1).put("facts",JSONArray().put(row)).toString()).single()
                fingerprint(one) in demo
            }.getOrDefault(false)})continue
            // Orphan reactions preserve the card ID, but cannot invent missing source text.
            val variant=noteRows.firstOrNull()?:factRows.firstOrNull()
            val title=variant?.optString("title")?.takeIf{it.isNotBlank()}?:"旧标记 · "+id
            val sources=JSONArray()
            fun evidence(label:String,key:String,quote:String,url:String?=null){
                val ref=JSONObject().put("label",label).put("locator",key).put("quote",quote)
                if(url!=null) ref.put("url",url)
                sources.put(ref)
            }
            for(n in noteRows){
                evidence("本人旧手记", "旧茧房｜"+id+"｜"+CocoonIntake.digest(n.toString()).take(16),
                    n.getString("title")+"\n"+n.getString("detail"))
            }
            for(f in factRows){
                evidence("旧外部卡片（未核实）",f.getString("source"),f.getString("title")+"\n"+f.getString("detail"),f.getString("source"))
                if(f.optString("extraSource").isNotBlank())evidence("卡片补充出处",f.getString("extraSource"),"",f.getString("extraSource"))
            }
            for(e in events){
                val reaction=runCatching{HorizonReaction.valueOf(e.getString("value")).label}.getOrDefault(e.optString("value"))
                evidence("本人旧标记","旧反应｜"+e.getString("id")+"｜"+CocoonIntake.digest(e.toString()).take(12),
                    reaction+" · "+e.getLong("time_ms"))
            }
            val key="horizon:"+id
            val matched=byId[key] ?: byId.values.firstOrNull { existing ->
                existing.optJSONArray("sources")?.let(::rows)?.any { ref -> ref.optString("locator")=="本机茧房 · "+id ||
                    ref.optString("locator")=="旧茧房｜"+id }==true
            }
            if(matched!=null){
                val existing=matched.optJSONArray("sources")?:JSONArray().also{matched.put("sources",it)}
                val included=rows(existing).mapTo(hashSetOf()){it.toString()}
                for(ref in rows(sources))if(included.add(ref.toString()))existing.put(ref)
                continue
            }
            val n=JSONObject().put("id",key).put("title",title)
                .put("kind",if(!acted)"RECORD" else "CLAIM")
                .put("status",if(!acted)"旧资料" else "待核实")
                .put("topic",factRows.firstOrNull()?.optString("topic")?.takeIf{it.isNotBlank()}?:"旧线索")
                .put("domains",JSONArray().put("旧线索"))
                .put("basis","从原始旧记录迁移；熟悉、同意、尝试或 AI 摘记不等于事实已证实。")
                .put("summary",variant?.optString("detail").orEmpty().ifBlank{"原卡片未载入，仅保留本人历史标记。"})
                .put("sources",sources)
            nodes.put(n);byId[key]=n
            val group="topic:cocoon-intake"
            if(group !in byId){
                val title=JSONObject().put("id",group).put("title","旧线索与证据").put("kind","TOPIC").put("topic","旧线索")
                    .put("summary","来自旧茧房的有出处原文、本人手记与真实标记；主题归类不代表因果。")
                    .put("domains",JSONArray().put("旧线索")).put("sources",JSONArray())
                nodes.put(title);byId[group]=title
            }
            graph.getJSONArray("edges").put(JSONObject().put("from",key).put("to",group).put("label","原资料归类"))
        }
        return graph
    }
}
