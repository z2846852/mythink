package com.z2846852.mysoul

import java.net.URI
import java.security.MessageDigest
import org.json.JSONObject

/** A local reading projection. RECORD means the record exists, not that its author's causal
 * explanation is true. Red nodes represent a named open question or a measured source pattern. */
internal enum class LifeKnowledgeKind(val label:String, val isRed:Boolean=false) {
    TOPIC("专题"), RECORD("记录与证据"), CLAIM("观点与线索"), BLIND_SPOT("待补证",true), COCOON("来源集中",true)
}
internal data class LifeKnowledgeSource(
    val label:String, val locator:String, val quote:String="",
    val book:String?=null, val line:Int?=null, val revision:String?=null,
    val date:String?=null, val url:String?=null, val lineEnd:Int?=null
)
internal data class LifeKnowledgeNode(val id:String,val kind:LifeKnowledgeKind,val title:String,
    val summary:String,val topic:String,val sources:List<LifeKnowledgeSource> = emptyList(),val nextStep:String="")
internal data class LifeKnowledgeEdge(val from:String,val to:String,val label:String)
internal data class LifeKnowledgeGraph(val nodes:List<LifeKnowledgeNode>,val edges:List<LifeKnowledgeEdge>,
    val warnings:List<String> = emptyList()) {
    private val byId by lazy { nodes.associateBy { it.id } }
    private val nearby by lazy {
        val g=mutableMapOf<String,MutableSet<String>>()
        for(e in edges){g.getOrPut(e.from){linkedSetOf()}.add(e.to);g.getOrPut(e.to){linkedSetOf()}.add(e.from)};g
    }
    fun neighbors(id:String):List<LifeKnowledgeNode> = nearby[id].orEmpty().mapNotNull { byId[it] }
    fun search(query:String,kind:LifeKnowledgeKind?=null):List<LifeKnowledgeNode> {
        val q=query.trim()
        return nodes.filter { (kind==null || it.kind==kind) && (q.isEmpty() || it.title.contains(q,true)
            || it.summary.contains(q,true) || it.topic.contains(q,true) || it.nextStep.contains(q,true)
            || it.sources.any { s-> s.label.contains(q,true)||s.locator.contains(q,true)||s.quote.contains(q,true) }) }
    }
}

internal object LifeKnowledgeEngine {
    private val spaces=Regex("\\s+")
    private val hashtag=Regex("(?:^|[\\s，。；、])#([\\p{L}\\p{N}_-]{1,20})(?=$|[\\s，。；、！？])")
    private val domains=linkedMapOf(
        "饮食与烹饪" to listOf("烹饪","食材","食谱","食堂","食物","蛋白质","做饭","早餐","午餐","晚餐"),
        "运动与恢复" to listOf("训练","健身","运动","睡眠","入睡","恢复训练","骑行","步行"),
        "个人财务" to listOf("账单","开支","记账","预算","存款","利率","账本"),
        "旅行与出行" to listOf("行程","旅行","机票","住宿","出行","过关","地铁"),
        "语言与学习" to listOf("发音","音标","听力","复习","词汇","课程","阅读笔记"),
        "人与关系" to listOf("亲友","家人","朋友","家庭聚会","人际","沟通"),
        "日常与居住" to listOf("房租","房间","搬家","家务","家电","清洁","收纳")
    )
    private fun short(s:String,n:Int=260)=s.replace(spaces," ").trim().let { if(it.length<=n) it else it.take(n-1)+"…" }
    private fun key(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).take(12)
        .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
    private fun https(s:String?)=s?.let { runCatching{URI(it).takeIf { u-> u.scheme.equals("https",true)&&!u.host.isNullOrBlank()&&u.userInfo==null } }.getOrNull() }
    private fun strings(a:org.json.JSONArray?):List<String> = if(a==null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).trim().takeIf(String::isNotEmpty) }
    fun build(books:List<DiaryStore.Book> = emptyList(), jots:List<DiaryJot> = emptyList(),
        cognition:CognitionEvidenceDocument?=null, reviews:List<JSONObject> = emptyList(),
        horizonCatalog:List<HorizonFacts.Entry> = emptyList(),horizonEvents:List<HorizonEvent> = emptyList(),
        horizonNotes:List<HorizonNote> = emptyList(), legacy:CognitionGraphDocument?=null):LifeKnowledgeGraph {
        val ns=linkedMapOf<String,LifeKnowledgeNode>(); val es=linkedSetOf<LifeKnowledgeEdge>()
        val warn=linkedSetOf<String>()
        fun link(a:String,b:String,l:String){if(a!=b) es.add(LifeKnowledgeEdge(a,b,l))}
        fun topic(t:String):String {
            val id="topic:"+key(t)
            ns.putIfAbsent(id,LifeKnowledgeNode(id,LifeKnowledgeKind.TOPIC,t,"从这里查看关联的原始记录、不同观点和待补证的问题。",t))
            return id
        }
        fun add(n:LifeKnowledgeNode):String {
            ns[n.id]=n
            if(n.topic.isNotBlank())link(n.id,topic(n.topic),"归入专题")
            return n.id
        }
        fun topical(id:String,text:String) {
            val t=text.take(32000)
            for((name,words) in domains)if(words.any{t.contains(it)}) link(id,topic(name),"原文提及")
            for(s in hashtag.findAll(t).map{it.groupValues[1]}.distinct().take(8))link(id,topic("#"+s),"原文标签")
        }
        // A question typed by the person, not an inference from the absence of other records.
        // Only explicit line-leading annotations; no mining casual questions or dream content.
        fun explicitGaps(record:String,text:String,src:LifeKnowledgeSource,dom:String) {
            val marked=Regex("(?m)^[\\t \\u3000]*(?:待核实|待求证|待查证|我的疑问|知识盲区)[：:][\\t \\u3000]*([^\\r\\n]{2,180})$")
            marked.findAll(text).map { it.groupValues[1].trim() }.filter{it.isNotBlank()}.distinct().forEach { q->
                val gap=add(LifeKnowledgeNode("gap:explicit:"+key(record+"|"+q),LifeKnowledgeKind.BLIND_SPOT,short(q,70),
                    "原文由本人明确列为待核实的问题："+short(q),dom,listOf(src.copy(quote=q)),
                    "查看原始问题；核实后在原记录更新或移除待核实标记。"))
                link(gap,record,"本人原文标记")
            }
        }
        // Stable chapter identity is independent of body edits and unrelated insertions.
        for(book in books.filter{it.name in DiaryFormat.books}.distinctBy{it.name}.sortedBy{it.name}) {
            val duplicate=mutableMapOf<String,Int>();val text=book.draft
            val parsed=DiaryFormat.parse(text);val structured=DiaryFormat.isStructured(text);var lastOffset=0;var line=1
            val vols=parsed.volumes.associate{it.id to it.title}
            for(s in parsed.sections) {
                for(i in lastOffset until s.start) if(text[i]=='\n')line++
                lastOffset=s.start
                if(!s.chapter && s.kind!="序" && s.title!="卷前内容")continue
                val body=if(structured)DiaryFormat.displayBody(text,s) else text.substring(s.bodyStart,s.end)
                if(body.isBlank())continue
                if(s.chapter && s.title==FinanceLedger.TITLE)continue // Do not surface raw encoded account rows.
                val date=DiaryFormat.dateOf(s.date)?.toString()
                val title=s.title.ifBlank{"无标题章节"}; val volume=vols[s.volume].orEmpty()
                val k=listOf(book.name,volume,s.kind,s.date,title).joinToString("\u001f")
                val ordinal=duplicate.getOrDefault(k,0); duplicate[k]=ordinal+1
                val topicName=if(book.name=="梦") "梦境记录" else "日记与回忆"
                val src=LifeKnowledgeSource("本机日记",""+book.name+".txt · "+title+" · 第"+line+"行",short(body),book.name+".txt",line,date=date)
                val summary=(if(book.name=="梦")"梦中所见，不作为现实事件证据。" else "日记原文自述。")+" "+short(body)
                val id=add(LifeKnowledgeNode("chapter:"+key(k+":"+ordinal),LifeKnowledgeKind.RECORD,title,summary,topicName,listOf(src)))
                topical(id,title+" "+body.take(32000))
                if(book.name!="梦")explicitGaps(id,body,src,topicName)
            }
            if(book.name=="杂记")runCatching {
                FinanceLedger.read(text).forEach { e->
                    val src=LifeKnowledgeSource("本机财务流水","杂记.txt · 财务流水 · "+e.date+" · "+e.id,short(e.note),book="杂记.txt",date=e.date.toString())
                    val title=e.date.toString()+" · "+e.kind.label
                    add(LifeKnowledgeNode("ledger:"+e.id,LifeKnowledgeKind.RECORD,title,
                        "账本记载："+FinanceLedger.money(e.fen)+"；账户："+e.account+(if(e.to.isBlank())"" else " → "+e.to)+
                        (if(e.note.isBlank())"" else "。"+short(e.note)),"个人财务",listOf(src)))
                }
            }.onFailure { warn.add("本机财务流水格式异常，未纳入本次图谱。") }
        }
        for(j in jots.distinctBy{it.id}.sortedBy{it.id}) {
            val src=LifeKnowledgeSource("本机碎碎念","碎碎念 · "+j.date+" · "+j.id,short(j.text),date=j.date.toString())
            val id=add(LifeKnowledgeNode("jot:"+j.id,LifeKnowledgeKind.RECORD,short(j.text,36).ifBlank{"碎碎念"},
                "本人在 "+j.date+" 记下："+short(j.text),"日记与回忆",listOf(src)))
            topical(id,j.text)
            explicitGaps(id,j.text,src,"日记与回忆")
        }
        cognition?.let { d->
            fun ref(e:CognitionEvidence)=LifeKnowledgeSource("认知材料所引记录",e.book+" · 第"+e.lineStart+"–"+e.lineEnd+"行",
                e.observation.let { short(it) },e.book,e.lineStart,e.revision,e.recorded,lineEnd=e.lineEnd)
            for(e in d.evidence.values.sortedBy{it.id}) {
                val what=when {e.book=="梦.txt" || e.kind=="dream_content" ->"梦境描述，不代表现实发生"
                    e.kind=="intention"->"计划或愿望，不代表已做"; e.kind=="retrospective"->"回忆性自述"
                    else->"认知资料对来源的摘记，需对照原文"}
                val id=add(LifeKnowledgeNode("evidence:"+e.id,LifeKnowledgeKind.RECORD,short(e.observation,45),
                    what+"。"+short(e.observation),if(e.book=="梦.txt")"梦境记录" else "原始证据",listOf(ref(e))))
                topical(id,e.observation)
            }
            for(m in d.models.sortedBy{it.id}) {
                val name=m.theme.ifBlank{"认知与判断"}; val mId="model:"+m.id
                val ms=(m.support+m.counterevidence).distinct().mapNotNull{d.evidence[it]?.let(::ref)}
                val msrc=LifeKnowledgeSource("本机认知模型",CognitionEvidenceDocument.PATH+" · "+m.id)
                add(LifeKnowledgeNode(mId,LifeKnowledgeKind.CLAIM,m.title,
                    "模型归纳，不等同于事实。"+m.observations.take(3).joinToString("；"){short(it,150)},name,listOf(msrc)+ms.take(8)))
                for(i in m.support)if(i in d.evidence)link(mId,"evidence:"+i,"原模型列为支持材料")
                for(i in m.counterevidence)if(i in d.evidence)link(mId,"evidence:"+i,"原模型列为反例")
                for(h in m.hypotheses.distinctBy{it.claim}) {
                    val stillOpen=h.status.trim().lowercase() in setOf("hypothesis","open","tentative","unverified","unknown","pending","untested","待验证","待确认")
                    val id=add(LifeKnowledgeNode("hyp:"+key(m.id+"\u001f"+h.claim),if(stillOpen) LifeKnowledgeKind.BLIND_SPOT else LifeKnowledgeKind.CLAIM,
                        short(h.claim,70),"原模型中的假设（"+h.status+"），不作为已证实结论。",name,listOf(msrc),
                        if(stillOpen) h.test.ifBlank{"对照支持与反例，补充一次可以区分两种解释的观察。"} else ""))
                    link(id,mId,if(stillOpen)"待检验假设" else "模型的判断")
                }
            }
            for(r in d.relations)link("model:"+r.from,"model:"+r.to,"原模型关系："+short(r.kind,35))
        }
        // The legacy file is a fallback, not a second collection to double-count after migration.
        if(cognition==null&&legacy!=null) {
            for(n in legacy.nodes){
                val isHyp=n.status=="HYP"
                val refs=n.evidence.map{e->LifeKnowledgeSource("旧版认知线索",e.book+(e.line?.let{" · 第"+it+"行"}?:""),short(e.event),e.book,e.line,e.revision,e.date)}
                add(LifeKnowledgeNode("legacy:"+n.id,if(isHyp)LifeKnowledgeKind.BLIND_SPOT else LifeKnowledgeKind.CLAIM,
                    n.label,(if(n.status=="DREAM")"旧版梦境描述，非现实证据。" else if(isHyp)"旧版材料明确标记为假设。" else "本人自述，非独立验证。")+short(n.summary),n.theme,refs,
                    if(isHyp)"回到所引记录，检查是否有支持或反例。" else ""))
            }
            for(e in legacy.edges)link("legacy:"+e.from,"legacy:"+e.to,"旧版关系："+short(e.kind,35))
        }
        for(state in reviews) {
            val req=state.optJSONObject("request")?:continue; val month=req.optString("month")
            if(!Regex("[0-9]{4}-(0[1-9]|1[0-2])").matches(month))continue
            val questions=req.optJSONArray("questions")?:continue
            val ind=state.optJSONObject("independent")
            val verifiedInd=ind?.takeIf{runCatching{MonthlyReview.validateIndependent(req,it)}.isSuccess}
            if(ind!=null&&verifiedInd==null)warn.add("有月份的 AI 复盘格式无效，未据此产生结论。")
            val answers=state.optJSONObject("answers"); val resp=verifiedInd?.optJSONObject("answers")
            val comparison=state.optJSONObject("comparison")?.takeIf { runCatching{MonthlyReview.validateComparison(req,it)}.isSuccess }
            for(k in 0 until questions.length()) {
                val q=questions.optJSONObject(k)?:continue;val code=q.optString("id"); val label=q.optString("question"); if(code.isBlank()||label.isBlank())continue
                val prefix="review:"+month+":"+code
                fun source(file:String,quote:String)=LifeKnowledgeSource("月度认知复盘",MonthlyReview.ROOT+"/"+month+"/"+file+" · "+code,short(quote))
                val self=answers?.optString(code).orEmpty(); val ai=resp?.optJSONObject(code)
                if(self.isNotBlank())add(LifeKnowledgeNode(prefix+":self",LifeKnowledgeKind.CLAIM,short(label,60),
                    "本人回答："+short(self),month+" 复盘",listOf(source(if(state.optBoolean("submitted"))"self.json" else "本机草稿",self))))
                if(ai!=null) {
                    val a=ai.optString("answer");val certainty=ai.optString("certainty"); val unknown=certainty=="UNKNOWN"
                    val sources=listOf(source("independent.json",a))+strings(ai.optJSONArray("evidence")).map{LifeKnowledgeSource("AI 给出的证据线索",short(it,240))}
                    add(LifeKnowledgeNode(prefix+":ai",if(unknown)LifeKnowledgeKind.BLIND_SPOT else LifeKnowledgeKind.CLAIM,short(label,60),
                        (if(unknown)"这次复盘明确标记证据不足：" else if(certainty=="FACT")"AI 标记为事实，尚未独立核对：" else "AI 推断：")+short(a),
                        month+" 复盘",sources,if(unknown)"按问题找到一个可核实的记录，下一次复盘时回填结果。" else ""))
                    if(self.isNotBlank())link(prefix+":ai",prefix+":self","同一问题的独立回答")
                }
                val diff=comparison?.optJSONObject("differences")?.optString(code).orEmpty()
                if(diff.isNotBlank()) {
                    val id=add(LifeKnowledgeNode(prefix+":compare",LifeKnowledgeKind.CLAIM,"对照："+short(label,50),short(diff),
                        month+" 复盘",listOf(source("comparison.json",diff))))
                    if(ai!=null)link(id,prefix+":ai","对照 AI 回答")
                    if(self.isNotBlank())link(id,prefix+":self","对照本人回答")
                }
            }
        }
        val notes=horizonNotes.associateBy{it.id};val catalog=horizonCatalog.associateBy{it.id}
        val latest=HorizonHistory.latest(horizonEvents)
        // Catalog entries alone (including shipped examples) are never personal history.
        val groups=mutableMapOf<String,MutableList<Pair<String,Set<String>>>>()
        for(id in (notes.keys+latest.keys).sorted()) {
            val n=notes[id];val card=catalog[id];val marks=latest[id].orEmpty().values.filter{it.value.visible()}.sortedBy{it.value.axis.ordinal}
            if(n==null&&marks.isEmpty())continue
            val title=n?.title?:card?.title?:"卡片 "+short(id,48)
            val dom=card?.topic?.takeIf{it.isNotBlank()}?:"茧房记录"
            val refs=mutableListOf<LifeKnowledgeSource>()
            if(n!=null)refs.add(LifeKnowledgeSource("本人茧房笔记","本机茧房 · "+id,short(n.detail)))
            for(e in marks) refs.add(LifeKnowledgeSource("本人标记","茧房历史 · "+e.id,e.value.label))
            val urls=if(card==null)emptyList() else listOfNotNull(https(card.source),https(card.extraSource)).distinct()
            urls.forEach{refs.add(LifeKnowledgeSource("卡片所列外部来源",it.host,url=it.toString()))}
            val node="horizon:"+id
            add(LifeKnowledgeNode(node,LifeKnowledgeKind.CLAIM,title,
                listOfNotNull((n?.detail?:card?.detail)?.let{short(it)},marks.takeIf{it.isNotEmpty()}?.joinToString("、"){it.value.label},
                    "卡片陈述与个人反应分开，不以认同、否定或熟悉度判定真伪。").joinToString("。"),dom,refs))
            if(marks.any{it.value==HorizonReaction.UNSURE}) {
                val gid=add(LifeKnowledgeNode("gap:horizon:"+id,LifeKnowledgeKind.BLIND_SPOT,"想核实："+short(title,48),
                    "你在这张卡上明确标记了「想核实」，这不是对你知识水平的判断。",dom,refs,"核对卡片证据；找到独立来源后更新自己的判断。"))
                link(gid,node,"本人标记待核实")
            }
            if(card!=null&&marks.isNotEmpty())groups.getOrPut(dom){mutableListOf()}.add(node to urls.map{it.host.lowercase()}.toSet())
        }
        for((dom,items) in groups) {
            val hosts=items.flatMap{it.second}.distinct()
            if(items.size<3||hosts.size!=1||items.any{it.second.isEmpty()})continue
            val id=add(LifeKnowledgeNode("cocoon:"+key(dom),LifeKnowledgeKind.COCOON,dom+"：来源集中",
                "本机这个专题有 "+items.size+" 张已标记且有来源的卡；列出的链接全部指向 "+hosts.single()+"。只描述这批卡，不代表你的全部信息来源。",dom,
                listOf(LifeKnowledgeSource("本机已标记卡片","按专题对比来源链接的主机名",hosts.single())),
                "打开关联卡，找一个独立出处作对照；新增另一来源后，此提示会在重建时重新计算。"))
            items.forEach{link(id,it.first,"本次来源统计样本")}
        }
        return LifeKnowledgeGraph(ns.values.sortedBy{it.id},es.filter{it.from in ns&&it.to in ns}.sortedWith(
            compareBy<LifeKnowledgeEdge>{it.from}.thenBy{it.to}.thenBy{it.label}),warn.toList())
    }
}
