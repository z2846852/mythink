package com.z2846852.mysoul

import android.content.Context

/**
 * A stable local identity, independent of the receiver's sanitized destination path.
 * No prefix matching: selecting Camera never implicitly includes a newly created Camera/subdir.
 */
internal object AlbumFolderKey {
    fun of(volume: String?, relative: String?): String? {
        if (volume.isNullOrEmpty() || relative.isNullOrEmpty() ||
            volume.any { it == '/' || it == '\\' || it.isISOControl() }) return null
        val body = relative.removeSuffix("/")
        if (body.isEmpty() || body.contains('\\') || body.any { it.isISOControl() }) return null
        val parts = body.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." }) return null
        return "$volume/$body"
    }
    fun label(key: String): String = key.substringAfter('/') +
        if (key.substringBefore('/') == "external_primary") "" else " · 存储卷 " + key.substringBefore('/')
}

internal class AlbumVideoFolders(context: Context) {
    private val settings = context.getSharedPreferences("local_album_video_selection_v1", Context.MODE_PRIVATE)
    fun read(): Set<String> = settings.getStringSet("selected", emptySet()).orEmpty().toSet()
    fun save(selected: Set<String>): Boolean = settings.edit().putStringSet("selected", selected.toSet()).commit()
}

internal data class AlbumFolderSize(val key: String, val videos: Int, val bytes: Long, val unknown: Int, val previewUri: String? = null)

internal object AlbumVideoSelection {
    fun includes(image: Boolean, folder: String?, selected: Set<String>): Boolean =
        image || (folder != null && folder in selected)
    fun checkpointFolder(image: Boolean, folder: String?): String? = if (image) null else folder
    fun reconcile(previous: String, key: String?, selected: Set<String>, supported: Boolean): String =
        when {
            previous != "pending" && previous != "video_held" -> previous
            !includes(false, key, selected) -> "video_held"
            !supported -> "failed"
            else -> "pending"
        }
    fun saveVisible(previous: Set<String>, visible: Set<String>, checked: Set<String>) =
        (previous - visible) + (checked intersect visible)
}
internal data class AlbumFolderInventory(val scope: Int, val folders: List<AlbumFolderSize>, val unknown: Int)
