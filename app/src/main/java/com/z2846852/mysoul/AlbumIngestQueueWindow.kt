package com.z2846852.mysoul

internal data class IngestQueueTile(val rowId: Long, val uri: String, val image: Boolean)

/** The gallery has a virtual row count, but only one small SQL window and bounded bitmaps. */
internal object AlbumIngestQueueWindow {
    const val COLUMNS = 4
    const val PAGE_ITEMS = 128
    private const val BEFORE_ROWS = 8

    fun pending(total: Int, sent: Int, duplicate: Int, failed: Int) =
        (total - sent - duplicate - failed).coerceAtLeast(0)

    fun rows(items: Int) = (items.coerceAtLeast(0) + COLUMNS - 1) / COLUMNS

    fun firstItem(firstRow: Int) = (firstRow - BEFORE_ROWS).coerceAtLeast(0) * COLUMNS

    fun covers(start: Int, total: Int, firstRow: Int, visibleRows: Int): Boolean {
        val first = firstRow * COLUMNS
        val end = minOf(total, (firstRow + visibleRows + 2) * COLUMNS)
        return first >= start && end <= start + PAGE_ITEMS
    }
}
