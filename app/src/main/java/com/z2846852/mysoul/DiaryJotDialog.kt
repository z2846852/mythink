package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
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
    fun open(activity:Activity,store:DiaryStore,worker:Executor,mayFile:()->Boolean){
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
        fun preview(j:DiaryJot,json:String){
            val parts=runCatching{DiaryJotPlan.parse(j.text,json)}.getOrElse{
                feedback(if(it is IllegalArgumentException)it.message?:"结果不合格式" else "没有读到有效的整理 JSON")
                return
            }
            val content=parts.joinToString("\n\n"){p->"${j.date}  ·  ${p.book} / 碎碎念整理\n${p.title}\n${p.text}"}
            val dialog=AlertDialog.Builder(activity).setTitle("归档预览 · ${parts.size} 段")
                .setView(scroll(content)).setNegativeButton("取消",null)
                .setPositiveButton("确认写入",null).create()
            dialog.show()
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener{
                if(!mayFile()){feedback("日记正在保存或同步，请稍后");return@setOnClickListener}
                save.isEnabled=false
                worker.execute{
                    val result=runCatching{store.fileJot(j.id,json)}
                    activity.runOnUiThread{
                        if(!alive()||!dialog.isShowing)return@runOnUiThread
                        if(result.isSuccess){dialog.dismiss();feedback("已写入日记草稿，原话仍保留");inbox()}
                        else{save.isEnabled=true;feedback(result.exceptionOrNull()?.message?:"归档失败，原话仍保留")}
                    }
                }
            }
        }
        fun importSuggestion(j:DiaryJot){
            val edit=input("把 AI 返回的 JSON 粘贴到这里",160_000)
            val dialog=AlertDialog.Builder(activity).setTitle("导入 AI 归类建议")
                .setView(edit).setNegativeButton("取消",null).setPositiveButton("预览",null).create()
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val json=edit.text.toString()
                if(runCatching{DiaryJotPlan.parse(j.text,json)}.isFailure){
                    edit.error="不是有效的归档建议，或改写、遗漏了原话"
                }else{dialog.dismiss();preview(j,json)}
            }
        }
        fun view(j:DiaryJot){
            val panel=android.widget.LinearLayout(activity).apply{orientation=android.widget.LinearLayout.VERTICAL}
            panel.addView(scroll(j.text),android.widget.LinearLayout.LayoutParams(-1,0,1f))
            val d=AlertDialog.Builder(activity).setTitle(j.date.toString()+(if(j.filed)" · 已归档" else " · 待整理"))
                .setView(panel).setNegativeButton("返回"){_,_->inbox()}.create()
            if(!j.filed)d.setButton(AlertDialog.BUTTON_POSITIVE,"整理"){_,_->
                AlertDialog.Builder(activity).setTitle("怎么整理")
                    .setItems(arrayOf("复制给 AI","粘贴 AI 建议","手动选一本书")){_,i->
                        when(i){
                            0->AlertDialog.Builder(activity).setTitle("复制原话与分类指令")
                                .setMessage("会把这条碎碎念放入系统剪贴板。你可以贴给选定的 AI；My Think 不会自动上传或调用 AI。")
                                .setNegativeButton("取消",null).setPositiveButton("复制"){_,_->
                                    val clipboard=activity.getSystemService(ClipboardManager::class.java)
                                    val clip=ClipData.newPlainText("碎碎念整理",DiaryJotPlan.prompt(j))
                                    if(android.os.Build.VERSION.SDK_INT>=24)
                                        clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
                                    clipboard?.setPrimaryClip(clip)
                                    feedback("已复制，回来后选择「粘贴 AI 建议」");inbox()
                                }.show()
                            1->importSuggestion(j)
                            else->AlertDialog.Builder(activity).setTitle("选择一本书")
                                .setItems(DiaryFormat.books.toTypedArray()){_,n->preview(j,DiaryJotPlan.whole(j,DiaryFormat.books[n]))}.show()
                        }
                    }.show()
            }
            d.show()
            d.window?.setLayout(-1,(activity.resources.displayMetrics.heightPixels*.72).toInt())
        }
        inbox={
            if(alive()){
                val notes=runCatching{store.jots()}
                val rows=notes.getOrDefault(emptyList())
                val builder=AlertDialog.Builder(activity).setTitle("碎碎念")
                    .setPositiveButton("＋ 新增"){_,_->capture()}.setNegativeButton("关闭",null)
                if(rows.isEmpty())builder.setMessage(if(notes.isFailure)"读取失败，原记录未被改动。"
                    else "按下新增，日期自动填。原话先存在本机，有空再归档。")
                else builder.setItems(rows.map{j->
                    j.date.toString()+" · "+(if(j.filed)"已归档" else "待整理")+"\n"+
                        j.text.trim().replace(Regex("\\s+")," ").take(52)
                }.toTypedArray()){_,i->view(rows[i])}
                builder.show()
            }
        }
        inbox()
    }
}
