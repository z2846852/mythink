package com.z2846852.mysoul

import org.json.JSONObject

/** Root-level UTF-8 .txt books; the legacy jot inbox is not a book. */
internal object DiaryShelf {
    private const val SUFFIX = ".txt"
    private const val JOT = "碎碎念"
    private const val CONTEXT = "ai"
    private val sha = Regex("[0-9a-f]{40}")

    fun isBookName(name: String): Boolean = name.isNotBlank() && !name.startsWith(".") &&
        name != JOT && name.none { it == '/' || it == '\\' || it.isISOControl() }

    fun nameFromPath(path: String): String? = path.takeIf { it.endsWith(SUFFIX) }
        ?.removeSuffix(SUFFIX)?.takeIf(::isBookName)

    fun ordered(names: Collection<String>): List<String> = names.filter(::isBookName).distinct().sortedWith(
        compareBy<String> { DiaryFormat.books.indexOf(it).let { index -> if (index < 0) Int.MAX_VALUE else index } }
            .thenBy { it }
    )

    fun rootBooks(result: JSONObject): Map<String, String> {
        check(!result.optBoolean("truncated")) { "日记根目录列表不完整，保留本机记录" }
        val entries = result.getJSONArray("tree")
        val books = linkedMapOf<String, String>()
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            if (entry.optString("type") != "blob" || entry.optString("mode") !in setOf("100644", "100755")) continue
            val name = nameFromPath(entry.optString("path")) ?: continue
            val id = entry.getString("sha")
            check(sha.matches(id) && books.put(name, id) == null) { "日记目录文件记录无效" }
        }
        return books
    }

    fun isContextBook(name: String) = name.equals(CONTEXT, ignoreCase = true)
}
