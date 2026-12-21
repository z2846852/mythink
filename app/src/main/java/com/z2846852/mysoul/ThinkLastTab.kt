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
    private val mainTabs = setOf(0, 2, 3, 4, 5, 6, 7)
    fun main(n: Int) = "main:" + (n.takeIf { it in mainTabs } ?: 0)
    fun mainIndex(tab: String?) = tab?.takeIf { it.startsWith("main:") }?.removePrefix("main:")?.toIntOrNull()?.takeIf { it in mainTabs } ?: 0
    /** Preserve legacy preference parsing, but route old tools to history instead. */
    fun restoredEntry(tab: String?): String =
        if (!valid(tab) || tab == BACKUP || tab == main(6) || tab == main(7)) main(0) else tab!!
    fun valid(tab: String?) = tab in setOf(GALLERY, COMPUTER, BACKUP) ||
        (tab?.startsWith("main:") == true && tab == main(mainIndex(tab)))
    fun read(c: Context): String = c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE)
        .getString("entry", null)?.takeIf(::valid) ?: main(0)
    fun save(c: Context, tab: String) {
        if (valid(tab)) c.getSharedPreferences("think_last_tab", Context.MODE_PRIVATE)
            .edit().putString("entry", tab).apply()
    }
}

internal fun albumUpdater(activity: Activity) = UpdateManager(activity, UpdateConfig(
    repository = "z2846852/mythink", tagPrefix = "v0.1.", apkAsset = "MyThink-release.apk",
    manifestAsset = "MyThink-updates.json", requiresToken = false, preferSystemInstaller = true))
