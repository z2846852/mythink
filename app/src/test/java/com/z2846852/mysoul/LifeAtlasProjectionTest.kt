package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test

class LifeAtlasProjectionTest {
    private fun n(id:String,k:LifeKnowledgeKind,topic:String=id)=LifeKnowledgeNode(id,k,id,"合成条目",topic)
    @Test fun crossTopicIsDiscoverableWhenItIsNotTheFileFolder(){
        val t=n("饮食",LifeKnowledgeKind.TOPIC)
        val r=n("菜谱测试",LifeKnowledgeKind.RECORD,"日记")
        val g=LifeKnowledgeGraph(listOf(t,r),listOf(LifeKnowledgeEdge(r.id,t.id,"原文提及")))
        assertEquals(setOf(t.id,r.id),LifeAtlasProjection.topicRows(g,t.title))
        assertEquals(listOf(t,r),LifeAtlasProjection.select(g,g.nodes,t))
    }
    @Test fun drawingIsBoundedButRedNodesKeepTheirEvidenceAndTheListIsIntact(){
        val records=(1..180).map{n("r"+it,LifeKnowledgeKind.RECORD,"A")}
        val risk=n("Q",LifeKnowledgeKind.BLIND_SPOT,"A")
        val g=LifeKnowledgeGraph(records+risk,listOf(LifeKnowledgeEdge(risk.id,records.last().id,"出处")))
        val sample=LifeAtlasProjection.select(g,g.nodes,null)
        assertEquals(26,sample.size);assertTrue(sample.containsAll(listOf(risk,records.last())))
        assertEquals(181,g.search("").size)
        assertEquals(listOf(risk,records.last()),LifeAtlasProjection.select(g,listOf(risk),null))
        assertEquals(listOf(records.first()),LifeAtlasProjection.select(g,g.nodes,records.first()))
    }
    @Test fun positionsAreDeterministicBoundedAndIndependentOfListOrder(){
        val ns=(1..26).map{it to (it%5).toString()};val links=(1..25).map{it to it+1}
        val a=LifeOrbitLayout.place(ns,links)
        assertEquals(a,LifeOrbitLayout.place(ns.reversed(),links));assertEquals(ns.size,a.size)
        assertEquals(a.size,a.values.distinct().size)
        assertTrue(a.values.all { it.first in 0f..1000f && it.second in 0f..620f })
        assertNotEquals(a,LifeOrbitLayout.place(ns, emptyList()))
    }
    @Test fun originalPassageIsNotOpenedAtAStaleLine(){
        val content="【卷｜合成资料】\n【日记｜20261115｜合成章节】\n第一次记录"
        val locator="杂记.txt · 合成章节 · 第2行"
        assertEquals("第一次记录",LifeAtlasProjection.localPassage(content,"杂记.txt",2,locator,"第一次记录")?.second?.trim())
        assertNull(LifeAtlasProjection.localPassage(content.replace("第一次记录","完全不同的内容"),"杂记.txt",2,locator,"第一次记录"))
        assertNull(LifeAtlasProjection.localPassage(content,"杂记.txt",3,locator,"第一次记录"))
    }
    @Test fun noDatesAreInventedOnTimeline(){
        val node=n("t",LifeKnowledgeKind.RECORD)
        assertNull(LifeAtlasProjection.date(node))
        val r=node.copy(sources=listOf(LifeKnowledgeSource("测试","",date="错误"),LifeKnowledgeSource("测试","",date="2026-01-02")))
        assertEquals("2026-01-02",LifeAtlasProjection.date(r).toString())
    }
}
