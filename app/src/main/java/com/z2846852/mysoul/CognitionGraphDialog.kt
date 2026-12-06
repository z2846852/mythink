package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executor

internal object CognitionGraphDialog {
    fun open(activity:Activity, token:String, executor:Executor){
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        val surface=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))}
        val tools=LinearLayout(activity)
        surface.addView(tools)
        val filter=Button(activity).apply{text="全部时期";maxLines=2}
        val list=Button(activity).apply{text="节点列表"}
        val refresh=Button(activity).apply{text="刷新"}
        for(button in listOf(filter,list,refresh))tools.addView(button,LinearLayout.LayoutParams(0,-2,1f))
        val map=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        surface.addView(map,LinearLayout.LayoutParams(-1,0,1.2f))
        val sc=ScrollView(activity)
        val details=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        sc.addView(details)
        surface.addView(sc,LinearLayout.LayoutParams(-1,0,1f))
        val dialog=AlertDialog.Builder(activity).setTitle("认知星图").setView(surface).setPositiveButton("关闭",null).create()
        val cache=AtomicFile(File(activity.noBackupFilesDir,"cognition-graph.json"))
        var data:CognitionGraphDocument?=null
        var graph:WelfareGraphView?=null
        var period:String?=null
        var focused:Int?=null
        var busy=false
        var message=""
        fun text(value:String, strong:Boolean=false):TextView{
            val v=TextView(activity).apply{text=value;textSize=if(strong)17f else 14f;setPadding(dp(4),dp(5),dp(4),dp(5))}
            details.addView(v)
            return v
        }
        fun visible(d:CognitionGraphDocument)=d.nodes.filter{period==null||it.period==period}
        fun GraphNode.star()=WelfareGraphView.Node(id,label,theme,false,false,label)
        fun showDetails(){
            details.removeAllViews();sc.scrollTo(0,0)
            val d=data
            if(message.isNotBlank())text(message)
            if(d==null){text("首次使用请刷新以读取私有 My Diary；不会上传或改写日记。");return}
            val x=d.nodes.firstOrNull{it.id==focused}
            if(x==null){
                text("图谱 V"+d.version+" · "+visible(d).size+" / "+d.nodes.size+" 个节点",true)
                text("按时期筛选，双指缩放。点星显示证据与关系；点「节点列表」也能直接选。")
                text(d.coverage);text(d.dateRule);return
            }
            val state=when(x.status){"SELF"->"自述 / 日记记录";"DREAM"->"梦境母题 · 非现实证据";else->"待确认"}
            text(x.label+" · "+state,true);text(x.summary)
            text("出处",true)
            x.evidence.forEach{e->
                val row=text(e.book+" · "+e.kind+"\n条目前缀："+(e.date?:"未标")+" · 叙述时期："+e.event+(e.line?.let{" · 第 ${it} 行"}?:""))
                if(e.revision!=null&&e.line!=null){
                    row.text=row.text.toString()+" · 查看原处"
                    row.isFocusable=true
                    row.setOnClickListener{
                        val url="https://github.com/"+CognitionRun.REPO+"/blob/"+e.revision+"/"+Uri.encode(e.book)+"#L"+e.line
                        runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}
                    }
                }
            }
            val links=d.edges.filter{it.from==x.id||it.to==x.id}
            if(links.isNotEmpty())text("关联 · ${links.size}",true)
            links.forEach{edge->
                val linked=d.nodes.first{it.id==if(edge.from==x.id)edge.to else edge.from}
                text(edge.kind+" · "+linked.label+"\n"+edge.reason).apply{
                    isFocusable=true
                    setOnClickListener{
                        if(period!=null&&period!=linked.period){
                            period=null;filter.text="全部时期"
                            graph?.updateNodes(visible(d).map{it.star()})
                        }
                        graph?.selectNode(linked.id)
                    }
                }
            }
        }
        fun showGraph(document:CognitionGraphDocument){
            data=document
            if(document.periods.none{it.first==period})period=null
            val all=document.nodes.map{it.star()}
            val v=WelfareGraphView(activity,visible(document).map{it.star()},all,document.edges.map{it.from to it.to}){id->
                focused=id;showDetails()
            }
            v.contentDescription="认知星图；可双指缩放，或用节点列表选择"
            map.removeAllViews();map.addView(v,LinearLayout.LayoutParams(-1,-1));graph=v
            if(focused!=null&&visible(document).any{it.id==focused})v.selectNode(focused)
            else { focused=null;showDetails() }
        }
        fun reload(remote:Boolean){
            if(busy)return
            if(remote&&token.isBlank()){message="请先配置 GitHub PAT；保留已读缓存。";showDetails();return}
            busy=true;refresh.isEnabled=false
            if(remote){message="正在读取私有 My Diary…";showDetails()}
            executor.execute{
                val result=runCatching{
                    val raw=if(remote)Source(activity.applicationContext,token).cognitionGraphDocument()
                        else String(cache.readFully(),Charsets.UTF_8)
                    val parsed=CognitionGraphDocument.parse(raw)
                    if(remote){
                        val stream=cache.startWrite()
                        try{stream.write(raw.toByteArray(Charsets.UTF_8));cache.finishWrite(stream)}
                        catch(ex:Exception){cache.failWrite(stream);throw ex}
                    }
                    parsed
                }
                activity.runOnUiThread{
                    if(!dialog.isShowing||activity.isFinishing||activity.isDestroyed)return@runOnUiThread
                    busy=false;refresh.isEnabled=true
                    message=if(remote&&result.isFailure)"读取或校验失败，保留原缓存。" else ""
                    result.getOrNull()?.let(::showGraph)?:showDetails()
                    if(!remote&&data==null&&token.isNotBlank())reload(true)
                }
            }
        }
        filter.setOnClickListener{
            val d=data?:return@setOnClickListener
            val options=listOf("全部时期")+d.periods.map{it.second}
            AlertDialog.Builder(activity).setTitle("按时期查看").setItems(options.toTypedArray()){_,i->
                period=d.periods.getOrNull(i-1)?.first;filter.text=options[i]
                graph?.updateNodes(visible(d).map{it.star()});showDetails()
            }.show()
        }
        list.setOnClickListener{
            val d=data?:return@setOnClickListener
            val rows=visible(d)
            AlertDialog.Builder(activity).setTitle("选择节点").setItems(rows.map{it.label+" · "+it.theme}.toTypedArray()){_,i->
                graph?.selectNode(rows[i].id)
            }.show()
        }
        refresh.setOnClickListener{reload(true)}
        dialog.show()
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT,(activity.resources.displayMetrics.heightPixels*.86).toInt())
        showDetails()
        reload(false)
    }
}
