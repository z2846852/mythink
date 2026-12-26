package com.z2846852.mysoul

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Presentation only: every displayed entry opens the source supplied by its reader. */
internal class DiaryChronicleView(private val a:Activity,container:LinearLayout){
    private val c=SoulColors
    private fun d(n:Int)=(a.resources.displayMetrics.density*n).roundToInt()
    private fun text(value:String,size:Int,tint:Int,bold:Boolean=false)=TextView(a).apply{
        text=value;textSize=size.toFloat();setTextColor(tint);if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    private fun round(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=d(r).toFloat()}
    private fun target(view:View,action:()->Unit){
        view.isFocusable=true;view.isClickable=true
        val style=android.util.TypedValue()
        if(a.theme.resolveAttribute(android.R.attr.selectableItemBackground,style,true)&&style.resourceId!=0)
            view.foreground=a.getDrawable(style.resourceId)
        view.setOnClickListener{action()}
    }
    private fun button(value:String,description:String,tint:Int=c.blue,action:()->Unit)=text(value,14,tint,true).apply{
        gravity=Gravity.CENTER; minHeight=d(48);contentDescription=description
        setPadding(d(8),0,d(8),0); target(this,action)
    }
    private val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    init {
        container.addView(root)
        root.addView(text("正在读取本机记录…",14,c.muted).apply{setPadding(d(4),d(24),d(4),0)})
    }
    fun render(page:SoulTimeline.Page,scope:String,kind:String,errors:List<String>,
               onScope:()->Unit,onKind:()->Unit,onPage:(Int)->Unit,onReset:()->Unit,
               onReplay:()->Unit,onPhotos:(LocalDate)->Unit){
        root.removeAllViews()
        val toolbar=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL}
        toolbar.addView(button(scope+" ▾","日期范围，当前$scope",action=onScope),LinearLayout.LayoutParams(0,-2,1f))
        toolbar.addView(button((if(kind=="全部")"所有来源" else kind)+" ▾","记录来源，当前$kind",action=onKind),LinearLayout.LayoutParams(0,-2,1f))
        toolbar.addView(button("那年今日","浏览往年同日的日记、照片、出账和图谱摘录",c.purple,onReplay))
        root.addView(toolbar)
        val filtered=scope!="全部日期"||kind!="全部"
        root.addView(text(if(page.records>0)"${page.records} 条记录 · "+(if(filtered)"当前筛选" else "全部本地来源") else
            if(filtered)"这段时间没有匹配的记录" else if(errors.isEmpty())"时间线还是空的" else "暂未读到记录",14,c.muted).apply{
            setPadding(d(4),d(8),d(4),d(8));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        if(errors.isNotEmpty())root.addView(text("部分来源未能读取："+errors.distinct().joinToString("、"),13,c.amber).apply{setPadding(d(4),0,d(4),d(8))})
        if(page.records==0){
            if(filtered)root.addView(button("查看全部记录","清除日期及来源筛选",action=onReset))
            else if(errors.isEmpty())root.addView(text("在书架记录日记，或同步已有日记后，就可以在这里按日期回看。",15,c.text).apply{setPadding(d(4),d(8),d(8),d(16))})
            return
        }
        var lastMonth:YearMonth?=null
        for(group in page.groups){
            val day=group.date
            val month=day?.let{YearMonth.from(it)}
            if(month!=lastMonth || day==null){
                root.addView(text(if(day==null)"未注明日期" else "${day.year} 年 ${day.monthValue} 月",22,c.text,true).apply{
                    setPadding(d(4),d(18),d(4),d(5)); if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
                })
                lastMonth=month
            }
            val block=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(d(12),d(2),d(10),d(6));background=round(c.panel,14)}
            root.addView(block,LinearLayout.LayoutParams(-1,-2).apply{topMargin=d(6);bottomMargin=d(2)})
            val header=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL}
            val caption=if(day==null)"日期未知" else "${day.dayOfMonth} 日 · "+day.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.SIMPLIFIED_CHINESE)
            header.addView(text(caption+(if(group.continued)" · 续" else ""),15,c.text,true),LinearLayout.LayoutParams(0,d(48),1f))
            (header.getChildAt(0) as TextView).gravity=Gravity.CENTER_VERTICAL
            if(day!=null)header.addView(button("照片 ›","查看 ${day} 的照片",c.blue){onPhotos(day)})
            block.addView(header)
            for(entry in group.records){
                val accent=when(entry.kind){"日记"->c.green;"AI 日记","认知"->c.purple;"财务"->c.amber;else->c.blue}
                val row=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;minimumHeight=d(60);setPadding(0,d(7),d(2),d(8))}
                row.addView(text(entry.kind,12,accent,true))
                row.addView(text(entry.title.ifBlank{"未命名记录"},16,c.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END})
                if(entry.detail.isNotBlank())row.addView(text(entry.detail,13,c.muted).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END})
                target(row,entry.open);row.contentDescription=entry.kind+"，"+entry.title+"，打开记录"
                block.addView(View(a).apply{setBackgroundColor(c.line)},LinearLayout.LayoutParams(-1,d(1).coerceAtLeast(1)))
                block.addView(row)
            }
        }
        if(page.pages>1){
            val nav=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL}
            nav.addView(button("上一页","上一页"){onPage(page.index-1)}.apply{isEnabled=page.index>0;alpha=if(isEnabled)1f else .4f},LinearLayout.LayoutParams(0,-2,1f))
            nav.addView(text("${page.index+1} / ${page.pages}",14,c.muted))
            nav.addView(button("下一页","下一页"){onPage(page.index+1)}.apply{isEnabled=page.index<page.pages-1;alpha=if(isEnabled)1f else .4f},LinearLayout.LayoutParams(0,-2,1f))
            root.addView(nav)
        }
    }
    companion object{
        fun switcher(a:Activity,parent:LinearLayout,timeline:Boolean,switch:()->Unit){
            val c=SoulColors
            fun d(n:Int)=(a.resources.displayMetrics.density*n).roundToInt()
            fun bg(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=d(r).toFloat()}
            val band=LinearLayout(a).apply{setPadding(d(3),d(3),d(3),d(3));background=bg(c.panel,16)}
            for((index,name) in listOf("书架","时间线").withIndex()){
                val selected=timeline==(index==1)
                val item=TextView(a).apply{
                    text=name;textSize=15f;gravity=Gravity.CENTER;setTextColor(if(selected)c.text else c.muted)
                    setTypeface(typeface,if(selected)Typeface.BOLD else Typeface.NORMAL);isSelected=selected
                    if(selected)background=bg(c.selected,13)
                    isFocusable=true;contentDescription="日记 · "+name+(if(selected)"，已选中" else "")
                    if(!selected)setOnClickListener{switch()}
                }
                band.addView(item,LinearLayout.LayoutParams(0,d(48),1f))
            }
            parent.addView(band,LinearLayout.LayoutParams(-1,-2).apply{topMargin=d(2);bottomMargin=d(4)})
        }
    }
}
