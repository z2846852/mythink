package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.util.AtomicFile
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executor

internal object CognitionEvidenceDialog {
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
        private fun dp(value:Int)= (value*activity.resources.displayMetrics.density+0.5f).toInt()
        private val list=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(12))}
        val view=ScrollView(activity).apply{addView(list)}
        fun clear(){list.removeAllViews();view.scrollTo(0,0)}
        fun graph(view:android.view.View){
            list.addView(view,LinearLayout.LayoutParams(-1,dp(360)))
        }
        fun text(value:String,title:Boolean=false){
            list.addView(TextView(activity).apply{
                text=value;textSize=if(title)18f else 15f
                if(title)setTypeface(typeface,android.graphics.Typeface.BOLD)
                setPadding(0,dp(if(title)12 else 4),0,dp(4))
            })
        }
        fun action(value:String,run:()->Unit){
            list.addView(Button(activity).apply{text=value;isAllCaps=false;setOnClickListener{run()}})
        }
    }
    fun open(activity:Activity,token:String,executor:Executor){
        val panel=Panel(activity)
        val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        val tabs=LinearLayout(activity)
        root.addView(tabs)
        root.addView(panel.view,LinearLayout.LayoutParams(-1,0,1f))
        val names=listOf("星图","时间轴","模型","证据")
        var mode=0
        val buttons=names.map{n->Button(activity).apply{text=n;isAllCaps=false;minWidth=0;setPadding(0,0,0,0)}}
        buttons.forEach{tabs.addView(it,LinearLayout.LayoutParams(0,-2,1f))}
        val dialog=AlertDialog.Builder(activity).setTitle("认知").setView(root)
            .setPositiveButton("关闭",null).setNeutralButton("刷新",null).create()
        val cache=AtomicFile(File(activity.noBackupFilesDir,"cognition-evidence-v2.json"))
        var data:CognitionEvidenceDocument?=null
        var busy=false
        var lastSuccessfulRead=0L
        var notice=""
        var focused:String?=null
        fun render(message:String?=null){
            if(message!=null)notice=message
            panel.clear()
            if(notice.isNotBlank())panel.text(notice)
            val d=data?:return
            val pending=d.models.count{it.status=="legacy_unreviewed"}
            panel.text("${d.models.size-pending} 个分析模型 · $pending 个待复核模型 · ${d.evidence.size} 条证据")
            panel.text(if(lastSuccessfulRead>0) "上次成功刷新："+java.text.DateFormat
                .getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                .format(java.util.Date(lastSuccessfulRead)) else "上次成功刷新：未知")
            d.chapterCoverage?.let{c->
                panel.text("章节 ${c.indexed} · 通读 ${c.closeRead} · 抽读 ${c.excerptReviewed}")
                panel.text("只看标题 ${c.headingTriaged} · 仅建索引 ${c.indexedOnly}",false)
            }
            if(mode==2){
                val migrated=d.models.flatMap{it.legacyClues}.map{it.id}.distinct().size
                if(migrated>0)panel.text("保留旧版线索 $migrated 条（点开模型查看）")
            }
            if(mode==3){
                if(d.coverage.isNotBlank())panel.text(d.coverage)
                if(d.remaining.isNotBlank())panel.text("尚未覆盖：${d.remaining}")
            }
            buttons.forEachIndexed{i,b->b.isEnabled=i!=mode}
            if(d.version<3)panel.text("当前缓存为旧数据，刷新即可读取统一版。")
            when(mode){
                0->{
                    val ids=d.models.mapIndexed{i,m->m.id to i+1}.toMap()
                    val stars=d.models.map{m->WelfareGraphView.Node(ids.getValue(m.id),m.title,m.theme,false,false,m.title)}
                    val edges=d.relations.map{ids.getValue(it.from) to ids.getValue(it.to)}
                    val graph=WelfareGraphView(activity,stars,stars,edges){id->
                        focused=d.models.getOrNull((id?:0)-1)?.id
                    }
                    graph.contentDescription="认知模型星图，双指缩放，点击节点"
                    panel.graph(graph)
                    focused?.let{ids[it]}?.let{graph.selectNode(it)}
                    panel.action("查看选中模型"){
                        val m=d.models.firstOrNull{it.id==focused}
                        if(m!=null)openModel(activity,d,m)
                        else android.widget.Toast.makeText(activity,"请先选择星图节点",android.widget.Toast.LENGTH_SHORT).show()
                    }
                    panel.text("连线是旧版迁移的关联线索，尚未逐条复核，不代表因果。")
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
                    models.forEach{m->panel.action(m.title+"\\n"+status(m.status)){openModel(activity,d,m)}}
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
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled=false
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
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled=true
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
        buttons.forEachIndexed{i,b->b.setOnClickListener{mode=i;render()}}
        dialog.show()
        dialog.window?.setLayout(-1,(activity.resources.displayMetrics.heightPixels*.92).toInt())
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{reload(true)}
        render("正在读取本机缓存…")
        reload(false)
    }
    private fun evidenceRow(activity:Activity,panel:Panel,e:CognitionEvidence){
        panel.text(e.observation)
        panel.text("${e.book} · ${kind(e)}\\n记录标记：${e.recorded?:"未标"} · 叙述时段：${e.event?:"未标"}")
        panel.action("在日记中查看 · ${e.lineStart}–${e.lineEnd} 行"){
            (activity as? MainActivity)?.openCognitionDiary(e.book,e.revision,e.lineStart,e.lineEnd)
        }
    }
    private fun openModel(activity:Activity,d:CognitionEvidenceDocument,m:CognitionEvidenceModel){
        val panel=Panel(activity)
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
            panel.action(linked.title){openModel(activity,d,linked)}
            e.reasons.forEach{panel.text(it)}
        }
        AlertDialog.Builder(activity).setTitle(m.title).setView(panel.view).setPositiveButton("返回",null).show()
    }
}
