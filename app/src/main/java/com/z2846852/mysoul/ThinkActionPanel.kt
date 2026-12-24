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
        val waiting=AlertDialog.Builder(host).setTitle("已归档行动结果").setMessage("正在读取这条行动的私有日记历史…")
            .setPositiveButton("返回",null).show()
        worker.execute{
            val result=runCatching{journal.actionHistory(id,kind)}
            host.runOnUiThread{
                if(host.isDestroyed||!waiting.isShowing)return@runOnUiThread
                waiting.setMessage(result.fold({if(it.isEmpty())"还没有已归档的结果。未归档不代表没有行动。" else it.joinToString("\n\n")},
                    {"未能完整读取结果；没有把读取失败当作未完成。"}))
            }
        }
    }

}
