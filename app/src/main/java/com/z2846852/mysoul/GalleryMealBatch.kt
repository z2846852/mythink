package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal class GalleryMealBatch(
    private val host:Activity,
    private val meals:GalleryMeals,
    private val thumbnail:(Photo,Int)->Bitmap?,
    private val preview:(Photo)->Unit
){
    data class Photo(val key:String,val uri:Uri,val date:LocalDate,val time:Long,val screenshot:Boolean)
    private val work=Executors.newSingleThreadExecutor()
    private val thumbs=java.util.concurrent.ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,
        java.util.concurrent.ArrayBlockingQueue<Runnable>(96),java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
    private val tags=GalleryModelTags(host)
    private data class Scan(val score:Float,val tags:Set<Int>)
    private val cache=object:SQLiteOpenHelper(host.applicationContext,"gallery-image-labels-17.0.9.db",null,1){
        override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE scores(key TEXT PRIMARY KEY, score REAL NOT NULL, labels TEXT NOT NULL)")}
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int)=Unit
    }
    private fun dp(x:Int)=(x*host.resources.displayMetrics.density).toInt()
    private fun label(s:String)=TextView(host).apply{text=s;setPadding(dp(6),dp(5),dp(6),dp(5))}
    private fun button(s:String,action:()->Unit)=Button(host).apply{text=s;setOnClickListener{action()}}
    fun close(){thumbs.shutdownNow();work.execute{cache.close()};work.shutdown()}
    fun open(items:List<Photo>,tagMode:Boolean=false){
        if(!tagMode&&meals.hasBatch()){
            AlertDialog.Builder(host).setTitle("有未完成的批量上传")
                .setMessage("继续会从上次停下的位置重试，不会重传已完成的照片。")
                .setNegativeButton("稍后",null).setPositiveButton("继续"){_,_->meals.submitBatch(emptyList())}.show()
            return
        }
        if(items.isEmpty()){
            Toast.makeText(host,"没有带日期的照片，请检查相册权限",Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(host).setTitle(if(tagMode)"标签找图 · 本机筛选" else "批量找餐照 · 本机筛选")
            .setItems(arrayOf("最近 30 天","最近 90 天","整个相册")){_,i->
                val since=when(i){0->LocalDate.now().minusDays(29);1->LocalDate.now().minusDays(89);else->null}
                browse(items.filter{since==null||it.date>=since},tagMode)
            }.setNegativeButton("取消",null).show()
    }
    private fun browse(input:List<Photo>,tagMode:Boolean){
        val items=input.sortedWith(compareByDescending<Photo>{it.date}.thenByDescending{it.time})
        val panel=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(SoulColors.bg);setPadding(dp(7),dp(7),dp(7),dp(7))}
        val title=label(if(tagMode)"标签找图" else "批量找餐照").apply{textSize=19f}
        val status=label("正在读取本机索引…")
        panel.addView(title);panel.addView(status)
        val progress=ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply{max=maxOf(1,items.size)}
        panel.addView(progress,LinearLayout.LayoutParams(-1,dp(14)))
        val toolbar=LinearLayout(host)
        panel.addView(toolbar)
        val grid=GridView(host).apply{numColumns=3;verticalSpacing=dp(5);horizontalSpacing=dp(5);stretchMode=GridView.STRETCH_COLUMN_WIDTH}
        panel.addView(grid,LinearLayout.LayoutParams(-1,0,1f))
        val footer=LinearLayout(host);panel.addView(footer)
        val dialog=Dialog(host,android.R.style.Theme_Material_NoActionBar).apply{setContentView(panel)}
        val jpegCache=object:android.util.LruCache<String,Bitmap>(12*1024*1024){
            override fun sizeOf(key:String,value:Bitmap)=value.byteCount
        }
        val selected=linkedSetOf<String>()
        val scores=linkedMapOf<String,Scan>()
        val itemByKey=items.associateBy{it.key}
        val tagCounts=mutableMapOf<Int,Int>()
        val scanPause=java.util.concurrent.atomic.AtomicBoolean()
        var activeTag:Int?=null
        var candidateCount=0
        val cancelled=java.util.concurrent.atomic.AtomicBoolean()
        var candidatesOnly=!tagMode
        var running=false
        var shown=emptyList<Photo>()
        var nextIndex=0
        var failed=0
        lateinit var upload:Button
        lateinit var mode:Button
        lateinit var scan:Button
        lateinit var tagsButton:Button
        val adapter=object:BaseAdapter(){
            override fun getCount()=shown.size
            override fun getItem(position:Int)=shown[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup?):View{
                val tile=convertView as? FrameLayout ?: FrameLayout(host).apply{
                    layoutParams=AbsListView.LayoutParams(-1,dp(120))
                    addView(ImageView(host).apply{scaleType=ImageView.ScaleType.CENTER_CROP;setBackgroundColor(SoulColors.panel)},FrameLayout.LayoutParams(-1,-1))
                    addView(TextView(host).apply{textSize=12f;setTextColor(android.graphics.Color.WHITE);setBackgroundColor(0xcc182131.toInt());setPadding(dp(3),dp(3),dp(3),dp(3))},FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM))
                }
                val p=shown[position]
                val img=tile.getChildAt(0) as ImageView
                val cap=tile.getChildAt(1) as TextView
                img.tag=p.key
                val chosen=p.key in selected
                val state=if(chosen)"已选" else "未选"
                cap.text=(if(chosen)"✓ " else "○ ")+p.date.toString().drop(5)
                cap.setBackgroundColor(if(chosen)0xff23664c.toInt() else 0xcc182131.toInt())
                tile.contentDescription=p.date.toString()+"，"+state
                img.setImageBitmap(jpegCache.get(p.key))
                if(img.drawable==null)thumbs.execute{
                    if(cancelled.get())return@execute
                    val b=runCatching{thumbnail(p,dp(150))}.getOrNull()
                    if(b!=null){jpegCache.put(p.key,b);host.runOnUiThread{if(dialog.isShowing&&img.tag==p.key)img.setImageBitmap(b)}}
                }
                return tile
            }
        }
        grid.adapter=adapter
        fun redraw(gridChanged:Boolean=true){
            if(gridChanged){
                val filterTag=activeTag
                shown=if(filterTag!=null)scores.asSequence().filter{filterTag in it.value.tags}.mapNotNull{itemByKey[it.key]}.toList()
                    else if(candidatesOnly)(scores.asSequence().filter{it.value.score>=GalleryMealCandidates.THRESHOLD}.map{it.key}+selected.asSequence())
                        .distinct().mapNotNull{itemByKey[it]}.toList() else items
                adapter.notifyDataSetChanged()
            }
            status.text="已检查 "+nextIndex+"/"+items.size+" · 候选 "+candidateCount+" · 已选 "+selected.size+
                (if(failed>0)" · 未读 "+failed else "")+(if(running)" · 本机筛选中" else "")
            upload.text="上传 "+selected.size+" 张"
            upload.isEnabled=selected.isNotEmpty()
            progress.progress=nextIndex
            scan.isEnabled=running||nextIndex<items.size
            scan.text=if(running)"暂停扫描" else if(nextIndex==0)"开始筛选" else "继续筛选"
            tagsButton.text=activeTag?.let{tags.caption(it)} ?: "标签"
            mode.text=if(candidatesOnly)"看全部" else "只看候选"
        }
        fun applyScores(found:Map<String,Scan>){
            for((key,value) in found)if(scores.put(key,value)==null){
                if(value.score>=GalleryMealCandidates.THRESHOLD)candidateCount++
                for(id in value.tags)tagCounts[id]=(tagCounts[id]?:0)+1
            }
        }
        fun scanNext(){
            if(running||nextIndex>=items.size)return
            running=true;scanPause.set(false)
            val first=nextIndex
            val end=minOf(items.size,first+200)
            redraw(false)
            work.execute {
                val result=runCatching {
                    val db=cache.writableDatabase
                    val labeler=ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.42f).build())
                    val result=linkedMapOf<String,Scan>()
                    val partial=linkedMapOf<String,Scan>()
                    var errors=0
                    try {
                        for(i in first until end){
                            if(cancelled.get()||scanPause.get())break
                            val p=items[i]
                            val saved=db.rawQuery("SELECT score,labels FROM scores WHERE key=?",arrayOf(p.key)).use{q->
                                if(q.moveToFirst())Scan(q.getFloat(0),q.getString(1).split(',').mapNotNull(String::toIntOrNull).toSet()) else null
                            }
                            val guess=saved ?: runCatching {
                                val bitmap=thumbnail(p,224) ?: error("照片不可读取")
                                val guesses=Tasks.await(labeler.process(InputImage.fromBitmap(bitmap,0)),12,TimeUnit.SECONDS)
                                Scan(GalleryMealCandidates.score(guesses.map{it.text to it.confidence},p.screenshot),
                                    guesses.map{it.index}.toSet())
                            }.getOrElse{errors++;Scan(-1f,emptySet())}
                            if(saved==null&&guess.score>=0f)db.execSQL("INSERT OR REPLACE INTO scores VALUES(?,?,?)",arrayOf(p.key,guess.score,guess.tags.joinToString(",")))
                            result[p.key]=guess
                            partial[p.key]=guess
                            if((i-first+1)%10==0 && !cancelled.get()){
                                val progress=i+1
                                val update=LinkedHashMap(partial)
                                partial.clear()
                                host.runOnUiThread{if(dialog.isShowing){applyScores(update);nextIndex=progress;redraw()}}
                            }
                        }
                    } finally {labeler.close()}
                    result to errors
                }
                host.runOnUiThread {
                    if(!dialog.isShowing)return@runOnUiThread
                    running=false
                    result.onSuccess{(found,errors)->
                        applyScores(found);failed+=errors;nextIndex=first+found.size
                        redraw()
                        if(!scanPause.get()&&found.isNotEmpty()&&nextIndex<items.size)grid.post{if(dialog.isShowing&&!scanPause.get())scanNext()}
                    }
                        .onFailure{nextIndex=first;redraw();status.append(" · 模型未能运行，可切到全部手选")}
                }
            }
        }
        fun addRow(row:LinearLayout,b:Button){row.addView(b,LinearLayout.LayoutParams(0,dp(46),1f))}
        mode=button("看全部"){activeTag=null;candidatesOnly=!candidatesOnly;redraw()}
        addRow(toolbar,mode)
        tagsButton=button("标签"){tags.open(tagCounts){id->activeTag=id;redraw();grid.setSelection(0)}}
        tagsButton.maxLines=1
        addRow(toolbar,tagsButton)
        addRow(toolbar,button("全选所见"){
            val remaining=(500-selected.size).coerceAtLeast(0)
            selected.addAll(shown.asSequence().map{it.key}.filter{it !in selected}.take(remaining).toList())
            redraw()
        })
        addRow(toolbar,button("清空选择"){selected.clear();redraw()})
        scan=button("开始筛选"){if(running){scanPause.set(true);status.append(" · 正在暂停")}else scanNext()};addRow(footer,scan)
        addRow(footer,button("关闭"){dialog.dismiss()})
        upload=button("上传 0 张"){
            val chosen=items.filter{it.key in selected}
            if(chosen.isEmpty())return@button
            AlertDialog.Builder(host).setTitle("上传 "+chosen.size+" 张餐照？")
                .setMessage("按照片日期和时间归档，餐次按时间推定。只上传勾选的压缩图到私有 MyHealthData。")
                .setNegativeButton("返回",null).setPositiveButton("上传"){_,_->
                    if(meals.submitBatch(chosen))dialog.dismiss()
                }.show()
        };addRow(footer,upload)
        grid.setOnItemClickListener{_,_,i,_->
            val key=shown.getOrNull(i)?.key?:return@setOnItemClickListener
            if(key in selected)selected.remove(key)
            else if(selected.size<500)selected.add(key)
            else Toast.makeText(host,"每批最多 500 张",Toast.LENGTH_SHORT).show()
            redraw(false);adapter.notifyDataSetChanged()
        }
        grid.setOnItemLongClickListener{_,_,i,_->shown.getOrNull(i)?.let{preview(it);true}?:false}
        dialog.setOnDismissListener{cancelled.set(true);jpegCache.evictAll()}
        dialog.show();dialog.window?.setLayout(-1,-1)
        redraw();scanNext();if(tagMode)tagsButton.performClick()
    }
}
