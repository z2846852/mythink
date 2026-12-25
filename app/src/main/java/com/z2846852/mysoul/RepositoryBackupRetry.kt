package com.z2846852.mysoul

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The date gate is independent for each backup; failures only delay the next app-open retry. */
internal object RepositoryBackupRetry {
    data class State(
        val successDay: String? = null,
        val failureDay: String? = null,
        val failedAt: Long = 0L,
        val failures: Int = 0
    )

    // A repeated offline launch must not cause continuous Git network requests.
    private val backoffMillis = longArrayOf(60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    /** Old last_* was recorded only on CLONED/UPDATED/CURRENT; attempt_day was not a success. */
    fun legacySuccessDay(lastSuccess: Long, zone: ZoneId): String? =
        if (lastSuccess > 0L) Instant.ofEpochMilli(lastSuccess).atZone(zone).toLocalDate().toString() else null

    fun due(state: State, day: LocalDate, now: Long, force: Boolean): Boolean {
        if (force) return true
        val key = day.toString()
        if (state.successDay == key) return false
        if (state.failureDay != key || state.failures <= 0 || state.failedAt <= 0L) return true
        // The user adjusting wall-clock backwards cannot lock this repository for the day.
        if (now < state.failedAt) return true
        val delay = backoffMillis[(state.failures.coerceIn(1, backoffMillis.size)) - 1]
        return now - state.failedAt >= delay
    }

    fun complete(state: State, day: LocalDate, now: Long, successful: Boolean): State {
        val key = day.toString()
        if (successful) return State(successDay = key)
        val attempt = if (state.failureDay == key) state.failures.coerceIn(0, backoffMillis.size - 1) + 1 else 1
        return state.copy(failureDay = key, failedAt = now, failures = attempt)
    }
}
