package com.z2846852.mysoul

import android.app.Activity
import android.content.Context
import com.z2846852.mykit.UpdateConfig
import com.z2846852.mykit.UpdateManager

/** Store only a navigation destination, not an activity intent, a media URI, or backup credentials. */
internal object ThinkLastTab {
    const val GALLERY = "gallery"
    const val COMPUTER = "computer_album"
    const val BACKUP = "album_backup"
    const val OVERVIEW = "main:8"
    const val DIARY = "main:2"
    const val GRAPH = "main:3"
    const val CHRONICLE = "main:0"

    // The old keys are persisted on real phones. Redirect them, never erase their underlying records.
    fun canonical(raw: String?): String? = when (raw) {
        CHRONICLE, OVERVIEW, DIARY, GRAPH, GALLERY, COMPUTER, "main:4" -> raw
        BACKUP -> GALLERY
        "main:5", "main:6" -> GRAPH
        "main:7" -> DIARY
        else -> null
    }
    fun main(n: Int) = when (n) {
        0 -> CHRONICLE
        8 -> OVERVIEW
        3, 5, 6 -> GRAPH
        4 -> "main:4"
        else -> DIARY
    }
    fun valid(tab: String?) = canonical(tab) != null
    fun mainIndex(tab: String?) = when (canonical(tab)) {
        CHRONICLE -> 0
        OVERVIEW -> 8
        GRAPH -> 3
        "main:4" -> 4
        else -> 2
    }
    fun parent(tab: String?): String = when (canonical(tab)) {
        GALLERY, COMPUTER -> GALLERY
        OVERVIEW -> OVERVIEW
        GRAPH -> GRAPH
        else -> DIARY
    }
    fun restore(raw: String?): String = canonical(raw)?.takeUnless { it == "main:4" } ?: DIARY
    fun read(c: Context): String = restore(c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE)
        .getString("entry", null))
    fun save(c: Context, tab: String) {
        val entry = canonical(tab) ?: return
        // Settings and utilities never replace the user's actual destination on next launch.
        if (entry == "main:4") return
        c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE).edit().putString("entry", entry).apply()
    }

}

internal fun albumUpdater(activity: Activity) = UpdateManager(activity, UpdateConfig(
    repository = "z2846852/mythink", tagPrefix = "v0.1.", apkAsset = "MyThink-release.apk",
    manifestAsset = "MyThink-updates.json", requiresToken = false, preferSystemInstaller = true))
