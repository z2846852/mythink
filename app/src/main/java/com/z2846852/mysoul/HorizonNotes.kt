package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

internal enum class HorizonKind(val label:String,val description:String,val prompt:String){
    FACT("外部事实","用可查证的新事实打破旧判断，也可记录已有但没看见的资源。","来源、日期，以及它挑战了什么判断"),
    TRIAL("还没做过","把盲区变成能试一次的新行动，不把建议当成待办。","最小的一步，以及用什么结果判断值不值得继续"),
    SCENARIO("可能发生","先记决策和假设，之后拿真实结果复盘。","什么条件下可能发生、观察什么、何时回看")
}

internal data class HorizonNote(val id:String,val kind:HorizonKind,val title:String,val detail:String)

internal object HorizonNotes{
    fun encode(notes:List<HorizonNote>):String=JSONArray().apply{
        notes.forEach{n->put(JSONObject().put("id",n.id).put("kind",n.kind.name)
            .put("title",n.title).put("detail",n.detail))}
    }.toString()

    fun decode(raw:String):List<HorizonNote>{
        val arr=JSONArray(raw)
        return (0 until arr.length()).map{i->
            val row=arr.getJSONObject(i)
            HorizonNote(row.getString("id"),HorizonKind.valueOf(row.getString("kind")),
                row.getString("title"),row.getString("detail"))
        }.also{notes->require(notes.map{it.id}.distinct().size==notes.size)}
    }

    fun upsert(old:List<HorizonNote>,note:HorizonNote):List<HorizonNote>{
        require(note.id.isNotBlank()&&note.title.isNotBlank()&&note.detail.isNotBlank())
        return if(old.any{it.id==note.id})old.map{if(it.id==note.id)note else it} else listOf(note)+old
    }
}
