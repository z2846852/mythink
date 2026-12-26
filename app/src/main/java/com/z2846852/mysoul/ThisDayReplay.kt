package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.util.concurrent.Executor

internal object ThisDayReplay {
    private sealed interface Frame {
        val date:LocalDate
        data class Diary(override val date:LocalDate,val entry:DiaryIndex.Entry):Frame
        data class Memory(override val date:LocalDate,val row:MemorySources.Row):Frame
        data class Photo(override val date:LocalDate,val picture:DiaryPhotoGallery.Photo):Frame
    }

    fun open(activity:Activity,worker:Executor,store:DiaryStore,gallery:DiaryPhotoGallery,
             requestPhotos:(()->Unit)->Unit,openDiary:(DiaryIndex.Entry)->Unit,openPhotos:(LocalDate)->Unit){
        val today=LocalDate.now()
        fun show(rows:List<Frame>,i:Int,play:Boolean)=detailView(activity,worker,gallery,openDiary,openPhotos,rows,i,play,today)
        val feed=RecallFeed<Frame>(activity,"today","那年今日",kind={f->when(f){
            is Frame.Diary->"日记"
            is Frame.Photo->"照片"
            is Frame.Memory->f.row.source
        }},describe={f->
            val date=f.date.toString()
            when(f){
                is Frame.Diary->RecallFeed.Row(date+"   ·   "+f.entry.book,f.entry.title,f.entry.body.trim().take(440))
                is Frame.Photo->RecallFeed.Row(date+"   ·   照片","","",f.picture.uri)
                is Frame.Memory->if(f.row.source=="账本")RecallFeed.Row(date+"   ·   账本","一笔出账","点开查看金额和明细")
                    else RecallFeed.Row(date+"   ·   "+f.row.source,f.row.heading.substringBeforeLast(" · "),f.row.text.take(440))
            }
        }){rows,i->when(val f=rows[i]){
            is Frame.Diary->openDiary(f.entry)
            is Frame.Photo->show(rows,i,false)
            is Frame.Memory->android.app.AlertDialog.Builder(activity).setTitle(f.row.heading)
                .setMessage(f.row.text).setPositiveButton("关闭",null).show()
        }}
        val info=feed.message("")
        var scan=0
        lateinit var refresh:()->Unit
        val year=feed.extra("年份"){feed.jumpBy{it.date.year.toString()+" 年"}}.apply{visibility=View.GONE}
        val play=feed.extra("播放"){feed.fromTop{show(it,0,true)}}.apply{visibility=View.GONE}
        val allow=feed.extra("授权照片"){requestPhotos{refresh()}}
        refresh=load@{
            if(!feed.showing)return@load
            val request=++scan
            info.text="正在整理往年同一天的记录…";info.visibility=View.VISIBLE
            allow.visibility=View.GONE
            worker.execute{
                val journals=runCatching{
                    DiaryIndex.onThisDay(DiaryIndex.entries(store.books().associate{it.name to it.draft}),today)
                        .mapNotNull{e->e.date?.let{day->Frame.Diary(day,e)}}
                        .filter{it.entry.body.isNotBlank()}.groupBy{it.date}
                }
                val photos=runCatching{
                    if(!gallery.hasAccess())emptyMap()
                    else {
                        val marks=GalleryJournal(activity).use{it.marks()}
                        ThisDayReplayPlan.photoDates(today).associateWith{day->
                            gallery.memories(day,marks).map{Frame.Photo(day,it)}
                        }
                    }
                }
                val extra=mutableListOf<Frame.Memory>()
                fun add(row:MemorySources.Row){
                    val day=row.day?:return
                    if(day.year<today.year&&day.month==today.month&&day.dayOfMonth==today.dayOfMonth)
                        extra.add(Frame.Memory(day,row))
                }
                val ledger=runCatching{MemorySources.ledger(store,::add)}
                val graph=runCatching{MemorySources.graph(activity,::add)}
                val base=ThisDayReplayPlan.interleave<Frame>(journals.getOrDefault(emptyMap()),photos.getOrDefault(emptyMap()))
                val combined=(base+extra.distinct()).sortedByDescending{it.date}
                activity.runOnUiThread{
                    if(!feed.showing||request!=scan)return@runOnUiThread
                    feed.submit(combined)
                    year.visibility=if(combined.firstOrNull()?.date!=combined.lastOrNull()?.date)View.VISIBLE else View.GONE
                    play.visibility=if(combined.isEmpty())View.GONE else View.VISIBLE
                    allow.visibility=if(gallery.hasAccess())View.GONE else View.VISIBLE
                    val problem=listOfNotNull(
                        if(ledger.isFailure)"账本读取失败" else null,
                        if(graph.isFailure)"图谱读取失败" else null,
                        if(journals.isFailure)"日记读取失败" else null,
                        if(photos.isFailure)"照片读取失败" else null
                    ).joinToString("、")
                    info.text=listOfNotNull(
                        if(combined.isEmpty())"往年同一天还没有可展示的记录。" else null,
                        problem.takeIf{it.isNotEmpty()}
                    ).joinToString(" ")
                    info.visibility=if(info.text.isEmpty())View.GONE else View.VISIBLE
                }
            }
        }
        refresh()
    }

    private fun detailView(activity:Activity,worker:Executor,gallery:DiaryPhotoGallery,
        openDiary:(DiaryIndex.Entry)->Unit,openPhotos:(LocalDate)->Unit,
        frames:List<Frame>,start:Int,autoplay:Boolean,today:LocalDate){
        val handler=Handler(Looper.getMainLooper())
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        fun text(value:String,size:Float,tone:Int=Color.WHITE)=TextView(activity).apply{
            text=value;textSize=size;setTextColor(tone);setPadding(dp(6),dp(6),dp(6),dp(6))
        }
        fun button(value:String,action:()->Unit)=Button(activity).apply{
            text=value;isAllCaps=false;minWidth=0;setOnClickListener{action()}
        }
        val root=LinearLayout(activity).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(10),dp(14),dp(10))
            setBackgroundColor(0xff182026.toInt())
        }
        val top=LinearLayout(activity).apply{gravity=Gravity.CENTER_VERTICAL}
        top.addView(text("那年今日 · ${today.monthValue} 月 ${today.dayOfMonth} 日",21f),LinearLayout.LayoutParams(0,-2,1f))
        val dialog=Dialog(activity,android.R.style.Theme_Material_NoActionBar)
        top.addView(button("关闭"){dialog.dismiss()});root.addView(top)
        val note=text("",13f,0xffb7c8ce.toInt());root.addView(note)
        val title=text("",22f);root.addView(title)
        val progress=ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);root.addView(progress)
        val stage=android.widget.FrameLayout(activity)
        root.addView(stage,LinearLayout.LayoutParams(-1,0,1f))
        val storyText=text("",18f).apply{setLineSpacing(dp(5).toFloat(),1f);setTextIsSelectable(true)}
        val storyScroll=ScrollView(activity).apply{addView(storyText);isFillViewport=true}
        val image=ImageView(activity).apply{scaleType=ImageView.ScaleType.FIT_CENTER;contentDescription="当年这一天的照片"}
        stage.addView(storyScroll,android.widget.FrameLayout.LayoutParams(-1,-1))
        stage.addView(image,android.widget.FrameLayout.LayoutParams(-1,-1))
        val controls=LinearLayout(activity)
        root.addView(controls)

        var index=start
        var playing=autoplay

        var revision=0
        var frameImageReady=false
        lateinit var move:(Int)->Unit
        lateinit var render:()->Unit
        lateinit var updatePlayback:()->Unit
        val tick=Runnable{
            if(playing&&dialog.isShowing){
                if(index>=frames.lastIndex){playing=false;render()}else move(index+1)
            }
        }
        fun arm(){
            handler.removeCallbacks(tick)
            if(playing&&dialog.isShowing&&frames.isNotEmpty()){
                val frame=frames[index]
                if(frame !is Frame.Photo||frameImageReady)
                    handler.postDelayed(tick,if(frame is Frame.Photo)4800L else 10000L)
            }
        }
        val prev=button("上一段"){move(index-1)}
        val play=button("播放"){
            if(frames.isNotEmpty()){
                playing=!playing
                if(playing&&index==frames.lastIndex&&frames.size>1)move(0)
                else updatePlayback()
            }
        }
        val next=button("下一段"){move(index+1)}
        listOf(prev,play,next).forEach{controls.addView(it,LinearLayout.LayoutParams(0,-2,1f))}
        val detail=button("查看原文 / 当天相册"){
            playing=false
            handler.removeCallbacks(tick)
            play.text="播放"
            when(val frame=frames.getOrNull(index)){
                is Frame.Diary->openDiary(frame.entry)
                is Frame.Memory->android.app.AlertDialog.Builder(activity).setTitle(frame.row.heading)
                    .setMessage(frame.row.text).setPositiveButton("关闭",null).show()
                is Frame.Photo->openPhotos(frame.date)
                null->Unit
            }
        }
        root.addView(detail)
        fun buttons(){
            prev.isEnabled=index>0
            next.isEnabled=index<frames.lastIndex
            play.isEnabled=frames.isNotEmpty()
            play.text=if(playing)"暂停" else "播放"
            detail.isEnabled=frames.isNotEmpty()
        }
        updatePlayback={buttons();arm()}
        render={
            val serial=++revision
            frameImageReady=false
            handler.removeCallbacks(tick)
            image.setImageDrawable(null);image.visibility=View.GONE
            storyScroll.visibility=View.VISIBLE;storyScroll.scrollTo(0,0)

            buttons()
            val frame=frames.getOrNull(index)
            note.text=(index+1).toString()+" / "+frames.size+" 段"
            progress.max=frames.size.coerceAtLeast(1);progress.progress=if(frame==null)0 else index+1
            when(frame){
                is Frame.Diary->{
                    title.text="${frame.date.year} 年 · ${frame.entry.title}"
                    storyText.text=frame.entry.book+"\n\n"+frame.entry.body.trim().let{
                        it
                    }
                    detail.text="在日记中打开"
                }
                is Frame.Memory->{
                    val row=frame.row
                    title.text=frame.date.year.toString()+" 年 · "+row.source
                    storyText.text=if(row.source=="账本")"当天有一笔出账，点下方查看详情。" else
                        row.heading+"\n\n"+row.text+"\n\n来源摘录，仅供回顾"
                    detail.text=if(row.source=="账本")"查看出账详情" else "查看来源摘录"
                }
                is Frame.Photo->{
                    title.text="${frame.date.year} 年 · 相册"
                    storyText.text="正在读取照片…"
                    detail.text="打开当天相册"
                    worker.execute{
                        val bmp=runCatching{gallery.thumbnail(frame.picture.uri,900)}.getOrNull()
                        activity.runOnUiThread{
                            if(!dialog.isShowing||serial!=revision)return@runOnUiThread
                            frameImageReady=true
                            if(bmp==null)storyText.text="这张照片现在无法读取，可以跳到下一段。"
                            else{
                                image.setImageBitmap(bmp);image.visibility=View.VISIBLE
                                storyScroll.visibility=View.GONE
                            }
                            arm()
                        }
                    }
                }
                null->{
                    title.text="往年同一天"
                    storyText.text="只回看往年同一天。照片查找最近 25 年有拍摄日期的本机照片。"
                }
            }
            arm()
        }
        move={to->if(to in frames.indices){index=to;render()}}
        val focus=ViewTreeObserver.OnWindowFocusChangeListener{hasFocus->
            if(!hasFocus&&playing){playing=false;handler.removeCallbacks(tick);buttons()}
        }
        root.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        dialog.setContentView(root)
        dialog.setOnDismissListener{
            ++revision;playing=false;handler.removeCallbacks(tick)
            image.setImageDrawable(null)
            if(root.viewTreeObserver.isAlive)root.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
        }
        dialog.show();dialog.window?.setLayout(-1,-1)
        render()
    }
}
