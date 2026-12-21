package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TodoMigrationExportTest {
    private val sample = "d13abe82-775c-4bd2-8c40-175906f49b6b"
    private fun export(
        notes: List<HorizonNote> = emptyList(),
        events: List<HorizonEvent> = emptyList(),
        horizonCatalog: List<HorizonFacts.Entry>? = null,
        horizonConfirmed: List<HorizonEvent> = emptyList(),
        horizonRemoteSeen: Boolean = false,
        welfarePresent: Boolean = false,
        welfareBase: TodoMigrationExport.WelfareBase? = null,
        selected: Set<Int> = emptySet(),
        welfare: Map<Int, String> = emptyMap(),
        research: Map<ResearchRecords.Key, ResearchRecords.Policy> = emptyMap(),
        experiments: List<JSONObject> = emptyList(),
        rules: Map<String, AlbumFolderRule> = emptyMap(),
    ) = JSONObject(TodoMigrationExport.bytes(notes, events, horizonCatalog, horizonConfirmed, horizonRemoteSeen, selected, welfare,
        listOf(WelfareCatalog.Option(2, "自定义分类", "本机目录里的名字", "本机")), welfarePresent, welfareBase,
        research, experiments, rules)
        .toString(Charsets.UTF_8))

    @Test fun emptyLocalStateIsAValidNoOpCopy() {
        val result = export()
        assertEquals("mythink-to-mytodo/v1", result.getString("schema"))
        assertEquals(setOf("schema"), result.keys().asSequence().toSet())
    }

    @Test fun exportUsesWireTypesAndDropsUnrelatedKeys() {
        val exp = ExperimentRecord(2, "样例", "样例", "PLAN", "结论由数据决定",
            "", "", "", "", "").payload().put("secret", "must-not-copy")
        val record = JSONObject().put("schema_version", 1).put("id", sample)
            .put("captured_at", "2026-01-01T00:00:00Z").put("kind", "experiment")
            .put("pat", "must-not-copy").put("payload", exp)
        val out = export(
            notes = listOf(HorizonNote("note", HorizonKind.TRIAL, "下一步", "中文备忘")),
            events = listOf(HorizonEvent(sample, "card", HorizonReaction.PLAN, 0)),
            horizonCatalog = HorizonFacts.entries,
            selected = setOf(2), welfare = mapOf(2 to "备忘"),
            research = mapOf(ResearchRecords.Key(2, "样例", "样例") to
                ResearchRecords.Policy(ResearchRecords.State.WANT)),
            experiments = listOf(record),
            rules = mapOf("external_primary/DCIM/Camera" to AlbumFolderRule.Block),
        )
        assertEquals(setOf("schema", "horizon", "welfare", "research", "experiments", "videoRules"),
            out.keys().asSequence().toSet())
        assertFalse(out.toString().contains("must-not-copy"))
        assertEquals("Block", out.getJSONObject("videoRules").getString("external_primary/DCIM/Camera"))
        assertEquals("中文备忘", HorizonNotes.decode(out.getJSONObject("horizon").getJSONArray("notes").toString()).single().detail)
        assertEquals(HorizonReaction.PLAN, HorizonHistory.decode(out.getJSONObject("horizon").getJSONObject("events").toString()).single().value)
        assertEquals(HorizonFacts.entries, HorizonFacts.parse(out.getJSONObject("horizon").getJSONObject("catalog").toString()))
        assertEquals("本机目录里的名字", out.getJSONObject("welfare").getJSONArray("catalog").getJSONObject(0).getString("title"))
    }

    @Test fun clearingLastWelfareItemStaysAnExplicitEmptySelection() {
        val payload = export(welfarePresent=true, welfareBase=TodoMigrationExport.WelfareBase(
            "master", true, setOf(2), mapOf(2 to "上次确认的备注")))
        val welfare = payload.getJSONObject("welfare")
        assertEquals(0, welfare.getJSONArray("selected").length())
        assertEquals(2, welfare.getJSONObject("base").getJSONArray("selected").getInt(0))
        assertEquals("上次确认的备注", welfare.getJSONObject("base").getJSONObject("notes").getString("2"))
        assertTrue(welfare.getBoolean("baseExists"))
        assertEquals("master", welfare.getString("baseBranch"))
    }

    @Test fun horizonPreservesPreviouslySeenRemoteEvenWhenEmpty() {
        val horizon = export(horizonRemoteSeen=true).getJSONObject("horizon")
        assertTrue(horizon.getBoolean("remoteSeen"))
        assertTrue(HorizonHistory.decode(horizon.getJSONObject("confirmed").toString()).isEmpty())
    }

    @Test fun malformedOrAbsoluteFolderKeysDoNotLeaveSource() {
        assertThrows(IllegalArgumentException::class.java) {
            export(rules = mapOf("/sdcard/video" to AlbumFolderRule.Always))
        }
    }
}
