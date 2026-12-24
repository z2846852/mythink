package com.z2846852.mysoul

import org.json.JSONObject
import java.time.Instant

internal data class CorrectionMessage(
    val id:String,val source:String,val thread:String,val message:String,val at:Instant,
    val timeBasis:String,val role:String,val origin:String,val model:String?,val text:String,val selfQuotes:List<String>
) {
    fun link():String? {
        if(!UUID.matches(thread))return null
        return when(source){
            "chatgpt" -> "https://chatgpt.com/c/$thread"
            "codex" -> "codex://threads/$thread"
            else -> null
        }
    }
    private companion object {
        val UUID=Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    }
}

internal data class CorrectionEvent(
    val id:String,val at:Instant,val title:String,val kind:String,val scope:String,
    val interpretation:String,val quote:String,val before:String,val correction:String,
    val after:String?,val context:List<String>,val verification:String,val group:String,
    val supersedes:String?,val node:String?,val gap:String,val assessment:String?,val action:String?
)

/** 只接受完整追加的快照。修订另建事件，旧事件及引用的消息保持原样。 */
internal class AtlasCorrections private constructor(
    val messages:Map<String,CorrectionMessage>,val events:Map<String,CorrectionEvent>
){
    val newestFirst=events.values.sortedWith(compareByDescending<CorrectionEvent>{it.at}.thenBy{it.id})

    // Identity is the event ID, not its timestamp or the group that supplied the source.
    // parse verifies single successors, existing parents, and acyclic revision chains.
    private val successors=events.values.mapNotNull{e->e.supersedes?.let{it to e}}.toMap()
    val currentVersions=newestFirst.filter{it.id !in successors}
    val olderVersions=newestFirst.filter{it.id in successors}
    val sourceGroupCount=currentVersions.map{it.group}.distinct().size
    fun successor(id:String)=successors[id]
    fun currentVersion(id:String):CorrectionEvent{
        var e=events.getValue(id)
        while(true){ e=successor(e.id)?:return e }
    }

    fun requireExtensionOf(old:AtlasCorrections){
        require(old.messages.all{(id,m)->messages[id]==m} && old.events.all{(id,e)->events[id]==e})
    }

    companion object {
        const val PATH="corrections.json"
        const val MAX_BYTES=16_000_000
        private fun Any?.value():String=(this as? String)?.takeIf{it.isNotBlank()}?:error("缺少文本")
        private fun JSONObject.text(key:String)=get(key).value()
        private fun Any?.id()=value().also{require(it.length<=500&&it.none(Char::isISOControl))}
        private fun JSONObject.id(key:String)=get(key).id()
        private fun JSONObject.optionalId(key:String)=if(isNull(key))null else id(key)
        private fun JSONObject.optionalText(key:String)=if(isNull(key))null else text(key)
        private fun JSONObject.choice(key:String,vararg choices:String)=text(key).also{require(it in choices)}
        private fun JSONObject.at()=Instant.parse(text("at").also{require(it.endsWith("Z")||it.endsWith("+00:00"))})

        fun parse(raw:String):AtlasCorrections{
            require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES)
            val doc=JSONObject(raw)
            require(doc.get("schema_version")==1)
            val messages=mutableMapOf<String,CorrectionMessage>()
            val identities=mutableSetOf<Triple<String,String,String>>()
            for(m in doc.getJSONArray("messages").objects()){
                val role=m.choice("role","user","assistant")
                val origin=if(role=="assistant")m.choice("origin","ai_reply","ai_summary","unknown")
                    else m.choice("origin","self","mixed","quoted","unknown")
                val quotes=if(m.isNull("self_quotes"))emptyList() else m.getJSONArray("self_quotes").let{a->
                    List(a.length()){a.get(it).value()}
                }
                val row=CorrectionMessage(m.id("id"),m.choice("source","chatgpt","codex"),
                    m.id("thread_id"),m.id("message_id"),m.at(),m.choice("time_basis","turn_started","turn_completed","message"),
                    role,origin,m.optionalText("model"),m.text("text"),quotes)
                require(quotes.all{role=="user" && row.text.contains(it)})
                require(messages.put(row.id,row)==null)
                require(identities.add(Triple(row.source,row.thread,row.message)))
            }
            val events=mutableMapOf<String,CorrectionEvent>()
            val superseded=mutableSetOf<String>()
            for(e in doc.getJSONArray("events").objects()){
                val contexts=if(e.isNull("context_ids"))emptyList() else e.getJSONArray("context_ids").let{a->
                    List(a.length()){a.get(it).id()}
                }
                val row=CorrectionEvent(e.id("id"),e.at(),e.text("title"),
                    e.choice("kind","fact","preference","requirement","judgment"),e.text("scope"),
                    e.text("interpretation"),e.text("quote"),e.id("before_id"),e.id("correction_id"),
                    e.optionalId("after_id"),contexts,e.text("verification"),e.text("source_group"),
                    e.optionalId("supersedes"),e.optionalId("node_id"),e.choice("gap","A","B","C","D","unknown"),
                    e.optionalId("assessment_id"),e.optionalText("action"))
                require(events.put(row.id,row)==null)
                val user=messages.getValue(row.correction)
                require(user.role=="user" && user.origin in setOf("self","mixed") && user.text.contains(row.quote))
                require(user.origin!="mixed" || row.quote in user.selfQuotes)
                row.supersedes?.let{require(superseded.add(it))}
                val before=messages.getValue(row.before)
                require(before.role=="assistant" && before.thread==user.thread && before.source==user.source)
                row.after?.let{
                    val after=messages.getValue(it)
                    require(it!=row.before && after.role=="assistant" && after.thread==user.thread && after.source==user.source)
                }
                require(contexts.all{it in messages})
                row.assessment?.let{id->
                    val assessment=messages.getValue(id)
                    require(id==row.before || id==row.after || id in contexts)
                    require(assessment.source==user.source && assessment.thread==user.thread)
                    require(assessment.role=="assistant" && assessment.origin=="ai_reply")
                }
                if(row.gap!="unknown"){
                    require(before.origin=="ai_reply" && row.after?.let{messages.getValue(it).origin=="ai_reply"}!=false)
                    require(messages.getValue(requireNotNull(row.assessment)).model!=null)
                }
            }
            val checked=mutableSetOf<String>()
            for(event in events.values){
                val path=mutableSetOf<String>()
                var cursor:CorrectionEvent?=event
                while(cursor!=null&&cursor.id !in checked){
                    require(path.add(cursor.id))
                    cursor=cursor.supersedes?.let{events.getValue(it)}
                }
                checked.addAll(path)
            }
            return AtlasCorrections(messages,events)
        }
    }
}
