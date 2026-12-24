package com.z2846852.mysoul
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*

class CocoonGraphIntakeTest{
    private val fact=HorizonFacts.Entry("fact-fixture","关键","案例","原文","https://example.org")
    private val e=HorizonHistory.encode(emptyList())
    private fun pack(source:String,notes:List<HorizonNote>,marks:List<HorizonEvent>)=CocoonIntake.parse(CocoonIntake.pack(
        source,HorizonNotes.encode(notes),HorizonHistory.encode(marks),e,false,CocoonIntake.facts(listOf(fact)),org.json.JSONObject()))
    @Test fun refreshReceivesBothSourcesAndDoesNotSendOrDropLocalOnlyRecords(){
        val local=mutableSetOf("synthetic-local-only");val cloud=mutableSetOf("synthetic-remote")
        val before=cloud.toSet();val reads=mutableListOf<String>()
        repeat(2){CocoonGraphIntake.receiveSources(
            {reads+="transfers";local+=cloud},{reads+="originals";local+="synthetic-legacy"})}
        assertEquals(listOf("transfers","originals","transfers","originals"),reads)
        assertEquals(before,cloud)
        assertEquals(setOf("synthetic-local-only","synthetic-remote","synthetic-legacy"),local)
    }
    @Test fun legacySeedWithoutHumanActivityIsNotGraphKnowledge(){
        val graph=CocoonGraphIntake.overlay(CocoonGraphIntake.bare(),listOf(pack("private-diary",emptyList(),emptyList())),setOf(CocoonGraphIntake.fingerprint(fact)))
        assertEquals(0, graph.getJSONArray("nodes").length())
    }
    @Test fun humanEventMakesSeedReferencedEvidenceNotConfirmedKnowledge(){
        val mark=HorizonEvent("00000000-0000-4000-8000-000000000001",fact.id,HorizonReaction.UNSURE,42)
        val d=pack("com.z2846852.mytodo",emptyList(),listOf(mark))
        val graph=CocoonGraphIntake.overlay(CocoonGraphIntake.bare(),listOf(d,d),setOf(CocoonGraphIntake.fingerprint(fact)))
        val n=graph.getJSONArray("nodes").getJSONObject(0)
        assertEquals("horizon:"+fact.id,n.getString("id"));assertEquals("待核实",n.getString("status"))
        assertEquals(2,n.getJSONArray("sources").length())
        val next=CocoonGraphIntake.overlay(graph,listOf(d),setOf(CocoonGraphIntake.fingerprint(fact)))
        assertEquals(graph.toString(),next.toString())
    }
    @Test fun sameIdDifferingOriginalsPreserveBothAndNoNewDuplicate(){
        val n=HorizonNote("private-id",HorizonKind.TRIAL,"第一版本","原始繁體")
        val a=pack("com.z2846852.mythink",listOf(n),emptyList())
        val b=pack("com.z2846852.mytodo",listOf(n.copy(detail="修訂版本")),emptyList())
        val graph=CocoonGraphIntake.overlay(CocoonGraphIntake.bare(),listOf(a,b),setOf(CocoonGraphIntake.fingerprint(fact)))
        val node=graph.getJSONArray("nodes").getJSONObject(0)
        assertEquals("horizon:"+n.id,node.getString("id"));assertEquals(2,node.getJSONArray("sources").length())
        assertTrue(node.getJSONArray("sources").toString().contains("原始繁體"))
        assertTrue(node.getJSONArray("sources").toString().contains("修訂版本"))
    }
}