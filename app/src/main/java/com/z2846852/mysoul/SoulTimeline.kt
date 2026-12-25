package com.z2846852.mysoul

import java.time.LocalDate

/** Read-only date index. Chronology is not proof that a planned item happened. */
internal object SoulTimeline {
    data class Item(val date:LocalDate?,val kind:String,val title:String,val detail:String,val open:()->Unit)
    data class Day(val date:LocalDate?,val records:List<Item>,val continued:Boolean)
    data class Page(val index:Int,val pages:Int,val records:Int,val days:Int,val groups:List<Day>)

    fun exactDate(scope:String):LocalDate? =
        if(scope.length==10 && scope[4]=='-' && scope[7]=='-') runCatching{LocalDate.parse(scope)}.getOrNull() else null

    fun group(items:List<Item>,scope:String,kind:String,today:LocalDate):List<Map.Entry<LocalDate?,List<Item>>> {
        val year=scope.removeSuffix(" 年").toIntOrNull()
        val exact=exactDate(scope)
        return items.asSequence().filter{kind=="全部"||it.kind==kind}.filter{item->
            when(scope){
                "全部日期"->true
                "无日期"->item.date==null
                "那年今日"->item.date?.let{it.year<today.year&&it.month==today.month&&it.dayOfMonth==today.dayOfMonth}==true
                else->if(exact!=null)item.date==exact else year!=null&&item.date?.year==year
            }
        }.groupBy{it.date}.entries.sortedWith(compareByDescending<Map.Entry<LocalDate?,List<Item>>>{it.key!=null}.thenByDescending{it.key})
    }

    /** Cap native rows, not dates: a busy day can't inflate hundreds of Android Views. */
    fun page(items:List<Item>,scope:String,kind:String,today:LocalDate,requested:Int,size:Int=24):Page{
        require(size>0)
        val all=group(items,scope,kind,today)
        val count=all.sumOf{it.value.size}
        val pages=if(count==0)1 else (count-1)/size+1
        val index=requested.coerceIn(0,pages-1)
        val offset=index*size
        var consumed=0
        val visible=mutableListOf<Day>()
        for((day,values) in all){
            val start=(offset-consumed).coerceAtLeast(0)
            if(start<values.size){
                val end=minOf(values.size.toLong(),offset.toLong()+size-consumed).toInt()
                if(end>start) visible+=Day(day,values.subList(start,end),start>0)
            }
            consumed+=values.size
            if(consumed.toLong()>=offset.toLong()+size)break
        }
        return Page(index,pages,count,all.size,visible)
    }
}
