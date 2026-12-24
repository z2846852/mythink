package com.z2846852.mysoul
import org.junit.Test
import org.junit.Assert.*

class DiaryDailyRetryTest {
    private val firstDay="2026-01-01"
    private val t=1_000_000L
    @Test fun offlineDoesNotConsumeSuccessAndSameDayAfterBackoffWorks() {
        val a=DiaryDailyRetry.begin(DiaryDailyRetry.State(),firstDay,t,true)!!
        var s=a.state
        s=DiaryDailyRetry.complete(s,a,false,firstDay,t+100)
        assertEquals("",s.successDay)
        assertNull(DiaryDailyRetry.begin(s,firstDay,t+100,true))
        val b=DiaryDailyRetry.begin(s,firstDay,t+5*60_000+100,false)
        assertNull(b)
        val retry=DiaryDailyRetry.begin(s,firstDay,t+5*60_000+100,true)!!
        s=DiaryDailyRetry.complete(retry.state,retry,true,firstDay,t+5*60_000+104)
        assertEquals(firstDay,s.successDay)
        assertEquals(t+5*60_000+104,s.successAt)
        assertNull(DiaryDailyRetry.begin(s,firstDay,t+6*60_000,true))
    }
    @Test fun threeFailuresAreBoundedButNextDayMayTryImmediately() {
        var s=DiaryDailyRetry.State();var now=t
        repeat(3){
            val x=DiaryDailyRetry.begin(s,firstDay,now,true)!!
            s=DiaryDailyRetry.complete(x.state,x,false,firstDay,now+1)
            now+=30*60_000+1
        }
        assertEquals(3,s.attempts)
        assertNull(DiaryDailyRetry.begin(s,firstDay,now,true))
        assertEquals(1,DiaryDailyRetry.begin(s,"2026-01-02",now,true)!!.state.attempts)
    }
    @Test fun manualSuccessAndStaleAsyncCompletionDoNotOverrideEachOther() {
        val x=DiaryDailyRetry.begin(DiaryDailyRetry.State(),firstDay,t,true)!!
        val manual=DiaryDailyRetry.markSuccess(x.state,firstDay,t+4)
        assertEquals(manual,DiaryDailyRetry.complete(manual,x,false,firstDay,t+9))
        assertNull(DiaryDailyRetry.begin(manual,firstDay,t+20_000,true))
        val next=DiaryDailyRetry.complete(x.state,x,true,"2026-01-02",t+80_000)
        assertEquals("2026-01-02",next.successDay)
    }
    @Test fun persistedAttemptWithoutCompletionAllowsLaterRecovery() {
        val x=DiaryDailyRetry.begin(DiaryDailyRetry.State(),firstDay,t,true)!!
        // Recreated process observes only persisted ticket, not an in-memory success.
        assertNull(DiaryDailyRetry.begin(x.state,firstDay,t+1,true))
        assertNotNull(DiaryDailyRetry.begin(x.state,firstDay,t+5*60_000,true))
    }

    private val clean=DiaryStore.Book("杂记","a","旧","旧")
    private fun remote()=mapOf("杂记" to DiaryRemote.RemoteBook("b","新"))
    @Test fun alreadyPendingOrNewDraftBeforeWorkerDoesNotFetch(){
        var requests=0
        val edited=clean.copy(draft="未传")
        val r=runCatching{DiaryAutomaticRead.run(listOf(clean),{listOf(edited)},{requests++;remote()},{_,_->fail("不能接收")})}
        assertTrue(r.isFailure);assertEquals(0,requests)
        val pending=runCatching{DiaryAutomaticRead.run(listOf(edited),{listOf(edited)},{requests++;remote()},{_,_->fail("不能接收")})}
        assertTrue(pending.isFailure);assertEquals(0,requests)
    }
    @Test fun draftCreatedWhileRemoteReadOrImmediatelyBeforeLocalAcceptanceSurvives(){
        var local=listOf(clean);var writes=0;var requests=0
        val r=runCatching{DiaryAutomaticRead.run(local,{local},{requests++;local=listOf(clean.copy(draft="新草稿"));remote()},{_,_->writes++})}
        assertTrue(r.isFailure);assertEquals(1,requests);assertEquals(0,writes)
        assertEquals("新草稿",local.single().draft)
        local=listOf(clean)
        val late=runCatching{DiaryAutomaticRead.run(local,{local},{remote()},{expected,_ ->
            local=listOf(clean.copy(draft="接收前产生"))
            DiaryAutomaticRead.requireUnchanged(expected,local);writes++
        })}
        assertTrue(late.isFailure);assertEquals(0,writes);assertEquals("接收前产生",local.single().draft)
    }
    @Test fun automaticOnlyAcceptsReadBooksAndDoesNotTouchOtherScopes(){
        var local=listOf(clean);var requests=0
        val n=DiaryAutomaticRead.run(local,{local},{requests++;remote()},{expected,changes->
            DiaryAutomaticRead.requireUnchanged(expected,local)
            assertEquals(listOf("杂记"),changes.map{it.second.name})
            local=changes.map{it.second}
        })
        assertEquals(1,n);assertEquals(1,requests);assertEquals("新",local.single().draft)
        assertFalse(local.single().pending)
    }
}