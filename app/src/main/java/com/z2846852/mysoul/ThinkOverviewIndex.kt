package com.z2846852.mysoul

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** An overview index is read-only; dates are actual recorded source dates, never guessed from update time. */
internal object ThinkOverviewIndex {
    data class Node(val id:String,val title:String,val category:Int)
    data class Graph(val days:Map<LocalDate,List<Node>>,val undated:Int,val total:Int)
    fun graph(raw:String):Graph {
        val nodes=JSONObject(raw).getJSONArray("nodes")
        val days=linkedMapOf<LocalDate,MutableList<Node>>()
        var undated=0;val seen=mutableSetOf<String>()
        for(i in 0 until nodes.length()){
            val row=nodes.getJSONObject(i);val id=row.getString("id")
            if(!seen.add(id))continue
            val category=when(row.optString("kind")){
                "RECORD"->0
                "TOPIC"->1
                "BLIND_SPOT","COCOON"->2
                else->3
            }
            val node=Node(id,row.optString("title",id),category)
            val dates=linkedSetOf<LocalDate>()
            fun add(value:String){runCatching{LocalDate.parse(value)}.getOrNull()?.let{dates.add(it)}}
            add(row.optString("lifeDate"));add(row.optString("date"))
            val refs=row.optJSONArray("sources")
            if(refs!=null)for(j in 0 until refs.length())refs.optJSONObject(j)?.let{add(it.optString("date"))}
            if(dates.isEmpty())undated++ else dates.forEach{days.getOrPut(it){mutableListOf()}.add(node)}
        }
        return Graph(days,undated,seen.size)
    }
    data class Photos(val days:Map<LocalDate,IntArray>,val unknown:Int,val full:Boolean)
    fun photos(context:Context):Photos? {
        fun granted(permission:String)=context.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED
        val legacy=Build.VERSION.SDK_INT<33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val partial=Build.VERSION.SDK_INT>=34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val images=Build.VERSION.SDK_INT>=33 && granted(Manifest.permission.READ_MEDIA_IMAGES)
        val videos=Build.VERSION.SDK_INT>=33 && granted(Manifest.permission.READ_MEDIA_VIDEO)
        if(!legacy&&!partial&&!images&&!videos)return null
        val marks=GalleryJournal(context).use{it.marks()}
        val counts=linkedMapOf<LocalDate,IntArray>();var unknown=0
        val zone=ZoneId.systemDefault()
        for(video in listOf(false,true)){
            if(!legacy&&!partial&&!(if(video)videos else images))continue
            val collection=if(Build.VERSION.SDK_INT>=29){
                if(video)MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            }else if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection=mutableListOf("_id","_display_name","bucket_display_name","datetaken","date_added","date_modified","_size")
            if(Build.VERSION.SDK_INT>=29){projection.add("volume_name");projection.add("relative_path")}
            context.contentResolver.query(collection,projection.toTypedArray(),null,null,null)?.use{c->
                while(c.moveToNext()){
                    val volume=if(Build.VERSION.SDK_INT>=29)c.getString(7)else null
                    val source=if(Build.VERSION.SDK_INT>=29&&!volume.isNullOrBlank()){
                        if(video)MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
                    }else collection
                    val uri=ContentUris.withAppendedId(source,c.getLong(0))
                    val taken=c.getLong(3);val added=c.getLong(4)
                    val key=MediaObservation(uri.toString(),added,c.getLong(5),if(c.isNull(6))-1L else c.getLong(6)).key()
                    if(!GalleryActions.active(marks[key]?:GalleryMark()))continue
                    val date=GalleryTimeline.date(taken,added,zone)
                    val day=runCatching{LocalDate.parse(date)}.getOrNull()
                    if(day==null){unknown++;continue}
                    val relative=if(Build.VERSION.SDK_INT>=29)c.getString(8).orEmpty()else ""
                    val kind=GalleryTimeline.kind(video,c.getString(2).orEmpty(),relative,c.getString(1).orEmpty(),taken)
                    counts.getOrPut(day){IntArray(4)}[kind.ordinal]++
                }
            }?:error("MediaStore query failed")
        }
        return Photos(counts,unknown,legacy||(images&&videos))
    }
}
