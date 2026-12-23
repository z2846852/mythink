package com.z2846852.mysoul

/** Search and the list remain complete. Only the small-screen canvas is sampled.
 * It never adds an edge; neighbors are attached to real input relationships. */
internal object LifeAtlasProjection {
    fun date(n:LifeKnowledgeNode):java.time.LocalDate?=n.sources.mapNotNull { s ->
        s.date?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    }.maxOrNull()

    fun localPassage(raw:String,book:String,line:Int,locator:String,quote:String):Pair<String,String>?{
        if(line<=0||book.removeSuffix(".txt") !in DiaryFormat.books)return null
        var pos=0
        repeat(line-1){
            val nl=raw.indexOf('\n',pos);if(nl<0)return null;pos=nl+1
        }
        val s=DiaryFormat.parse(raw).sections.singleOrNull{it.start==pos}?:return null
        val title=s.title.ifBlank{"无标题章节"}
        if(locator!="$book · $title · 第${line}行")return null
        val body=if(DiaryFormat.isStructured(raw))DiaryFormat.displayBody(raw,s) else raw.substring(s.bodyStart,s.end)
        val sample=quote.trim().removeSuffix("…")
        if(sample.isNotBlank()&&!body.replace(Regex("\\s+")," ").contains(sample))return null
        return title to body
    }

    fun topicRows(graph:LifeKnowledgeGraph, topic:String?):Set<String>?{
        if(topic==null)return null
        val result=graph.nodes.filter{it.topic==topic}.mapTo(linkedSetOf()){it.id}
        graph.nodes.filter{it.kind==LifeKnowledgeKind.TOPIC && it.title==topic}.forEach{n->
            result.add(n.id);graph.neighbors(n.id).forEach{result.add(it.id)}
        }
        return result
    }

    fun select(graph:LifeKnowledgeGraph, rows:List<LifeKnowledgeNode>, focus:LifeKnowledgeNode?, limit:Int=26):List<LifeKnowledgeNode>{
        if(limit<=0||rows.isEmpty())return emptyList()
        val kept=linkedMapOf<String,LifeKnowledgeNode>()
        fun take(node:LifeKnowledgeNode){if(kept.size<limit)kept[node.id]=node}
        val visible=rows.mapTo(hashSetOf()){it.id}
        val neighborCache=mutableMapOf<String,List<LifeKnowledgeNode>>()
        fun linked(n:LifeKnowledgeNode)=neighborCache.getOrPut(n.id){graph.neighbors(n.id).sortedWith(
            compareBy<LifeKnowledgeNode> { if(it.kind.isRed)0 else if(it.kind==LifeKnowledgeKind.TOPIC)2 else 1 }
                .thenBy{it.title}.thenBy{it.id})}
        if(focus!=null){
            take(focus);linked(focus).forEach(::take)
            // A selected node with no edges must honestly stay solitary.
            return kept.values.toList()
        }
        val topics=rows.filter{it.kind==LifeKnowledgeKind.TOPIC}.sortedWith(
            compareByDescending<LifeKnowledgeNode>{linked(it).count{n->n.id in visible}.coerceAtMost(18)}.thenBy{it.title}).take(7)
        topics.forEach(::take)
        // Make a red signal and the reason it is red visible together.
        for(n in rows.asSequence().filter{it.kind.isRed}.take(4)){
            take(n);linked(n).firstOrNull{it.kind!=LifeKnowledgeKind.TOPIC}?.let(::take)
        }
        repeat(2){i->for(t in topics){
            linked(t).filter{it.id in visible && it.kind!=LifeKnowledgeKind.TOPIC}.getOrNull(i)?.let(::take)
        }}
        rows.forEach(::take)
        return kept.values.toList()
    }
}
