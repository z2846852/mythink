package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class MeaningIndexTest {
    @Test fun longBodyKeepsLastPassageAndCacheCannotResurrectRemovedText() {
        val index=MeaningIndex()
        var documents=0
        val encoder:(String)->FloatArray={part->
            if(part!="下雨天"&&!part.startsWith("为这个句子"))documents++
            if(part.contains("湿透")||part.contains("下雨天"))floatArrayOf(1f,0f) else floatArrayOf(0f,1f)
        }
        val chapter="公园".repeat(700)+"湿透"
        val docs=listOf("晴天",chapter)
        fun run(items:List<String>)=index.rank(items,"下雨天",{it},encoder){}
        assertEquals(chapter,run(docs).first())
        val count=documents
        assertEquals(chapter,run(docs).first())
        assertEquals(count,documents)
        assertTrue(run(listOf("晴天")).isEmpty())
        run(docs)
        assertTrue(documents>count)
    }
    @Test fun failureDoesNotBecomeLexicalSearch(){
        val result=runCatching{MeaningIndex().rank(listOf("故宫"),"故宫",{it},{error("offline model failed")}){}}
        assertTrue(result.isFailure)
    }
}
