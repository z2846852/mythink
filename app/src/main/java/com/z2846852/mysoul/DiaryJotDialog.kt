package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.util.concurrent.Executor

internal object DiaryJotDialog {
    fun open(activity:Activity,store:DiaryStore,worker:Executor,sync:()->Unit){
        fun alive()=!activity.isDestroyed&&!activity.isFinishing
        fun feedback(message:String)=Toast.makeText(activity,message,Toast.LENGTH_SHORT).show()
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        fun scroll(message:String)=ScrollView(activity).apply{
            addView(TextView(activity).apply{
                text=message;textSize=16f;setTextIsSelectable(true)
                setPadding(dp(20),dp(8),dp(20),dp(16))
            })
        }
        fun input(prompt:String,max:Int)=EditText(activity).apply{
            hint=prompt;gravity=Gravity.TOP or Gravity.START;minLines=5;maxLines=12
            setPadding(dp(20),dp(12),dp(20),dp(12))
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters=arrayOf(InputFilter.LengthFilter(max))
        }
        lateinit var inbox:()->Unit
        fun capture(){
            val today=LocalDate.now()
            val notes=input("想到什么就说什么。也可以点键盘麦克风语音输入。",DiaryJot.MAX_CHARS)
            val dialog=AlertDialog.Builder(activity).setTitle("碎碎念 · "+today)
                .setView(notes).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
            dialog.show()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            notes.requestFocus()
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener{
                val raw=notes.text.toString()
                if(raw.isBlank()){notes.error="先记一句";return@setOnClickListener}
                save.isEnabled=false;dialog.setCancelable(false)
                worker.execute{
                    val result=runCatching{store.addJot(today,raw)}
                    activity.runOnUiThread{
                        if(!alive()||!dialog.isShowing)return@runOnUiThread
                        if(result.isSuccess){dialog.dismiss();inbox()}
                        else{
                            dialog.setCancelable(true);save.isEnabled=true
                            notes.error="保存失败，原话还在这里"
                        }
                    }
                }
            }
        }
        fun view(j:DiaryJot){
            AlertDialog.Builder(activity).setTitle(j.date.toString()+(if(j.synced)" · 已上传" else " · 待同步"))
                .setView(scroll(j.text)).setPositiveButton("返回"){_,_->inbox()}.show()
        }
        inbox={
            if(alive()){
                val notes=runCatching{store.jots()}
                val rows=notes.getOrDefault(emptyList())
                val builder=AlertDialog.Builder(activity).setTitle("碎碎念")
                    .setPositiveButton("＋ 新增"){_,_->capture()}.setNegativeButton("关闭",null)
                if(rows.isEmpty())builder.setMessage(if(notes.isFailure)"读取失败，原记录未被改动。"
                    else "按下新增，日期自动填。同步后，原话会进入私有 My Diary 的「碎碎念.txt」。")
                else builder.setItems(rows.map{j->
                    j.date.toString()+" · "+(if(j.synced)"已上传" else "待同步")+"\n"+
                        j.text.trim().replace(Regex("\\s+")," ").take(52)
                }.toTypedArray()){_,i->view(rows[i])}
                if(rows.any{!it.synced})builder.setNeutralButton("同步"){_,_->sync()}
                builder.show()
            }
        }
        inbox()
    }
}
