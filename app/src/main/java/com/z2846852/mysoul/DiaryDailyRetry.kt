package com.z2846852.mysoul

/** Persist attempts and actual successes separately. This policy never starts background work
 * on its own; only normal foreground opportunities ask whether a read can start. */
internal object DiaryDailyRetry {
    const val MAX_ATTEMPTS = 3
    private val backoff = listOf(5*60_000L, 30*60_000L, 30*60_000L)
    data class State(
        val successDay:String="", val successAt:Long=0,
        val attemptDay:String="", val attempts:Int=0, val retryAt:Long=0
    )
    data class Ticket(val state:State)
    fun begin(state:State,day:String,now:Long,eligible:Boolean):Ticket? {
        if(!eligible||state.successDay==day)return null
        val sameDay=state.attemptDay==day
        val count=if(sameDay)state.attempts.coerceIn(0,MAX_ATTEMPTS) else 0
        if(count>=MAX_ATTEMPTS)return null
        // Treat a clock correction of more than one entire backoff as clock change, not an endless lockout.
        if(sameDay&&state.retryAt>now&&state.retryAt-now<=backoff.max())return null
        return Ticket(state.copy(attemptDay=day,attempts=count+1,retryAt=now+backoff[count]))
    }
    fun complete(current:State,ticket:Ticket,success:Boolean,day:String,now:Long):State {
        // An obsolete completion cannot override a newer ticket or an explicit successful read.
        if(current!=ticket.state)return current
        return if(success)markSuccess(current,day,now) else current.copy(retryAt=now+backoff[(current.attempts-1).coerceIn(0,MAX_ATTEMPTS-1)])
    }
    fun markSuccess(current:State,day:String,now:Long)=current.copy(successDay=day,successAt=now)
    fun resetAttempts(current:State)=current.copy(attemptDay="",attempts=0,retryAt=0)
}

/** This type has zero network write callbacks: it can only fetch one immutable snapshot
 * and ask for atomic, compare-before-accept local changes. No jots/finance/upload side effects. */
internal object DiaryAutomaticRead {
    fun same(expected:List<DiaryStore.Book>,current:List<DiaryStore.Book>):Boolean =
        expected.sortedBy{it.name}==current.sortedBy{it.name}
    fun requireUnchanged(expected:List<DiaryStore.Book>,current:List<DiaryStore.Book>){
        check(expected.none{it.pending}&&same(expected,current)){"本机日记已改变或有草稿，本轮自动下拉已取消"}
    }
    fun run(expected:List<DiaryStore.Book>,readLocal:()->List<DiaryStore.Book>,
            fetch:()->Map<String,DiaryRemote.RemoteBook>,
            accept:(List<DiaryStore.Book>,List<Pair<DiaryStore.Book?,DiaryStore.Book>>)->Unit):Int {
        requireUnchanged(expected,readLocal())
        val remote=fetch()
        val old=expected.associateBy{it.name}
        val changes=remote.entries.mapNotNull{(name,incoming)->
            require(name in DiaryFormat.books)
            val b=old[name]
            if(b?.sha==incoming.sha)null
            else b to DiaryStore.Book(name,incoming.sha,incoming.text,incoming.text)
        }
        // Final recheck is performed again atomically by the store's accept method.
        requireUnchanged(expected,readLocal())
        accept(expected,changes)
        return changes.size
    }
}
