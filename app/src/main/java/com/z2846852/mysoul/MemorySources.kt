package com.z2846852.mysoul

import android.app.Activity
import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject

internal object MemorySources {
    data class Row(val source:String,val heading:String,val text:String,val day:LocalDate?=null,val key:String?=null)

    fun graph(host:Activity,emit:(Row)->Unit){
        val raw=AtlasJournal(host.applicationContext,"").cached()?:return
        val nodes=JSONObject(raw).getJSONArray("nodes")
        for(i in 0 until nodes.length()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val n=nodes.getJSONObject(i)
            if(n.optString("lifeFacet")=="财务")continue
            val title=n.optString("title")
            val main=listOf(n.optString("status"),n.optString("summary"),n.optString("basis")).filter{it.isNotBlank()}.joinToString("\n")
            if(main.isNotBlank())emit(Row("图谱快照",title,main))
            val refs=n.optJSONArray("sources")?:continue
            for(j in 0 until refs.length()){
                val r=refs.optJSONObject(j)?:continue
                val quote=r.optString("quote")
                val date=r.optString("date").take(10)
                val day=if(quote.isBlank())null else runCatching{LocalDate.parse(date)}.getOrNull()
                emit(Row("图谱来源",title+" · "+date,listOf(quote,r.optString("label"),r.optString("locator")).joinToString("\n"),day))
            }
        }
    }

    fun ledger(store:DiaryStore,emit:(Row)->Unit){
        for(e in FinanceLedger.read(store.read("杂记")?.draft.orEmpty())){
            emit(Row("账本",e.date.toString()+" · "+e.kind.label,
                listOf(e.account,e.to,e.note,FinanceLedger.money(e.fen)).filter{it.isNotBlank()}.joinToString(" · ")+"\n"+FinanceLedger.encode(e),
                e.date.takeIf{e.kind==FinanceLedger.Kind.SUB}))
        }
    }

    fun photos(host:Activity,emit:(Row)->Unit){
        val marks=GalleryJournal(host).use{it.marks()}
        val labels=HashMap<String,String>()
        val names=GalleryModelTags(host)
        val captions=HashMap<Int,String>()
        GalleryVisualIndex(host).use{db->
            db.readableDatabase.rawQuery("SELECT key,labels FROM scores",null).use{c->
                while(c.moveToNext()){
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    labels[c.getString(0)]=c.getString(1).split(',').mapNotNull{it.toIntOrNull()}
                        .joinToString(" "){id->captions.getOrPut(id){names.caption(id).orEmpty()}}
                }
            }
        }
        val notes=host.getSharedPreferences("photo_manual_notes_v1",0)
        val modern=Build.VERSION.SDK_INT>=29
        val fields=mutableListOf("_id","_display_name","bucket_display_name","datetaken","date_added","date_modified","_size")
        if(modern)fields.add("volume_name")
        val collection=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val zone=ZoneId.systemDefault()
        checkNotNull(host.contentResolver.query(collection,fields.toTypedArray(),null,null,"date_added DESC")).use{c->
            while(c.moveToNext()){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val volume=if(modern)c.getString(7) else null
                val base=if(volume.isNullOrBlank())collection else MediaStore.Images.Media.getContentUri(volume)
                val uri=ContentUris.withAppendedId(base,c.getLong(0))
                val key=MediaObservation(uri.toString(),c.getLong(4),c.getLong(5),if(c.isNull(6))-1L else c.getLong(6)).key()
                val mark=marks[key]
                if(mark!=null&&!GalleryActions.active(mark))continue
                val date=GalleryTimeline.date(c.getLong(3),c.getLong(4),zone)
                val info=listOfNotNull(c.getString(2),notes.getString(key,null),mark?.tags?.joinToString(" "),labels[key])
                emit(Row("手机照片",date+" · "+c.getString(1),info.joinToString(" "),key=key))
            }
        }
    }
}
