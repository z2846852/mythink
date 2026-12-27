package com.z2846852.mysoul

/** Resume authorization never creates a batch, changes a grant, or carries over to a new pairing. */
internal object AlbumIngestAutoResumePolicy {
    const val FULL_SCOPE = "3"
    private val transientBlocks = setOf("WIFI_REQUIRED", "PC_OFF_WIFI", "WIFI_ROUTE_DENIED",
        "WINDOWS_UNAVAILABLE", "INGEST_RESTARTING", "SYSTEM_WAIT", "SCHEDULE_FAILED",
        "SERVICE_NOT_STARTED", "SERVICE_TIME_LIMIT", "TEMP_BACKUP_LIMIT", "INGEST_BUSY",
        "INDEX_BUILDING", "INDEX_FAILED")

    fun retryableBlock(state: String, reason: String) = state == "blocked" && reason in transientBlocks
    fun resumable(scope: String, state: String, reason: String) =
        scope == FULL_SCOPE && (state in setOf("queued", "scanning", "connecting", "running", "waiting") ||
            retryableBlock(state, reason))

    fun mayLaunch(api: Int, candidate: AutoBackupCheckpoint?, enabled: Boolean, currentPeer: String?,
                  suppressedBatch: String?, fullGrant: Boolean, visible: Boolean, idle: Boolean,
                  onLocalWifi: Boolean, userStopped: Boolean) =
        api >= 34 && candidate != null && enabled && candidate.peer == currentPeer &&
            candidate.id != suppressedBatch && fullGrant && visible && idle && onLocalWifi && !userStopped &&
            resumable(candidate.scope, candidate.state, candidate.reason)

    fun userStopped(lastUserExitMs: Long?, armedMs: Long) = lastUserExitMs != null && lastUserExitMs >= armedMs
}

internal data class AutoBackupCheckpoint(val id: String, val peer: String, val scope: String,
                                         val state: String, val reason: String)
