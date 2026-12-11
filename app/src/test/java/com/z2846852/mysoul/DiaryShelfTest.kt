package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiaryShelfTest {
    private val id = "a".repeat(40)
    private fun entry(path: String, type: String = "blob", mode: String = "100644") =
        JSONObject().put("path", path).put("type", type).put("mode", mode).put("sha", id)

    @Test fun onlyRootRegularTxtFilesAreBooks() {
        val tree = JSONArray(listOf(
            entry("回忆录.txt"), entry("ai.txt"), entry("旅行 2027.txt"),
            entry("碎碎念.txt"), entry("README.md"), entry(".cache.txt"), entry("data/notes/local.txt"),
            entry("归档.txt", "tree", "040000"), entry("联接.txt", mode = "120000")
        ))
        val found = DiaryShelf.rootBooks(JSONObject().put("tree", tree).put("truncated", false))
        assertEquals(mapOf("回忆录" to id, "ai" to id, "旅行 2027" to id), found)
        assertEquals(listOf("回忆录", "ai", "旅行 2027"), DiaryShelf.ordered(found.keys))
        assertFalse(DiaryShelf.isBookName("../杂记"))
        assertFalse(DiaryShelf.isBookName("data\\notes"))
        assertNull(DiaryShelf.nameFromPath("备份.TXT"))
    }

    @Test fun incompleteTreeCannotHideCachedBooks() {
        val root = JSONObject().put("tree", JSONArray()).put("truncated", true)
        assertThrows(IllegalStateException::class.java) { DiaryShelf.rootBooks(root) }
    }

    @Test fun contextBookStaysOutOfDiaryAggregates() {
        val text = "【卷｜例子】\n【日记｜20261211｜标题】\n正文"
        val entries = DiaryIndex.entries(mapOf("ai" to text, "梦" to text, "旅行" to text))
        assertEquals(setOf("梦", "旅行"), entries.map { it.book }.toSet())
    }
}
