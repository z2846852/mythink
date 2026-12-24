package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test

class HorizonNotesTest{
    @Test fun preservesThreeKindsAndText(){
        val notes=HorizonKind.entries.map{HorizonNote(it.name,it,"标题 ${it.label}","来源\n原文「引号」")}
        assertEquals(notes,HorizonNotes.decode(HorizonNotes.encode(notes)))
    }

    @Test fun knownAndTriedAreIndependent(){
        listOf(HorizonMarks(),HorizonMarks(known=true),HorizonMarks(tried=true),HorizonMarks(true,true)).forEach{
            assertEquals(it,HorizonMarks.decode(it.encode()))
        }
    }

    @Test fun emptyCatalogDoesNotSeedExamples(){
        assertEquals(emptyList<HorizonFacts.Entry>(),HorizonFacts.parse("{\"schema\":1,\"facts\":[]}"))
    }

    @Test fun addingAndEditingDoNotDuplicateAnEntry(){
        val fact=HorizonNote("1",HorizonKind.FACT,"事实","原出处")
        val trial=HorizonNote("2",HorizonKind.TRIAL,"尝试","一步")
        val edited=fact.copy(detail="新出处")
        val both=HorizonNotes.upsert(listOf(fact),trial)
        assertEquals(listOf(trial,edited),HorizonNotes.upsert(both,edited))
    }
}
