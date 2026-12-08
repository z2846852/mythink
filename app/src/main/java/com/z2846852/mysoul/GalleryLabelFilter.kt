package com.z2846852.mysoul

import android.app.Activity
import android.graphics.Bitmap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Long-running thumbnail work stays off the UI thread, reusing the batch meal cache. */
internal class GalleryLabelFilter<T>(
    private val host:Activity,
    private val key:(T)->String,
    private val screenshot:(T)->Boolean,
    private val thumbnail:(T)->Bitmap?,
    private val updated:(Progress)->Unit
){
    data class Progress(
        val done:Int=0,val total:Int=0,val cached:Int=0,val scanned:Int=0,val failed:Int=0,val running:Boolean=false,
        val error:String?=null
    )
    private val io=Executors.newSingleThreadExecutor()
    private val cache=GalleryVisualIndex(host)
    private var serial=0
    private var stop=AtomicBoolean()
    private val byLabel=HashMap<Int,MutableSet<String>>()
    var progress=Progress()
        private set
    fun matches(id:Int?):Set<String>? = id?.let { byLabel[it].orEmpty() }
    fun counts():Map<Int,Int> = byLabel.mapValues{it.value.size}

    fun start(items:List<T>) {
        stop.set(true)
        val flag=AtomicBoolean()
        stop=flag
        val request=++serial
        byLabel.clear()
        progress=Progress(total=items.size,running=items.isNotEmpty())
        updated(progress)
        if(items.isEmpty())return
        io.execute {
            var done=0;var cached=0;var scanned=0;var failed=0;var lastSent=0
            val pending=ArrayList<Pair<String,Set<Int>>>()
            fun post(running:Boolean,error:String?=null){
                val report=Progress(done,items.size,cached,scanned,failed,running,error)
                val batch=pending.toList()
                pending.clear();lastSent=done
                host.runOnUiThread{
                    if(request!=serial||host.isDestroyed)return@runOnUiThread
                    batch.forEach{(id,labels)->labels.forEach{byLabel.getOrPut(it){HashSet()}.add(id)}}
                    progress=report
                    updated(report)
                }
            }
            var modelRan=false
            var consecutiveModelFailures=0
            try {
                GalleryVisualIndex.Session().use { model ->
                    for(item in items) {
                        if(flag.get()||host.isDestroyed)break
                        val id=key(item)
                        val saved=cache.read(id)
                        if(saved!=null){
                            cached++
                            pending.add(id to saved.labels)
                        }else{
                            val thumb=runCatching{thumbnail(item)}.getOrNull()
                            val result=if(thumb==null)null else try {
                                model.scan(thumb,screenshot(item)).also{cache.put(id,it);consecutiveModelFailures=0}
                            }catch(_:Exception){
                                consecutiveModelFailures++
                                null
                            }
                            if(result==null)failed++
                            else {scanned++;modelRan=true;pending.add(id to result.labels)}
                        }
                        done++
                        if(consecutiveModelFailures>=3){post(false,"模型连续读取失败，已暂停；可点继续重试");return@execute}
                        if(done-lastSent>=120 || (modelRan && done-lastSent>=10)){
                            post(true);modelRan=false
                        }
                    }
                }
                post(false)
            }catch(_:Exception){post(false,"本地标签索引无法读取，请重试")}
        }
    }
    fun pause(){stop.set(true)}
    fun clear(){
        pause();serial++
        byLabel.clear()
        progress=Progress()
        updated(progress)
    }
    fun close(){pause();serial++;io.execute{cache.close()};io.shutdown()}
}
