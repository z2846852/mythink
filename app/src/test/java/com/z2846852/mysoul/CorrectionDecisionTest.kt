package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
class CorrectionDecisionTest {
    private fun row(i:Int,kind:String,note:String="",source:String="fixture")=CorrectionDecisions.new(
        source,kind,note,Instant.ofEpochSecond(i.toLong()),"00000000-0000-4000-8000-"+i.toString().padStart(12,'0'))
    @Test fun evidenceNeverChangesJudgmentOriginalOrModelAssessment(){
        val denied=row(1,"DENY","不是我的要求")
        val evidence=row(2,"EVIDENCE","参见原文")
        val revised=row(3,"REVISE","正确的范围")
        val other=row(4,"CONFIRM",source="unrelated")
        val first=CorrectionDecisions.merge(listOf(denied,evidence,other))
        val view=CorrectionDecisions.forSource(first,"fixture")
        assertEquals("DENY",CorrectionDecisions.decision(view)?.kind)
        assertEquals(2,view.size)
        val merged=CorrectionDecisions.merge(first,listOf(denied,revised))
        assertEquals(merged,CorrectionDecisions.parse(CorrectionDecisions.encode(merged)))
        assertEquals(revised,CorrectionDecisions.decision(CorrectionDecisions.forSource(merged,"fixture")))
        assertNull(CorrectionDecisions.decision(listOf(evidence)))
    }
    @Test fun denialRetiresOldRevisionWithoutDeletingItsHistory(){
        val r=row(1,"REVISE","first revision");val extra=row(2,"EVIDENCE","same fixture")
        val deny=row(3,"DENY");val lost=CorrectionDecisions.forSource(listOf(r,extra,deny),"fixture")
        assertEquals(deny,CorrectionDecisions.decision(lost))
        assertNull(CorrectionDecisions.currentRevision(lost))
        val again=CorrectionDecisions.forSource(lost+row(4,"CONFIRM"),"fixture")
        assertNull(CorrectionDecisions.currentRevision(again)) // don't resurrect a withdrawn sentence
        assertTrue(r in lost && extra in lost)
    }
    @Test fun laterConfirmationAppliesToTheSecondRevisionOnly(){
        val a=row(1,"REVISE","old");val b=row(2,"REVISE","new");val c=row(3,"CONFIRM")
        val d=row(4,"EVIDENCE","new detail")
        val view=CorrectionDecisions.forSource(listOf(d,b,c,a),"fixture")
        assertEquals(c,CorrectionDecisions.decision(view));assertEquals(b,CorrectionDecisions.currentRevision(view))
    }

    @Test fun rejectSameEventIdWithDifferentContentAndEmptyEvidence(){
        val row=row(1,"DENY")
        assertTrue(runCatching{CorrectionDecisions.merge(listOf(row),listOf(row.copy(note="changed")))}.isFailure)
        assertTrue(runCatching{row(2,"EVIDENCE")}.isFailure)
        assertTrue(runCatching{row(2,"REVISE"," ")}.isFailure)
        assertTrue(runCatching{row(2,"AUTO_CONFIRM")}.isFailure)
    }
    @Test fun cachedAndRefreshedViewsUseOnlyThisVersionsDecisions(){
        val old=row(1,"DENY",source="previous")
        val revise=row(2,"REVISE","scoped wording");val evidence=row(3,"EVIDENCE","source");val yes=row(4,"CONFIRM")
        val local=CorrectionDecisions.bySource(listOf(old,evidence,revise))
        val fresh=CorrectionDecisions.bySource(CorrectionDecisions.parse(CorrectionDecisions.encode(listOf(yes,evidence,old,revise))))
        assertEquals("本人已修正",CorrectionDecisions.verdictLabel(local.getValue("fixture")))
        assertEquals("本人已确认修正版",CorrectionDecisions.verdictLabel(fresh.getValue("fixture")))
        assertEquals("本人已否认",CorrectionDecisions.verdictLabel(fresh.getValue("previous")))
        assertEquals("本人未确认",CorrectionDecisions.verdictLabel(emptyList()))
        assertEquals(revise,CorrectionDecisions.currentRevision(fresh.getValue("fixture")))
        assertEquals(listOf(yes,evidence,revise),fresh.getValue("fixture"))
    }
    @Test fun handoffKeyIndependentOfTitleOrDevice(){
        assertNotEquals(ActionBridge.taskId("a"),ActionBridge.taskId("b"))
        assertEquals(ActionBridge.taskId("a"),ActionBridge.taskId("a"))
        assertFalse(ActionBridge.valid("bad\nkey"))
    }

    @Test fun offlineDecisionStaysPendingUntilConfirmedByReadback(){
        val d=row(1,"REVISE","Correct fixture");var cloud=emptyList<CorrectionDecision>();val local=listOf(d)
        var ack=emptyList<CorrectionDecision>();var writes=0
        fun cycle(writeOk:Boolean,readBackOk:Boolean)=CorrectionSync.run(true,{null to cloud},
            {CorrectionDecisions.merge(it,local)},{ack=it}){_,rows->
            ++writes;check(writeOk){"offline"};if(readBackOk)cloud=rows
        }
        assertTrue(runCatching{cycle(false,false)}.isFailure);assertTrue(ack.isEmpty())
        assertTrue(runCatching{cycle(true,false)}.isFailure);assertTrue(ack.isEmpty())
        cycle(true,true);assertEquals(local,ack);val before=writes
        cycle(true,true);assertEquals(before,writes);assertEquals(local,cloud)
    }
    @Test fun archivePagingReadsAll1001UuidFilesWithoutLoadingThemAtOnce(){
        val names=(1..1001).map{row(it,"CONFIRM").id+".json"}.reversed()
        val catalog=ActionArchive.index(names)
        val seen=mutableListOf<String>();var offset=0
        while(offset<catalog.size){
            val p=ActionArchive.page(catalog,offset){name->seen.add(name);1L to name}
            assertTrue(p.rows.size in 1..12);offset=p.end
        }
        assertEquals(catalog,seen);assertEquals(names.toSet(),seen.toSet())
        assertTrue(runCatching{ActionArchive.index(listOf("../outside.json"))}.isFailure)
    }
}
