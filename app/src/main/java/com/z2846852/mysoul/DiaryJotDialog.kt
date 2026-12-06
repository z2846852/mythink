package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.util.concurrent.Executor

internal object DiaryJotDialog {
    fun open(activity:Activity,store:DiaryStore,worker:Executor,afterSave:()->Unit){
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
        val panel=LinearLayout(activity).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),dp(4))
        }
        panel.addView(TextView(activity).apply{text="日期";textSize=13f})
        val date=EditText(activity).apply{
            isSingleLine=true;inputType=InputType.TYPE_CLASS_TEXT
            setText(LocalDate.now().toString());hint="YYYY-MM-DD";contentDescription="碎碎念日期"
        }
        panel.addView(date)
        val notes=EditText(activity).apply{
            hint="想说什么就写在这里";gravity=Gravity.TOP or Gravity.START;minLines=4;maxLines=8
            setPadding(0,dp(10),0,dp(8))
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters=arrayOf(InputFilter.LengthFilter(DiaryJot.MAX_CHARS))
        }
        panel.addView(notes)
        val d=AlertDialog.Builder(activity).setTitle("碎碎念").setView(panel)
            .setNegativeButton("取消",null).setPositiveButton("确认",null).create()
        d.show()
        notes.requestFocus()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val save=d.getButton(AlertDialog.BUTTON_POSITIVE)
        val cancel=d.getButton(AlertDialog.BUTTON_NEGATIVE)
        save.setOnClickListener{
            val day=runCatching{LocalDate.parse(date.text.toString().trim())}.getOrNull()
            if(day==null||day.year !in 1..9999){date.error="请输入 YYYY-MM-DD，例如 2026-12-06";return@setOnClickListener}
            val raw=notes.text.toString()
            if(raw.isBlank()){notes.error="先记一句";return@setOnClickListener}
            save.isEnabled=false;cancel.isEnabled=false;d.setCancelable(false)
            worker.execute{
                val result=runCatching{store.addJot(day,raw)}
                activity.runOnUiThread{
                    if(activity.isDestroyed||activity.isFinishing||!d.isShowing)return@runOnUiThread
                    if(result.isSuccess){d.dismiss();afterSave()}
                    else{
                        d.setCancelable(true);save.isEnabled=true;cancel.isEnabled=true
                        notes.error="保存失败，原话还在这里"
                    }
                }
            }
        }
    }
}
