package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CognitionEvidenceDocumentTest {
    private val raw="""{"schema_version":2,"version":2,"coverage":{"method":"test"},
      "evidence":[{"id":"a","book":"杂记.txt","revision":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "line_start":1,"line_end":2,"kind":"self_report","observation":"Synthetic",
        "time":{"recorded":null,"event":"one day"}}],
      "models":[{"id":"b","title":"Synthetic","status":"hypothesis","observations":["Test"],
        "support":["a"],"counterevidence":[],"hypotheses":[],
        "evolution":[{"event":"later","claim":"Maybe","evidence":["a"]}]}]}"""
    @Test fun readsEvidenceGroupsWithNullableRecordedDate(){
        val d=CognitionEvidenceDocument.parse(raw)
        assertEquals(listOf("a"),d.models.single().support)
        assertEquals(listOf("a"),d.models.single().evolution.single().evidence)
        assertNull(d.evidence.getValue("a").recorded)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsDanglingEvidence(){
        CognitionEvidenceDocument.parse(raw.replace("\"support\":[\"a\"]","\"support\":[\"z\"]"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnexpectedBook(){
        CognitionEvidenceDocument.parse(raw.replace("杂记.txt","other.txt"))
    }
}
