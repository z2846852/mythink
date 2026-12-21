package com.z2846852.mysoul

import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-selected copy only. Never serializes SharedPreferences wholesale, account secrets,
 * computer pairing state, backup checkpoint, gallery content, journals or finance data.
 */
internal object TodoMigrationExport {
    const val SCHEMA = "mythink-to-mytodo/v1"
    const val MAX_BYTES = 8 * 1024 * 1024

    data class WelfareBase(val branch: String, val exists: Boolean, val selected: Set<Int>, val notes: Map<Int, String>)
    private fun welfareState(selected: Set<Int>, notes: Map<Int, String>) = JSONObject()
        .put("selected", JSONArray(selected.sorted()))
        .put("notes", JSONObject().apply { notes.toSortedMap().forEach { (id, note) -> put(id.toString(), note) } })

    fun bytes(
        notes: List<HorizonNote>,
        events: List<HorizonEvent>,
        horizonCatalog: List<HorizonFacts.Entry>?,
        horizonConfirmed: List<HorizonEvent>,
        horizonRemoteSeen: Boolean,
        selected: Set<Int>,
        welfareNotes: Map<Int, String>,
        welfareCatalog: List<WelfareCatalog.Option>,
        welfarePresent: Boolean,
        welfareBase: WelfareBase?,
        research: Map<ResearchRecords.Key, ResearchRecords.Policy>,
        experiments: List<JSONObject>,
        videoRules: Map<String, AlbumFolderRule>,
    ): ByteArray {
        val root = JSONObject().put("schema", SCHEMA)
        if (notes.isNotEmpty() || events.isNotEmpty() || horizonCatalog != null || horizonRemoteSeen) {
            val copy = JSONObject().put("notes", JSONArray(HorizonNotes.encode(notes)))
                .put("events", JSONObject(HorizonHistory.encode(events)))
            if (horizonRemoteSeen || horizonConfirmed.isNotEmpty()) {
                require(horizonConfirmed.all { it in events })
                copy.put("confirmed", JSONObject(HorizonHistory.encode(horizonConfirmed)))
                    .put("remoteSeen", horizonRemoteSeen)
            }
            horizonCatalog?.let { items ->
                val catalog = JSONObject().put("schema", 1).put("facts", JSONArray(items.map {
                    JSONObject().put("id", it.id).put("keyword", it.keyword).put("title", it.title)
                        .put("detail", it.detail).put("source", it.source).put("topic", it.topic).apply {
                            it.extraSource?.let { url -> put("extraSource", url) }
                        }
                }))
                HorizonFacts.parse(catalog.toString())
                copy.put("catalog", catalog)
            }
            root.put("horizon", copy)
        }
        if (welfarePresent || selected.isNotEmpty() || welfareNotes.isNotEmpty() || welfareBase != null) {
            val catalogIds = welfareCatalog.map { it.id }.toSet()
            require(welfareCatalog.size == catalogIds.size && catalogIds.containsAll(selected + welfareNotes.keys))
            val welfare = welfareState(selected, welfareNotes).put("catalog", JSONArray(welfareCatalog.map {
                JSONObject().put("id", it.id).put("category", it.category)
                    .put("title", it.title).put("keyword", it.keyword)
            }))
            welfareBase?.let {
                require(it.branch.matches(Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,254}")) &&
                    it.branch.split('/').none { part -> part.isBlank() || part.startsWith('.') || part.endsWith(".lock") } &&
                    !it.branch.contains("..") && !it.branch.endsWith('.'))
                require(it.exists || (it.selected.isEmpty() && it.notes.isEmpty()))
                welfare.put("base", welfareState(it.selected, it.notes))
                    .put("baseExists", it.exists).put("baseBranch", it.branch)
            }
            root.put("welfare", welfare)
        }
        if (research.isNotEmpty()) {
            root.put("research", JSONObject().apply {
                research.forEach { (key, policy) ->
                    put(key.stable, JSONObject().put("id", key.id).put("title", key.title)
                        .put("category", key.category).put("scope", policy.scope.name).apply {
                            policy.state?.let { put("state", it.name) }
                            policy.note?.let { put("note", it) }
                        })
                }
            })
        }
        if (experiments.isNotEmpty()) {
            root.put("experiments", JSONArray(experiments.map { original ->
                val id = original.getString("id")
                val time = original.getString("captured_at")
                require(original.getInt("schema_version") == 1 &&
                    original.getString("kind") == "experiment" && ArchivePath.validId(id))
                Instant.parse(time)
                JSONObject().put("schema_version", 1).put("id", id).put("kind", "experiment")
                    .put("captured_at", time)
                    .put("payload", ExperimentRecord.parse(original.getJSONObject("payload")).payload())
            }))
        }
        if (videoRules.isNotEmpty()) {
            root.put("videoRules", JSONObject().apply {
                videoRules.toSortedMap().forEach { (key, rule) ->
                    require(AlbumFolderKey.of(key.substringBefore('/'), key.substringAfter('/', "")) == key)
                    put(key, rule.name)
                }
            })
        }
        return root.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= MAX_BYTES) { "迁移文件大于 8 MiB" }
        }
    }
}
