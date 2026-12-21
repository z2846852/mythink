package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.util.AtomicFile
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executor

internal object CognitionEvidenceDialog {
    private val ink=0xffeef2ff.toInt()
    private val muted=0xffa7b4cc.toInt()
    private val accent=0xffb8b7ff.toInt()
    private val base=0xff0b1120.toInt()
    private val palette=intArrayOf(0xff67e0ca.toInt(),0xff85baff.toInt(),0xffb8a9ff.toInt(),0xffeea4e9.toInt(),0xffffa5a9.toInt())
    private fun pixels(activity:Activity,n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun shape(fill:Int,radius:Int,stroke:Int=Color.TRANSPARENT)=GradientDrawable().apply{
        setColor(fill);cornerRadius=radius.toFloat()
        if(stroke!=Color.TRANSPARENT)setStroke(1,stroke)
    }
    private fun tint(color:Int,alpha:Int)=Color.argb(alpha,Color.red(color),Color.green(color),Color.blue(color))
    private fun clickable(fill:Int,radius:Int,stroke:Int=Color.TRANSPARENT)=
        RippleDrawable(ColorStateList.valueOf(0x28ffffff),shape(fill,radius,stroke),null)
    private fun status(s:String):String = when(s){
        "supported_pattern_not_causal"->"有迹象 · 不推断因果"
        "hypothesis","tentative"->"待确认"
        "legacy_unreviewed"->"旧版线索 · 待复核"
        "descriptive_dream_only"->"仅描述梦境 · 非现实判断"
        else->"未定"
    }
    private fun kind(e:CognitionEvidence):String{
        if(e.kind=="dream_content"||e.book=="梦.txt")return "梦境内容 · 非现实证据"
        return when(e.kind){"retrospective"->"事后回看";"intention"->"计划或愿望 · 不等于已行动";"self_report"->"日记自述";else->"原文记录"}
    }
    private class Panel(private val activity:Activity){
        private fun dp(value:Int)=pixels(activity,value)
        private val list=LinearLayout(activity).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(24))
        }
        val view=ScrollView(activity).apply{addView(list);isFillViewport=true}
        fun clear(){list.removeAllViews();view.scrollTo(0,0)}
        private fun label(value:String,size:Float,color:Int,strong:Boolean=false)=TextView(activity).apply{
            text=value;textSize=size;setTextColor(color)
            if(strong)setTypeface(typeface,Typeface.BOLD)
        }
        fun text(value:String,title:Boolean=false){
            list.addView(label(value,if(title)21f else 14f,if(title)ink else muted,title).apply{
                setPadding(0,dp(if(title)12 else 5),0,dp(5))
            })
        }
        fun action(value:String,run:()->Unit){
            val button=Button(activity).apply{
                text=value;isAllCaps=false;textSize=15f;setTextColor(ink)
                gravity=Gravity.CENTER_VERTICAL or Gravity.START
                minimumHeight=dp(52);setPadding(dp(14),dp(10),dp(14),dp(10))
                background=clickable(0xff18243a.toInt(),dp(14))
                setOnClickListener{run()}
            }
            list.addView(button,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6);bottomMargin=dp(6)})
        }
        fun planets(groups:Map<String,List<CognitionEvidenceModel>>,select:(String)->Unit){
            val config=activity.resources.configuration
            val columns=if(config.screenWidthDp<340||config.fontScale>=1.3f)1 else 2
            groups.entries.toList().chunked(columns).forEachIndexed{rowIndex,entries->
                val row=LinearLayout(activity).apply{setBaselineAligned(false)}
                list.addView(row,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
                entries.forEachIndexed{column,entry->
                    val index=rowIndex*columns+column
                    val color=palette[index%palette.size]
                    val tile=LinearLayout(activity).apply{
                        orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL
                        background=clickable(0xff131d31.toInt(),dp(20),tint(color,76))
                        setPadding(dp(8),dp(6),dp(8),dp(13))
                        isFocusable=true
                        importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
                        contentDescription=entry.key+"，"+entry.value.size+" 个模型"
                        setOnClickListener{select(entry.key)}
                    }
                    tile.addView(CognitionPlanetView(activity,color,index),LinearLayout.LayoutParams(-1,dp(64)))
                    tile.addView(label(entry.key,17f,color,true).apply{
                        gravity=Gravity.CENTER
                        importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },LinearLayout.LayoutParams(-1,-2))
                    tile.addView(label("${entry.value.size} 个模型  ›",12f,muted).apply{
                        gravity=Gravity.CENTER;setPadding(0,dp(4),0,0)
                        importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },LinearLayout.LayoutParams(-1,-2))
                    row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{
                        if(column>0)marginStart=dp(12)
                    })
                }
                if(entries.size<columns)row.addView(android.widget.Space(activity),LinearLayout.LayoutParams(0,1,1f).apply{marginStart=dp(12)})
            }
        }
    }
    fun open(activity:Activity,token:String,executor:Executor,home:()->Unit){
        fun dp(n:Int)=pixels(activity,n)
        val panel=Panel(activity)
        val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(base)}
        val bar=LinearLayout(activity).apply{
            gravity=Gravity.CENTER_VERTICAL;setPadding(dp(20),dp(12),dp(12),dp(4))
        }
        bar.addView(TextView(activity).apply{
            text="认知星图";textSize=26f;setTypeface(typeface,Typeface.BOLD);setTextColor(ink)
        },LinearLayout.LayoutParams(0,-2,1f))
        val refresh=Button(activity).apply{text="刷新";setTextColor(accent);background=clickable(base,dp(12));minWidth=0;minimumWidth=0;setPadding(dp(10),0,dp(10),0)}
        val close=Button(activity).apply{text="关闭";setTextColor(ink);background=clickable(base,dp(12));minWidth=0;minimumWidth=0;setPadding(dp(10),0,dp(10),0)}
        val homeButton=ThinkTabChrome.home(activity){}
        bar.addView(homeButton,LinearLayout.LayoutParams(dp(52),dp(48)))
        bar.addView(refresh,LinearLayout.LayoutParams(-2,dp(48)));bar.addView(close,LinearLayout.LayoutParams(-2,dp(48)))
        root.addView(bar)
        val tabs=LinearLayout(activity).apply{
            background=shape(0xff141e32.toInt(),dp(15));setPadding(dp(4),dp(4),dp(4),dp(4))
        }
        root.addView(tabs,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(20),dp(8),dp(20),0)})
        root.addView(panel.view,LinearLayout.LayoutParams(-1,0,1f))
        val names=listOf("星图","时间轴","模型","证据")
        var mode=0
        val buttons=names.map{n->Button(activity).apply{
            text=n;isAllCaps=false;textSize=14f;minWidth=0;minimumWidth=0;setPadding(0,dp(9),0,dp(9));minimumHeight=dp(44)
        }}
        buttons.forEach{tabs.addView(it,LinearLayout.LayoutParams(0,-2,1f))}
        val dialog=android.app.Dialog(activity)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        fun leaveForHome(){dialog.dismiss();home()}
        homeButton.setOnClickListener{leaveForHome()}
        val cache=AtomicFile(File(activity.noBackupFilesDir,"cognition-evidence-v2.json"))
        var data:CognitionEvidenceDocument?=null
        var busy=false
        var lastSuccessfulRead=0L
        var notice=""
        var selectedTheme:String?=null
        var showCoverage=false
        fun render(message:String?=null){
            if(message!=null)notice=message
            panel.clear()
            if(notice.isNotBlank())panel.text(notice)
            buttons.forEachIndexed{i,b->
                b.isSelected=i==mode
                b.setTextColor(if(b.isSelected)ink else muted)
                b.background=clickable(if(b.isSelected)0xff29365f.toInt() else 0xff141e32.toInt(),dp(12))
            }
            val d=data?:return
            val pending=d.models.count{it.status=="legacy_unreviewed"}
            if(mode==3){
                panel.action((if(showCoverage)"收起" else "查看")+"覆盖统计 · ${d.models.size-pending} 已分析 / ${pending} 待复核 / ${d.evidence.size} 条证据"){
                    showCoverage=!showCoverage;render()
                }
                if(showCoverage){
                    panel.text(if(lastSuccessfulRead>0) "上次成功刷新："+java.text.DateFormat
                        .getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                        .format(java.util.Date(lastSuccessfulRead)) else "上次成功刷新：未知")
                    d.chapterCoverage?.let{c->
                        panel.text("章节 ${c.indexed} · 通读 ${c.closeRead} · 抽读 ${c.excerptReviewed}")
                        panel.text("只看标题 ${c.headingTriaged} · 仅建索引 ${c.indexedOnly}")
                    }
                }
            }
            if(mode==2){
                val migrated=d.models.flatMap{it.legacyClues}.map{it.id}.distinct().size
                if(migrated>0)panel.text("保留旧版线索 $migrated 条（点开模型查看）")
            }
            if(mode==3){
                if(d.coverage.isNotBlank())panel.text(d.coverage)
                if(d.remaining.isNotBlank())panel.text("尚未覆盖：${d.remaining}")
            }
            if(d.version<3)panel.text("当前缓存为旧数据，刷新即可读取统一版。")
            when(mode){
                0->{
                    val groups=d.models.groupBy{it.theme}
                    val theme=selectedTheme?.takeIf{it in groups}
                    selectedTheme=theme
                    if(theme==null){
                        panel.text("${groups.size} 个主题",true)
                        panel.text("点星球展开模型。")
                        if(groups.isEmpty())panel.text("暂无可查看的主题。")
                        panel.planets(groups){selectedTheme=it;render()}
                    }else{
                        panel.action("‹  全部主题"){selectedTheme=null;render()}
                        panel.text(theme,true)
                        groups.getValue(theme).forEach{m->
                            panel.action(m.title+"\n"+status(m.status)){openModel(activity,d,m,::leaveForHome)}
                        }
                    }
                }
                1->{
                    panel.text("模型内的演变顺序；不把回忆记录日期当成事件日期。")
                    d.models.forEach{m->
                        if(m.evolution.isNotEmpty()){
                            panel.text(m.title,true)
                            m.evolution.forEach{change->
                                panel.text(change.event+" · "+change.claim)
                                change.evidence.distinct().forEach{id->d.evidence[id]?.let{e->evidenceRow(activity,panel,e)}}
                            }
                        }
                    }
                }
                2->d.models.groupBy{it.theme}.forEach{(theme,models)->
                    panel.text(theme,true)
                    models.forEach{m->panel.action(m.title+"\n"+status(m.status)){openModel(activity,d,m,::leaveForHome)}}
                }
                3->{
                    panel.text("已整理证据（不含尚未复核的旧版线索）",true)
                    d.evidence.values.forEach{e->evidenceRow(activity,panel,e)}
                }
            }
        }
        fun reload(remote:Boolean){
            if(busy)return
            if(remote&&token.isBlank()){render("请先配置 GitHub PAT。已缓存内容仍可查看。");return}
            busy=true
            refresh.isEnabled=false
            if(remote)render("正在从私有 My Diary 读取…")
            executor.execute{
                val result=runCatching{
                    val raw=if(remote)Source(activity.applicationContext,token).cognitionEvidenceDocument()
                        else String(cache.readFully(),Charsets.UTF_8)
                    val parsed=CognitionEvidenceDocument.parse(raw)
                    if(remote){
                        val output=cache.startWrite()
                        try{output.write(raw.toByteArray(Charsets.UTF_8));cache.finishWrite(output)}
                        catch(e:Exception){cache.failWrite(output);throw e}
                    }
                    parsed to cache.baseFile.lastModified()
                }
                activity.runOnUiThread{
                    if(!dialog.isShowing||activity.isDestroyed||activity.isFinishing)return@runOnUiThread
                    busy=false
                    refresh.isEnabled=true
                    result.getOrNull()?.let{(parsed,savedAt)->data=parsed;lastSuccessfulRead=savedAt}
                    if(!remote&&token.isNotBlank()&&CognitionRefreshPolicy.shouldRefresh(
                            data?.version?:0,lastSuccessfulRead,System.currentTimeMillis())){
                        reload(true)
                    }else render(when{
                        remote&&result.isFailure&&data!=null->"刷新失败，正在显示上次成功保存的内容。"
                        remote&&result.isFailure->"刷新失败，且本机没有可用缓存。请检查网络或 My Diary 权限后重试。"
                        data==null->"本机暂无认知数据，请先配置 GitHub PAT，再点刷新。"
                        else->""
                    })
                }
            }
        }
        buttons.forEachIndexed{i,b->b.setOnClickListener{mode=i;selectedTheme=null;render()}}
        dialog.setOnKeyListener{_,key,event->
            if(key==KeyEvent.KEYCODE_BACK&&event.action==KeyEvent.ACTION_UP&&mode==0&&selectedTheme!=null){
                selectedTheme=null;render();true
            }else false
        }
        close.setOnClickListener{dialog.dismiss()}
        dialog.show()
        dialog.window?.apply{
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(-1,-1)
        }
        refresh.setOnClickListener{reload(true)}
        render("正在读取本机缓存…")
        reload(false)
    }
    private fun evidenceRow(activity:Activity,panel:Panel,e:CognitionEvidence){
        panel.text(e.observation)
        panel.text("${e.book} · ${kind(e)}\n记录标记：${e.recorded?:"未标"} · 叙述时段：${e.event?:"未标"}")
        panel.action("在日记中查看 · ${e.lineStart}–${e.lineEnd} 行"){
            (activity as? MainActivity)?.openCognitionDiary(e.book,e.revision,e.lineStart,e.lineEnd)
        }
    }
    private fun openModel(activity:Activity,d:CognitionEvidenceDocument,m:CognitionEvidenceModel,home:()->Unit){
        val panel=Panel(activity)
        val dialog=AlertDialog.Builder(activity).setTitle(m.title).setView(panel.view).setPositiveButton("返回",null)
            .setNeutralButton("首页"){_,_->home()}.create()
        fun evidence(ids:List<String>){
            ids.distinct().forEach{id->
                val e=d.evidence.getValue(id)
                evidenceRow(activity,panel,e)
            }
        }
        panel.text(status(m.status),true)
        m.observations.forEach{panel.text(it)}
        panel.text("支持证据",true)
        if(m.support.isEmpty())panel.text("尚未归入支持证据。") else evidence(m.support)
        panel.text("反例与限制",true)
        if(m.counterevidence.isEmpty())panel.text("暂未收录反例，不代表没有反例。") else evidence(m.counterevidence)
        if(m.evolution.isNotEmpty()){
            panel.text("变化线索",true)
            m.evolution.forEach{change->
                panel.text(change.event,true);panel.text(change.claim)
                evidence(change.evidence)
            }
        }
        if(m.hypotheses.isNotEmpty()){
            panel.text("待确认",true)
            m.hypotheses.forEach{h->
                panel.text(h.claim)
                if(h.test.isNotBlank())panel.text("怎么验证：${h.test}")
            }
        }
        if(m.legacyClues.isNotEmpty()){
            panel.text("旧版线索 · 待复核",true)
            m.legacyClues.forEach{c->
                panel.text(c.period+" · "+c.label,true)
                panel.text(c.summary)
                c.evidence.forEach{e->
                    panel.text(e.book+" · "+e.event)
                    val rev=e.revision;val line=e.line
                    if(rev!=null&&line!=null)panel.action("在日记中查看 · "+line+" 行"){
                        (activity as? MainActivity)?.openCognitionDiary(e.book,rev,line,line)
                    }else panel.text("原对话尚无精确定位")
                }
            }
        }
        if(m.internalRelations.isNotEmpty()){
            panel.text("模型内关联线索 · 待复核",true)
            m.internalRelations.forEach{panel.text(it)}
        }
        val relations=d.relations.filter{it.from==m.id||it.to==m.id}
        if(relations.isNotEmpty())panel.text("相关模型 · 待复核",true)
        relations.forEach{e->
            val linked=d.models.first{it.id==if(e.from==m.id)e.to else e.from}
            panel.action(linked.title){openModel(activity,d,linked){dialog.dismiss();home()}}
            e.reasons.forEach{panel.text(it)}
        }
        panel.view.setBackgroundColor(base)
        dialog.show()
    }
}
