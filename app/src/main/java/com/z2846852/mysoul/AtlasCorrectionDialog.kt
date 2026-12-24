package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.*
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executor

/** 只在手机原生界面展示原文。图谱只接收已关联的节点 ID。 */
internal class AtlasCorrectionDialog(
    private val host:Activity,private val worker:Executor,private val journal:AtlasJournal,
    private val jump:(String,()->Unit)->Unit
){
    private val time=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private val types=mapOf("fact" to "事实","preference" to "偏好","requirement" to "需求","judgment" to "判断")
    private val gaps=mapOf("A" to "双方已知","B" to "本人补充了这次 AI 回答缺少的信息",
        "C" to "本人待学习","D" to "双方待确认","unknown" to "尚未判断")
    private val origins=mapOf("self" to "本人","mixed" to "本人消息，含引用","quoted" to "引用",
        "unknown" to "归属未知","ai_reply" to "AI 回复","ai_summary" to "AI 摘要")
    private val clocks=mapOf("message" to "消息时间","turn_started" to "轮次开始","turn_completed" to "轮次结束")
    private val list=ListView(host)
    private val state=TextView(host)
    private lateinit var dialog:AlertDialog
    private var current:AtlasCorrections?=null
    private fun dp(value:Int)=(value*host.resources.displayMetrics.density+.5f).toInt()
    private fun vertical()=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL}
    private fun title(e:CorrectionEvent)=time.format(e.at)+" · "+types[e.kind]+"\n"+e.title

    fun show(){
        val panel=vertical()
        state.setPadding(dp(20),dp(8),dp(20),dp(8))
        panel.addView(state)
        panel.addView(list,LinearLayout.LayoutParams(-1,dp(360)))
        dialog=AlertDialog.Builder(host).setTitle("纠偏记录 · 最新在前").setView(panel)
            .setPositiveButton("返回",null).setNeutralButton("刷新",null).show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{refresh()}
        refresh()
    }

    private fun display(data:AtlasCorrections){
        if(current==data)return
        current=data
        val rows=data.newestFirst
        list.adapter=ArrayAdapter(host,android.R.layout.simple_list_item_1,rows.map(::title))
        list.setOnItemClickListener{_,_,i,_->detail(data,rows[i])}
    }

    private fun refresh(){
        val button=dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        button.isEnabled=false
        state.text="读取本机缓存…"
        worker.execute{
            val cached=runCatching{journal.cachedCorrections()}.getOrNull()
            host.runOnUiThread{
                if(dialog.isShowing&&!host.isDestroyed){
                    if(cached!=null)display(cached)
                    state.text=if(cached==null)"读取私仓…" else "本机 "+cached.events.size+" 条 · 正在更新"
                }
            }
            val result=runCatching{journal.downloadCorrections()}
            val decisions=runCatching{journal.syncDecisions(false)}
            host.runOnUiThread{
                if(!dialog.isShowing||host.isDestroyed)return@runOnUiThread
                button.isEnabled=true
                val updated=result.getOrNull()
                if(updated!=null)display(updated)
                val count=current?.events?.size
                val saved=if(count==null)"暂无缓存" else "保留本机 "+count+" 条"
                state.text=when{
                    result.isFailure->"读取或校验失败 · "+saved
                    updated==null->"私仓暂无纠偏记录 · "+saved
                    else->"已更新 "+updated.events.size+" 条"+if(decisions.isFailure)" · 本人判断仅显示本机记录" else ""
                }
            }
        }
    }

    private fun LinearLayout.label(value:String,heading:Boolean=false){
        addView(TextView(host).apply{
            text=value
            textSize=if(heading)14f else 16f
            setTextColor(if(heading)0xff82e4cf.toInt() else 0xffeef2ff.toInt())
            setPadding(0,dp(if(heading)16 else 4),0,dp(4))
            setTextIsSelectable(true)
        })
    }
    private fun LinearLayout.action(value:String,tap:()->Unit){
        addView(Button(host).apply{text=value;setOnClickListener{tap()}},LinearLayout.LayoutParams(-1,-2))
    }
    private fun page(name:String,content:LinearLayout):AlertDialog{
        content.setPadding(dp(20),0,dp(20),dp(16))
        return AlertDialog.Builder(host).setTitle(name).setView(ScrollView(host).apply{addView(content)})
            .setPositiveButton("返回",null).show()
    }
    private fun displayDecisions(panel:LinearLayout,id:String){
        panel.removeAllViews()
        val rows=runCatching{CorrectionDecisions.forSource(journal.decisions(),id)}.getOrElse{
            panel.label("本人记录暂不可读，未覆盖");return
        }
        panel.label("本人判断 · "+(CorrectionDecisions.decision(rows)?.let{CorrectionDecisions.labels[it.kind]}?:"未确认"),true)
        rows.firstOrNull{it.kind=="REVISE"}?.let{panel.label("本人修正的表述："+it.note)}
        if(rows.isNotEmpty())panel.action("处理记录与补充证据 · "+rows.size){
            page("本人处理记录",vertical().apply{rows.forEach{
                label(time.format(it.at)+" · "+CorrectionDecisions.labels[it.kind],true)
                if(it.note.isNotBlank())label(it.note)
            }})
        }
    }
    private fun editDecision(e:CorrectionEvent,done:()->Unit){
        val keys=CorrectionDecisions.labels.keys.toList()
        val choices=RadioGroup(host).apply{orientation=RadioGroup.HORIZONTAL}
        keys.forEach{key->choices.addView(RadioButton(host).apply{
            id=android.view.View.generateViewId();tag=key;text=CorrectionDecisions.labels[key];textSize=13f
        },RadioGroup.LayoutParams(0,-2,1f))}
        val input=EditText(host).apply{maxLines=8;hint="备注（选填）"}
        choices.setOnCheckedChangeListener{_,checked->
            val key=choices.findViewById<RadioButton>(checked)?.tag
            input.hint=when(key){"REVISE"->"写下正确表述";"EVIDENCE"->"补上原文、来源或依据";else->"备注（选填）"}
        }
        val content=vertical().apply{setPadding(dp(12),0,dp(12),0);addView(choices);addView(input)}
        val entry=AlertDialog.Builder(host).setTitle("处理这条解读，不改原话").setView(content)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).show()
        entry.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val kind=choices.findViewById<RadioButton>(choices.checkedRadioButtonId)?.tag as? String
            if(kind==null){toast("请选本人判断");return@setOnClickListener}
            val note=input.text.toString().trim()
            if(note.length>4000 || (kind in setOf("EVIDENCE","REVISE") && note.isBlank())){
                input.error="请填写有效内容（最多 4000 字）";return@setOnClickListener
            }
            entry.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
            worker.execute{
                val saved=runCatching{journal.decide(e.id,kind,note)}
                host.runOnUiThread{if(!host.isDestroyed){
                    if(saved.isSuccess){entry.dismiss();done();toast("已保存到本机")}
                    else{entry.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true;input.error="保存失败，原记录未改"}
                }}
                if(saved.isSuccess)syncDecision()
            }
        }
    }
    private fun toast(text:String){Toast.makeText(host,text,Toast.LENGTH_SHORT).show()}
    private fun syncDecision(){
        val result=runCatching{journal.syncDecisions(true)}
        host.runOnUiThread{if(!host.isDestroyed)toast(if(result.isSuccess)"私有日记已同步" else "尚未同步；本机记录保留，可重试")}
    }
    private val actions=ThinkActionPanel(host,worker,journal)
    private fun detail(data:AtlasCorrections,e:CorrectionEvent){
        val user=data.messages.getValue(e.correction)
        lateinit var sheet:AlertDialog
        val content=vertical().apply{
            label(time.format(e.at)+" · "+types[e.kind]+" · "+e.scope,true)
            label(if(user.origin=="mixed")"本人消息摘录（消息中含引用）" else "本人原话",true)
            label(e.quote)
            label("AI 解读",true)
            label(e.interpretation)
            val human=vertical()
            addView(human)
            displayDecisions(human,e.id)
            action("确认、否认、修正或补证据"){editDecision(e){displayDecisions(human,e.id)}}
            action("同步本人处理记录"){worker.execute{syncDecision();host.runOnUiThread{if(!host.isDestroyed)displayDecisions(human,e.id)}}}
            label("原记录中的核验说明",true)
            label(e.verification)
            label("知识差距 · "+gaps[e.gap],true)
            e.assessment?.let{aid->
                val m=data.messages.getValue(aid)
                if(m.role=="assistant")label("本次判断对应模型："+(m.model?:"未注明")+"（只指这一条答复）")
            }
            e.action?.let{label("建议行动（未创建）："+it)}
            action("有事要做：建立或查看关联行动"){actions.handoff(e.id,"correction",e.action.orEmpty())}
            action("查看这条行动已归档的结果"){actions.openResults(e.id,"correction")}
            label("会话原文 · "+user.source+" · "+e.group,true)
            fun original(name:String,id:String){
                val message=data.messages.getValue(id)
                action(name+" · "+time.format(message.at)){messagePage(message)}
            }
            original("前文 AI（可能仅为背景）",e.before)
            original("本人完整消息",e.correction)
            if(e.after==null)label("暂无后续 AI 回复") else original("后续 AI",e.after)
            e.context.forEachIndexed{i,id->original("上下文 "+(i+1),id)}
            e.assessment?.let{original("判断依据",it)}
            e.supersedes?.let{id->action("查看上一版"){sheet.dismiss();detail(data,data.events.getValue(id))}}
            data.events.values.filter{it.supersedes==e.id}.forEach{next->
                action("查看修订 · "+next.title){sheet.dismiss();detail(data,next)}
            }
            e.node?.let{id->action("查看关联知识点"){jump(id){sheet.dismiss();dialog.dismiss()}}}
            user.link()?.let{link->action("打开原会话"){open(link)}}
        }
        sheet=page(e.title,content)
    }

    private fun messagePage(m:CorrectionMessage){
        page(origins.getValue(m.origin),vertical().apply{
            label(m.source+" · "+time.format(m.at)+" · "+clocks[m.timeBasis],true)
            if(m.role=="assistant")label("模型 · "+(m.model?:"未知"))
            label("消息 ID · "+m.message,true)
            m.link()?.let{link->
                action("打开原会话"){open(link)}
                action("复制会话链接"){copy(link)}
            }
            label(m.text)
        })
    }
    private fun copy(link:String){
        host.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("会话链接",link))
        Toast.makeText(host,"已复制会话链接",Toast.LENGTH_SHORT).show()
    }
    private fun open(link:String){
        runCatching{host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)))}.onFailure{
            AlertDialog.Builder(host).setMessage("本机无法打开该会话，可复制链接到原设备查看。")
                .setPositiveButton("复制链接"){_,_->copy(link)}.setNegativeButton("返回",null).show()
        }
    }
}
