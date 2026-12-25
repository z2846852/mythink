package com.z2846852.mysoul

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class RepositoryBackupRetryTest {
    private val day = LocalDate.of(2026, 12, 25)
    private val tomorrow = day.plusDays(1)
    private val now = 1_000_000L
    private val minute = 60_000L
    private val fresh = RepositoryBackupRetry.State()
    private fun due(s: RepositoryBackupRetry.State, t: Long, d: LocalDate = day, force: Boolean = false) =
        RepositoryBackupRetry.due(s,d,t,force)

    @Test fun oneRepositoryFailureDoesNotBlockTheOtherOrRecoveryTheSameDay() {
        val failedDiary = RepositoryBackupRetry.complete(fresh,day,now,false)
        assertTrue(due(fresh,now)) // health is still due
        val successfulHealth = RepositoryBackupRetry.complete(fresh,day,now,true)
        assertFalse(due(successfulHealth,now+minute))
        assertFalse(due(failedDiary,now+minute-1))
        assertTrue(due(failedDiary,now+minute))
        val recoveredDiary = RepositoryBackupRetry.complete(failedDiary,day,now+minute,true)
        assertFalse(due(recoveredDiary,now+minute*2))
        assertEquals(day.toString(),recoveredDiary.successDay)
        assertEquals(0,recoveredDiary.failures)
    }

    @Test fun offlineBothRecoverOnSameDayWithoutContinuousRetries() {
        val diary = RepositoryBackupRetry.complete(fresh,day,now,false)
        val health = RepositoryBackupRetry.complete(fresh,day,now+1000,false)
        assertFalse(due(diary,now+1000))
        assertFalse(due(health,now+minute))
        assertTrue(due(diary,now+minute+1000))
        assertTrue(due(health,now+minute+1000))
        assertFalse(due(RepositoryBackupRetry.complete(diary,day,now+minute+1000,true),now+minute*5))
        assertFalse(due(RepositoryBackupRetry.complete(health,day,now+minute+1000,true),now+minute*5))
    }

    @Test fun retriesAreBoundedAndTomorrowIgnoresYesterdayBackoff() {
        var state = fresh
        repeat(20) { i -> state = RepositoryBackupRetry.complete(state,day,now+i,false) }
        assertEquals(4,state.failures)
        assertFalse(due(state,state.failedAt+30*minute-1))
        assertTrue(due(state,state.failedAt+30*minute))
        assertTrue(due(state,state.failedAt+1,tomorrow))
        assertTrue(due(state,now-1)) // clock moved back
        assertEquals(1,RepositoryBackupRetry.complete(state,tomorrow,now+1,false).failures)
    }

    @Test fun oldSuccessDateMigratesButOldAttemptNeverSuppressesBackup() {
        val zone=ZoneId.of("Asia/Shanghai")
        val millis=day.atTime(8,0).atZone(zone).toInstant().toEpochMilli()
        val success=RepositoryBackupRetry.legacySuccessDay(millis,zone)
        assertEquals(day.toString(),success)
        assertNull(RepositoryBackupRetry.legacySuccessDay(0,zone))
        assertFalse(due(fresh.copy(successDay=success),millis))
        assertTrue(due(fresh.copy(successDay=success),millis,tomorrow))
        assertTrue(due(fresh,millis)) // old attempt_day is intentionally not interpreted
    }

    @Test fun userForcedUpdateBypassesBothSuccessAndBackoff() {
        val success = RepositoryBackupRetry.complete(fresh,day,now,true)
        val failed = RepositoryBackupRetry.complete(fresh,day,now,false)
        assertTrue(due(success,now,force=true))
        assertTrue(due(failed,now,force=true))
        assertEquals(day.toString(),RepositoryBackupRetry.complete(success,day,now,false).successDay)
    }
}
