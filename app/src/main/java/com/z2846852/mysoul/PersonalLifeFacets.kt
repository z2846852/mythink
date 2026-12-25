package com.z2846852.mysoul

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A read-only on-device view. Never write the projected payload to AtlasJournal, My Diary or LAN. */
internal object PersonalLifeFacets {
    const val PREFIX = "local-life:v1:"
    private const val MONEY = "财务"
    private const val WELFARE = "福利"
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        .take(16).joinToString("") { "%02x".format(it) }
    data class Item(val key: String,val facet: String,val phase: String,val title: String,val summary: String,
                    val refs: List<Ref>,val date: String="",val canonicalId:String?=null)
    data class Ref(val label:String,val locator:String,val quote:String,val date:String="")
    data class Snapshot(val rows:List<Item>,val warnings:List<String> = emptyList())
    private fun phase(day:LocalDate?,today:LocalDate)=when {
        day==null -> "时间未注明"
        day<today -> "过去"
        day==today -> "现在"
        else -> "将来"
    }
    fun finance(ledger:List<FinanceLedger.Entry>,evidence:List<FinanceDiary.Evidence>,today:LocalDate):List<Item> = buildList {
        ledger.distinctBy { it.id }.forEach { e ->
            val quote=listOf(e.date.toString(),e.kind.label,FinanceLedger.money(e.fen),e.account,
                e.to.takeIf{it.isNotBlank()}?.let{"→ "+it},e.note.takeIf{it.isNotBlank()}).filterNotNull().joinToString(" · ")
            add(Item("ledger:"+e.id,MONEY,phase(e.date,today),e.kind.label+" · "+e.account,
                if(e.date>today)"账本日期在将来，不能视为已经发生。" else "账本里的原始记录，不据此推算当前总资产。",
                listOf(Ref("本机账本","杂记.txt · 财务流水 · "+e.id,quote,e.date.toString())),e.date.toString(),"ledger:"+e.id))
        }
        FinanceDiary.merge(evidence,emptyList()).forEach { e ->
            val d=e.date?.toString().orEmpty()
            val basis=if(e.planned)"原文列为计划或预测，实际结果未确认。" else "这里只引用原文；不是新增的一笔收入或支出。"
            add(Item("passage:"+hash(listOf(e.section,d,e.planned.toString(),e.text).joinToString("\u001f")),MONEY,
                if(e.planned && (e.date==null || e.date>today))"将来" else phase(e.date,today),
                (if(e.planned)"计划 · " else "")+e.text.take(55),basis,
                listOf(Ref(if(e.planned)"日记中的计划" else "财务原文","杂记.txt · "+e.section+" · "+e.source,e.text,d)),d))
        }
    }
    /** IDs survive note changes. A renamed/replaced catalog slot is a different subject. A
     * pristine sample deck does not count; a light means the entry was chosen, not redeemed. */
    fun welfare(history:List<WelfareHistory.Snapshot>,current:WelfareHistory.Snapshot,zone:ZoneId):List<Item> {
        data class State(val lit:Boolean,val note:String)
        data class Track(val id:Int,val title:String,val historic:MutableList<Ref> = mutableListOf(),
                         var active:State?=null,var live:Boolean=false,var lastDay:String="")
        val tracks=linkedMapOf<String,Track>()
        fun visit(s:WelfareHistory.Snapshot,now:Boolean) {
            val day=if(!now && s.time>0) Instant.ofEpochMilli(s.time).atZone(zone).toLocalDate().toString() else ""
            val options=s.catalog.associateBy{it.id}
            val present=mutableSetOf<String>()
            for(id in (s.lit + s.notes.filterValues { it.isNotBlank() }.keys).sorted()) {
                val o=options[id]
                val title=o?.title?:"原福利项目 #"+id
                val key="benefit:"+id+":"+hash((o?.category?:"")+"\u001f"+title)
                present.add(key)
                val t=tracks.getOrPut(key){Track(id,title)}
                val st=State(id in s.lit,s.notes[id].orEmpty())
                if(!now && st!=t.active){
                    t.historic+=Ref("福利清单历史","福利项目 #"+id+" · 快照 "+s.time,
                        listOf(if(st.lit)"已点亮" else "未点亮",st.note).filter{it.isNotBlank()}.joinToString(" · "),day)
                    t.lastDay=day
                }
                t.active=st;t.live=now
            }
            for((k,t) in tracks) if(k !in present && t.active!=null){
                if(!now){t.historic+=Ref("福利清单历史","福利项目 #"+t.id+" · 快照 "+s.time,
                    "此快照已无点亮或备注；不代表曾经领取或已经作废。",day);t.lastDay=day}
                t.active=null;t.live=false
            }
        }
        history.sortedBy{it.time}.forEach{visit(it,false)}
        visit(current,true)
        return tracks.map { (key,t) ->
            val st=t.active
            val refs=buildList {
                if(st!=null && t.live)add(Ref("当前清单","本机福利清单 · #"+t.id,
                    listOf(if(st.lit)"已点亮" else "未点亮",st.note).filter{it.isNotBlank()}.joinToString(" · ")))
                addAll(t.historic.asReversed())
            }
            Item(key,WELFARE,if(t.live)"现在" else "过去",t.title,
                if(t.live)"当前清单有点亮或备注，不等于已领取、已购买或承诺完成。" else "历史清单留有记录，当前未点亮且无备注。",refs,t.lastDay)
        }
    }
    fun read(context:Context):Snapshot {
        val warnings=mutableListOf<String>();val rows=mutableListOf<Item>()
        val store=DiaryStore(context)
        runCatching { store.read("杂记") }.onFailure{warnings+="财务本机原文暂不可读"}.getOrNull()?.let{b->
            val ledger=runCatching{FinanceLedger.read(b.draft)}.onFailure{warnings+="财务流水格式待核对，原文没有改动"}.getOrDefault(emptyList())
            val targets=runCatching{DiaryJotInbox.financeTargets(store.jots())}.getOrDefault(emptyList())
            val lines=runCatching{FinanceDiary.extract(b.draft,if(b.pending)"本机草稿" else "本机版本 "+b.sha.take(8),targets)}
                .onFailure{warnings+="财务旧章节暂不可读"}.getOrDefault(emptyList())
            rows+=finance(ledger,lines,LocalDate.now())
        }
        runCatching {
            val p=context.getSharedPreferences("soul",Context.MODE_PRIVATE)
            val hist=runCatching{WelfareHistory.read(p)}.onFailure{warnings+="福利历史暂不可读，原文件保留"}.getOrDefault(emptyList())
            val current=WelfareHistory.Snapshot(0,WelfareHistory.catalog(context,p),WelfareSyncJobs.selected(p),WelfareSyncJobs.notes(p))
            rows+=welfare(hist,current,ZoneId.systemDefault())
        }.onFailure{warnings+="福利本机记录暂不可读"}
        return Snapshot(rows,warnings)
    }
    fun stripFromShared(g:JSONObject) {
        val ns=g.getJSONArray("nodes").objects()
        val hidden=ns.filter{it.getString("id").startsWith(PREFIX)}.mapTo(hashSetOf()){it.getString("id")}
        val safe=ns.filterNot{it.getString("id") in hidden}.onEach{n->
            listOf("lifeHub","lifeFacet","lifePhase","lifeDate","lifeLedger").forEach(n::remove)
        }
        g.put("nodes",JSONArray(safe));g.remove("lifeWarnings")
        val edges=g.getJSONArray("edges");val kept=JSONArray()
        for(i in 0 until edges.length()){
            val a=edges.optJSONArray(i);val from=a?.getString(0)?:edges.getJSONObject(i).getString("from")
            val to=a?.getString(1)?:edges.getJSONObject(i).getString("to")
            if(from !in hidden && to !in hidden)kept.put(edges.get(i))
        }
        g.put("edges",kept)
    }
    /** Only two lightweight facets can enter the knowledge view. All individual entries
     * remain RECORDs, revealed via the facet or an explicit full-atlas/search selection. */
    fun overlay(base:String?,snapshot:Snapshot):String {
        val g=if(base==null)CocoonGraphIntake.bare() else JSONObject(base)
        val nodes=g.getJSONArray("nodes");val edges=g.getJSONArray("edges")
        val index=nodes.objects().associateBy { it.getString("id") }.toMutableMap()
        val warn=JSONArray().also{g.put("lifeWarnings",it)}
        snapshot.warnings.forEach{warn.put(it)}
        for((facet,rows) in snapshot.rows.distinctBy { it.key }.groupBy { it.facet }){
            val hub=PREFIX+"facet:"+hash(facet)
            if(hub in index)continue
            // Renderer capacity is part of its contract: never remove approved upstream nodes.
            if(nodes.length()+1>=100000){warn.put("图谱已满，"+facet+"仍保留在原始记录中");continue}
            val local=rows.take(100000-nodes.length()-1)
            if(local.size<rows.size)warn.put(facet+"有 "+(rows.size-local.size)+" 条未在本次图中展开，原文仍保留")
            val topic=JSONObject().put("id",hub).put("title",facet).put("topic",facet).put("kind","TOPIC")
                .put("lifeHub",facet).put("summary","本机有 "+local.size+" 项来源记录。点「按时间查看」读原文；这里不改变记录。")
            val originalTopic=index.values.firstOrNull{n->n.optString("kind")=="TOPIC" && n.optString("title") in
                (if(facet==MONEY)setOf("财务","个人财务") else setOf("福利","福利清单"))}
            nodes.put(topic);index[hub]=topic
            // Exact subject headings only. This link says "same subject", never corroboration.
            if(originalTopic!=null)edges.put(JSONArray().put(hub).put(originalTopic.getString("id")).put("同主题入口"))
            for(row in local){
                val src=row.refs.map{r->JSONObject().put("label",r.label).put("locator",r.locator).put("quote",r.quote).put("date",r.date)}
                // Same official ledger id and source: keep its cloud model fields unmodified except
                // display-only facet metadata; local/remote source text stay attributable.
                val existing=row.canonicalId?.let(index::get)?.takeIf{it.optString("kind")=="RECORD" &&
                    it.optJSONArray("sources")?.objects()?.any{ref->ref.optString("locator").endsWith(row.key.removePrefix("ledger:"))&&ref.optString("locator").contains("财务流水")}==true}
                val id=existing?.getString("id")?:PREFIX+row.key
                if(existing==null && id in index)continue
                val node=existing?:JSONObject().put("id",id).put("kind","RECORD").put("topic",facet)
                    .put("title",row.title).put("summary",row.summary).put("sources",JSONArray(src)).also{nodes.put(it);index[id]=it}
                // A restored graph can predate a locally corrected ledger. Bind the same UUID
                // only once, and carry both versions. Never replace the imported sources.
                if(existing!=null)node.put("lifeLedger",JSONObject().put("title",row.title)
                    .put("summary",row.summary).put("sources",JSONArray(src)))
                node.put("lifeFacet",facet).put("lifePhase",row.phase).put("lifeDate",row.date)
                edges.put(JSONArray().put(id).put(hub).put("本机来源归类"))
            }
        }
        return g.toString()
    }
}
