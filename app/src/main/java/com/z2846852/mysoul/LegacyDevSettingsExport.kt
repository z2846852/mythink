package com.z2846852.mysoul

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** The legacy My Dev interchange format. The screen owns the document picker, not the
 * allowlist: unrelated preferences, credentials and personal content must not be exported. */
internal object LegacyDevSettingsExport {
    private val repo = "[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"
    private val draft = Regex("(requirement-draft|feedback-inbox)/"+repo)
    private val configuration = Regex(repo+"/(build|test|order)")
    private const val MAX_BYTES = 16*1024*1024
    data class Encoded(val bytes:ByteArray, val count:Int)

    fun encode(account:String,snapshot:Map<String,*>):Encoded {
        val entries=JSONObject()
        val bulkKey="dev_bulk_excluded/"+account.lowercase(Locale.ROOT)
        for ((key,value) in snapshot) {
            if (key!="dev_sort_recent" && key!=bulkKey && !draft.matches(key) && !configuration.matches(key)) continue
            when(value) {
                is Set<*> -> entries.put(key,JSONArray(value.toList()))
                is String,is Boolean,is Int -> entries.put(key,value)
                else -> error("开发设置类型无效")
            }
        }
        val bytes=JSONObject().put("schema_version",1).put("account",account)
            .put("entries",entries).toString(2).toByteArray(Charsets.UTF_8)
        require(bytes.size<=MAX_BYTES){"迁移文件过大，请先处理部分草稿"}
        return Encoded(bytes,entries.length())
    }
}
