package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.Toast
import java.util.concurrent.Executor

internal class ThinkActionPanel(private val host:Activity,private val worker:Executor,private val journal:AtlasJournal) {
    fun handoff(id:String,kind:String,title:String=""){
        if(!ActionBridge.official(host.packageManager,ActionBridge.TODO)){
            Toast.makeText(host,"需要已安装的正式版 My Todo；可继续在这里处理知识",Toast.LENGTH_LONG).show();return
        }
        val intent=Intent(ActionBridge.ACTION).setClassName(ActionBridge.TODO,ActionBridge.ACTIVITY)
            .putExtra(ActionBridge.ID,id).putExtra(ActionBridge.KIND,kind).putExtra(ActionBridge.TITLE,title.take(280))
        runCatching{host.startActivityForResult(intent,6482)}.onFailure{
            Toast.makeText(host,"请先更新 My Todo 再创建行动",Toast.LENGTH_LONG).show()
        }
    }
    fun openResults(id:String,kind:String){
        val dialog=AlertDialog.Builder(host).setTitle("已归档行动结果")
            .setMessage("正在读取这条行动的私有日记历史…")
            .setPositiveButton("返回",null).setNeutralButton("加载更多",null).show()
        val more=dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        var catalog:List<String>?=null
        val shown=mutableListOf<Pair<Long,String>>()
        fun load(){
            more.isEnabled=false
            worker.execute{
                val result=runCatching{journal.actionHistory(id,kind,catalog,shown.size)}
                host.runOnUiThread{
                    if(host.isDestroyed||!dialog.isShowing)return@runOnUiThread
                    result.onSuccess{page->
                        catalog=page.catalog;shown.addAll(page.rows)
                        more.visibility=if(page.end<page.catalog.size)android.view.View.VISIBLE else android.view.View.GONE
                        more.text="加载更多";more.isEnabled=true
                    }.onFailure{more.text="重试";more.isEnabled=true}
                    val notice=if(result.isFailure)"这一页未能读取；已读结果保留，可重试。" else ""
                    val caption=if(shown.isEmpty()&&result.isSuccess)"还没有已归档的结果。未归档不代表没有行动。"
                        else catalog?.let{"已读 "+shown.size+" / "+it.size+" 条 · 已读结果按实际时间排序"}?:""
                    dialog.setMessage(listOf(notice,caption,shown.sortedByDescending{it.first}.joinToString("\n\n"){it.second})
                        .filter{it.isNotBlank()}.joinToString("\n\n"))
                }
            }
        }
        more.setOnClickListener{load()};load()
    }
}
