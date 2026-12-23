package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic fixtures. No repository access, Android device or personal data. */
class LifeKnowledgeEngineTest {
    private fun book(name:String,body:String)=DiaryStore.Book(name,"fake-blob",body,body)
    private fun diary(body:String)="【卷｜样例卷】\n【日记｜20000102｜样例章节】\n"+body+"\n"
    private fun card(id:String,host:String="a.example",extra:String?=null)=
        HorizonFacts.Entry(id,"样例","标题 "+id,"示例陈述","https://"+host+"/sample/"+id,extra,"样例专题")
    private fun mark(i:Int,card:String,v:HorizonReaction=HorizonReaction.KNOWN)=
        HorizonEvent("00000000-0000-4000-8000-"+i.toString().padStart(12,'0'),card,v,i.toLong())
    private fun red(g:LifeKnowledgeGraph)=g.nodes.filter{it.kind.isRed}

    @Test fun noShippedCatalogIsMistakenForPersonalHistory() {
        assertTrue(LifeKnowledgeEngine.build(horizonCatalog=listOf(card("sample"))).nodes.isEmpty())
        assertTrue(LifeKnowledgeEngine.build().warnings.isEmpty())
    }

    @Test fun dreamAndOrdinaryQuestionsDoNotBecomeFactOrUnknown() {
        val body="待核实：候鸟是否重复路线\n明天起风吗？"
        val g=LifeKnowledgeEngine.build(books=listOf(book("梦",diary(body)),book("杂记",diary("明天起风吗？"))))
        assertTrue(red(g).isEmpty())
        val dream=g.nodes.single{it.kind==LifeKnowledgeKind.RECORD && it.topic=="梦境记录"}
        assertTrue(dream.summary.contains("不作为现实"));assertEquals("梦.txt",dream.sources.single().book)
    }

    @Test fun explicitGapIsSourcedAndDisappearsAfterSourceEdit() {
        val g=LifeKnowledgeEngine.build(books=listOf(book("杂记",diary("记录测试。\n待核实：候鸟是否重复路线\n"))))
        val gap=red(g).single()
        assertEquals("候鸟是否重复路线",gap.title);assertEquals(LifeKnowledgeKind.BLIND_SPOT,gap.kind)
        val ch=g.neighbors(gap.id).single{it.kind==LifeKnowledgeKind.RECORD}
        assertEquals(2,ch.sources.single().line);assertNull(ch.sources.single().revision)
        val after=LifeKnowledgeEngine.build(books=listOf(book("杂记",diary("资料已核对。"))))
        assertTrue(red(after).isEmpty());assertTrue(after.nodes.any{it.id==ch.id})
        assertEquals(after,LifeKnowledgeEngine.build(books=listOf(book("杂记",diary("资料已核对。")))))
    }

    @Test fun sourceSearchUsesLocatorAndTopicUsesActualText() {
        val g=LifeKnowledgeEngine.build(books=listOf(book("杂记",diary("此次出行记录有地铁。"))))
        val source=g.search("杂记.txt",LifeKnowledgeKind.RECORD).single()
        assertTrue(g.neighbors(source.id).any{it.title=="旅行与出行"})
        assertFalse(g.nodes.any{it.title=="个人财务"})
        assertTrue(LifeKnowledgeEngine.build().nodes.none{it.id==source.id})
    }

    @Test fun unsureIsDistinctFromNewDisagreementAndClear() {
        val events=listOf(mark(1,"x",HorizonReaction.NEW),mark(2,"x",HorizonReaction.DISAGREE))
        fun g(es:List<HorizonEvent>)=LifeKnowledgeEngine.build(horizonCatalog=listOf(card("x")),horizonEvents=es)
        assertTrue(red(g(events)).isEmpty())
        val unsure=events+mark(3,"x",HorizonReaction.UNSURE)
        assertEquals("gap:horizon:x",red(g(unsure)).single().id)
        assertTrue(red(g(unsure+mark(4,"x",HorizonReaction.BELIEF_CLEAR))).isEmpty())
        assertTrue(red(g(unsure+mark(4,"x",HorizonReaction.BELIEVE))).isEmpty())
    }

    @Test fun sourceConcentrationCountsDistinctMarkedCardsNotRepeatedEvents() {
        val cards=listOf(card("a"),card("b"),card("c"))
        val es=listOf(mark(1,"a"),mark(2,"b"),mark(3,"c"))
        fun g(cs:List<HorizonFacts.Entry>,m:List<HorizonEvent>)=LifeKnowledgeEngine.build(horizonCatalog=cs,horizonEvents=m)
        assertTrue(red(g(cards,listOf(mark(1,"a"),mark(2,"a"),mark(3,"a")))).isEmpty())
        val graph=g(cards,es);val c=red(graph).single()
        assertEquals(LifeKnowledgeKind.COCOON,c.kind)
        assertEquals(setOf("horizon:a","horizon:b","horizon:c"),graph.neighbors(c.id).filter{it.kind==LifeKnowledgeKind.CLAIM}.map{it.id}.toSet())
        assertTrue(c.summary.contains("a.example"))
        assertTrue(red(g(cards+card("d","b.example"),es+mark(4,"d"))).isEmpty())
        assertTrue(red(g(listOf(card("a","a.example","https://b.example/data"),card("b"),card("c")),es)).isEmpty())
        assertTrue(red(g(listOf(card("a"),card("b"),card("c").copy(source="file:///never")),es)).isEmpty())
        assertNull(g(listOf(card("a").copy(source="https://fake:secret@a.example/path")),es.take(1)).nodes.flatMap{it.sources}.firstOrNull{it.url!=null})
    }

    private fun evidenceDoc():CognitionEvidenceDocument {
        val e=CognitionEvidence("s","杂记.txt","a".repeat(40),5,8,"2000-01-01",null,"observation","样本记录甲")
        val counter=e.copy(id="c",observation="样本记录乙",lineStart=18,lineEnd=20)
        val m=CognitionEvidenceModel("m","样例模型","hypothesis",listOf("两条相反的观察"),listOf("s"),listOf("c"),
            listOf(CognitionHypothesis("测试条件是否必要","unverified","做一次对照观察")),emptyList(),"样例专题")
        return CognitionEvidenceDocument(1,"","",mapOf("s" to e,"c" to counter),listOf(m))
    }

    @Test fun modelIsNotFactAndOpposingSourcesAreNotConflated() {
        val g=LifeKnowledgeEngine.build(cognition=evidenceDoc())
        assertEquals(LifeKnowledgeKind.CLAIM,g.nodes.single{it.id=="model:m"}.kind)
        assertTrue(g.edges.any{it.from=="model:m" && it.to=="evidence:s" && it.label.contains("支持")})
        assertTrue(g.edges.any{it.from=="model:m" && it.to=="evidence:c" && it.label.contains("反例")})
        assertEquals("做一次对照观察",red(g).single().nextStep)
        val src=g.nodes.single{it.id=="evidence:s"}.sources.single()
        assertEquals(5,src.line);assertEquals(8,src.lineEnd);assertEquals("a".repeat(40),src.revision)
    }

    @Test fun doesNotCountLegacyAndNewCognitionTwice() {
        val l=CognitionGraphDocument(1,"","",emptyList(),listOf(GraphNode(7,"旧","测试","建议","HYP","未核实",emptyList())),emptyList())
        assertEquals("legacy:7",red(LifeKnowledgeEngine.build(legacy=l)).single().id)
        assertTrue(LifeKnowledgeEngine.build(legacy=l,cognition=evidenceDoc()).nodes.none{it.id.startsWith("legacy:")})
    }

    @Test fun monthlySourceClaimsAreNotAutomaticallyConfirmed() {
        fun state(certainty:String,evidence:JSONArray):JSONObject {
            val req=JSONObject().put("month","2000-01").put("questions",JSONArray().put(JSONObject().put("id","F1").put("question","样例问题")))
            val r=JSONObject().put("schema_version",1).put("month","2000-01").put("answers",JSONObject().put("F1",
                JSONObject().put("answer","样例答案").put("certainty",certainty).put("evidence",evidence)))
            return JSONObject().put("request",req).put("submitted",false).put("answers",JSONObject().put("F1","本人的看法")).put("independent",r)
        }
        fun graph(c:String,ev:JSONArray=JSONArray())=LifeKnowledgeEngine.build(reviews=listOf(state(c,ev)))
        assertTrue(graph("FACT").warnings.isNotEmpty())
        assertFalse(graph("FACT").nodes.any{it.id.endsWith(":ai")})
        val g=graph("FACT",JSONArray().put("合成材料一"));val ai=g.nodes.single{it.id.endsWith(":ai")}
        assertEquals(LifeKnowledgeKind.CLAIM,ai.kind);assertTrue(ai.summary.contains("尚未独立核对"))
        assertTrue(g.neighbors(ai.id).any{it.id.endsWith(":self")});assertTrue(red(g).isEmpty())
        val u=red(graph("UNKNOWN")).single();assertEquals(LifeKnowledgeKind.BLIND_SPOT,u.kind)
    }
}
