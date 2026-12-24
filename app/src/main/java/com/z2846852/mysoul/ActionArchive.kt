package com.z2846852.mysoul

import java.util.UUID

internal data class ActionArchivePage(val catalog:List<String>,val end:Int,val rows:List<Pair<Long,String>>)
internal object ActionArchive {
    const val SIZE=12
    private fun valid(name:String)=name.endsWith(".json") &&
        runCatching{UUID.fromString(name.removeSuffix(".json")).toString()+".json"==name}.getOrDefault(false)
    fun index(names:List<String>):List<String>{
        require(names.all(::valid)&&names.distinct().size==names.size)
        return names.sorted()
    }
    fun page(catalog:List<String>,offset:Int,read:(String)->Pair<Long,String>):ActionArchivePage{
        require(offset in 0..catalog.size)
        val end=minOf(catalog.size,offset+SIZE)
        val rows=catalog.subList(offset,end).map{require(valid(it));read(it)}
        return ActionArchivePage(catalog,end,rows)
    }
}
