package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LegacyDevSettingsExportTest {
    @Test fun exportsOnlyTheExistingInteropSchemaAndNeverUsesAnUnrelatedPreference() {
        val kept=mapOf("dev_sort_recent" to true, "dev_bulk_excluded/example" to setOf("example/tool"),
            "example/tool/build" to "Build", "example/tool/test" to "QA", "example/tool/order" to 3,
            "requirement-draft/example/tool" to "synthetic draft", "feedback-inbox/example/tool" to "synthetic feedback")
        val denied=mapOf("pat" to "fixture-do-not-export","beliefs" to "fixture-do-not-export",
            "dev_bulk_excluded/another" to "fixture-do-not-export", "example/tool/ordering" to "fixture-do-not-export",
            "requirement-draft/example/tool/extra" to "fixture-do-not-export","archive" to listOf("fixture-do-not-export"))
        val result=LegacyDevSettingsExport.encode("Example",kept+denied)
        val raw=result.bytes.toString(Charsets.UTF_8)
        val doc=JSONObject(raw)
        assertEquals(1,doc.getInt("schema_version"))
        assertEquals("Example",doc.getString("account"))
        val entries=doc.getJSONObject("entries")
        assertEquals(kept.keys,entries.keys().asSequence().toSet())
        assertEquals("example/tool",entries.getJSONArray("dev_bulk_excluded/example").getString(0))
        assertEquals("synthetic draft",entries.getString("requirement-draft/example/tool"))
        assertEquals(kept.size,result.count)
        assertFalse(raw.contains("fixture-do-not-export"))
    }

    @Test fun invalidTypeOnAnAllowedKeyFailsBeforeAnyDocumentIsWritten() {
        assertTrue(runCatching { LegacyDevSettingsExport.encode("Example",mapOf("dev_sort_recent" to 99L)) }.isFailure)
    }
}
