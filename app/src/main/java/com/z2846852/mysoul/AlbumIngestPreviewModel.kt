package com.z2846852.mysoul

/** In-memory processing item, local to the backup screen. Never written to a notice, cache or report. */
internal class IngestPreviewItem(
    val uri: String, val name: String, source: String, val image: Boolean, val trial: Boolean
) {
    val folder = source.substringBeforeLast('/', "").ifBlank { "相册根目录" }
}

/** One decoder at a time, no queue, one attempt per displayed item, and no stale completion. */
internal class AlbumPreviewGate<T : Any>(
    private val stableMs: Long = 350,
    private val minIntervalMs: Long = 750
) {
    data class Request<T>(val item: T, val generation: Long)
    var item: T? = null
        private set
    private var generation = 0L
    private var since = 0L
    private var lastStart: Long? = null
    private var decoding: Long? = null
    private var attempted: Long? = null

    fun show(next: T?, nowMs: Long): Boolean {
        if (next === item) return false
        item = next
        since = nowMs
        generation++
        return true
    }

    fun begin(nowMs: Long): Request<T>? {
        val current = item ?: return null
        if (decoding != null || attempted == generation || nowMs - since < stableMs ||
            lastStart?.let { nowMs - it < minIntervalMs } == true) return null
        decoding = generation
        attempted = generation
        lastStart = nowMs
        return Request(current, generation)
    }

    fun finish(result: Request<T>): Boolean {
        if (decoding != result.generation) return false
        decoding = null
        return result.generation == generation && item === result.item
    }
}
