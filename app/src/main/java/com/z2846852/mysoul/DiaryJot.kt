package com.z2846852.mysoul

import java.time.LocalDate
import org.json.JSONObject

internal data class DiaryJot(val id:String,val date:LocalDate,val created:Long,val text:String,
    val filed:Boolean=false,val synced:Boolean=false){
    fun json()=JSONObject().put("id",id).put("date",date.toString()).put("created",created)
        .put("text",text).put("filed",filed).put("synced",synced)
    companion object{
        const val MAX_CHARS=20_000
        fun fromJson(j:JSONObject)=DiaryJot(j.getString("id"),LocalDate.parse(j.getString("date")),
            j.getLong("created"),j.getString("text"),j.optBoolean("filed"),j.optBoolean("synced"))
    }
}
internal object DiaryJotInbox{
    const val INTRO="# 碎碎念\n\n按 README 整理；原话保留。\n"
    private const val UUID="[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"
    private val idPattern=Regex(UUID)
    private val heading=Regex("(?m)^【碎碎念｜[0-9]{4}-[0-9]{2}-[0-9]{2}｜("+UUID+")｜(?:待整理|已归档|旧版已归档)】\\r?$")
    private val reserved=Regex("""(?m)^(\\*)(?=【碎碎念(?:｜|结束｜))""")
    fun append(old:String,jots:List<DiaryJot>):String{
        val seen=heading.findAll(old).map{it.groupValues[1]}.toMutableSet()
        val new=jots.filter{require(idPattern.matches(it.id));seen.add(it.id)}
        if(new.isEmpty())return old
        return buildString{
            append(if(old.isEmpty())INTRO else old)
            if(last()!='\n')append('\n')
            for(j in new){
                val status=if(j.filed)"旧版已归档" else "待整理"
                append("\n【碎碎念｜${j.date}｜${j.id}｜${status}】\n")
                append(reserved.replace(j.text){it.value+"\\"})
                append("\n【碎碎念结束｜${j.id}】\n")
            }
        }
    }
}
