package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicitly enabled by the user; copies remain in shared storage after uninstall. */
internal object RepositoryBackupUi {
    private val worker=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean(false)
    private fun prefs(c:Context)=c.getSharedPreferences("local_git_backup_v1",Context.MODE_PRIVATE)
    private fun root()=File(Environment.getExternalStorageDirectory(),LocalRepositoryBackup.FOLDER)
    private fun permitted()=Build.VERSION.SDK_INT>=30&&Environment.isExternalStorageManager()
    private fun message(result:LocalRepositoryBackup.Result)=when(result){
        LocalRepositoryBackup.Result.CLONED -> "完整克隆成功"
        LocalRepositoryBackup.Result.UPDATED -> "已快进更新"
        LocalRepositoryBackup.Result.CURRENT -> "无新提交"
        LocalRepositoryBackup.Result.LOCAL_CHANGES -> "本地有未提交编辑，已保留；未覆盖"
        LocalRepositoryBackup.Result.DIVERGED -> "分支已分叉，已保留；请手动处理"
        LocalRepositoryBackup.Result.REMOTE_CHANGED -> "远端已更改，停止自动同步"
        LocalRepositoryBackup.Result.BRANCH_CHANGED -> "当前分支已更改，停止自动同步"
        LocalRepositoryBackup.Result.INVALID_DIRECTORY -> "目录已存在但不是有效工作副本，未覆盖"
    }
    private fun successful(r:LocalRepositoryBackup.Result)=r in setOf(
        LocalRepositoryBackup.Result.CLONED,LocalRepositoryBackup.Result.UPDATED,LocalRepositoryBackup.Result.CURRENT)

    private fun retryState(p:SharedPreferences,spec:BackupRepository):RepositoryBackupRetry.State {
        val key=spec.name
        return RepositoryBackupRetry.State(
            successDay=p.getString("success_day_"+key,null)
                ?:RepositoryBackupRetry.legacySuccessDay(p.getLong("last_"+key,0),ZoneId.systemDefault()),
            failureDay=p.getString("failure_day_"+key,null),
            failedAt=p.getLong("failed_at_"+key,0),
            failures=p.getInt("failures_"+key,0))
    }

    private fun update(context:Context,token:String,force:Boolean,report:(()->Unit)?=null):Boolean {
        if(!permitted()||token.isBlank())return false
        val app=context.applicationContext
        val p=prefs(app)
        if(!force&&!p.getBoolean("enabled",false))return false
        if(!busy.compareAndSet(false,true))return false
        val now=System.currentTimeMillis()
        val day=LocalDate.now()
        val eligible=BackupRepository.known.filter{spec->
            RepositoryBackupRetry.due(retryState(p,spec),day,now,force)
        }
        if(eligible.isEmpty()){busy.set(false);return false}
        try {
            worker.execute{
                try{
                    val credentials=LocalRepositoryBackup.githubCredentials(token)
                    for(spec in eligible){
                        val r=runCatching{LocalRepositoryBackup.update(root(),spec,credentials)}
                        val status=r.fold(::message){"失败；已有副本保留。请检查存储权限、网络及私库 PAT。"}
                        val finished=System.currentTimeMillis()
                        val ok=r.getOrNull()?.let(::successful)==true
                        val next=RepositoryBackupRetry.complete(retryState(p,spec),LocalDate.now(),finished,ok)
                        val edit=p.edit().putString("status_"+spec.name,status)
                            .putString("success_day_"+spec.name,next.successDay)
                            .putString("failure_day_"+spec.name,next.failureDay)
                            .putLong("failed_at_"+spec.name,next.failedAt)
                            .putInt("failures_"+spec.name,next.failures)
                        if(ok)edit.putLong("last_"+spec.name,finished)
                        edit.apply()
                        report?.invoke()
                    }
                }finally{busy.set(false);report?.invoke()}
            }
        }catch(e:java.util.concurrent.RejectedExecutionException){busy.set(false);return false}
        return true
    }
    fun auto(context:Context,token:String){update(context,token,false)}

    fun show(activity:Activity,token:String) {
        val context=activity.applicationContext
        val p=prefs(context)
        val panel=LinearLayout(activity).apply{
            orientation=LinearLayout.VERTICAL
            val pad=(16*resources.displayMetrics.density).toInt()
            setPadding(pad,pad,pad,pad)
        }
        panel.addView(TextView(activity).apply{
            text="真实 Git 工作副本（含隐藏 .git 目录）。仅保存在手机共享存储，不上传。\n可在文件管理器直接打开；其他有文件访问权限的应用也可能读取，请妥善保管。"
        })
        val path=TextView(activity).apply{
            setTextIsSelectable(true)
            text=root().absolutePath
        }
        panel.addView(path)
        val status=TextView(activity).apply{setTextIsSelectable(true)}
        panel.addView(status)
        val automatic=CheckBox(activity).apply{
            text="每天打开时更新；失败后下次打开重试"
            isChecked=p.getBoolean("enabled",false)
            setOnCheckedChangeListener{_,checked->p.edit().putBoolean("enabled",checked).apply()}
        }
        panel.addView(automatic)
        val permission=Button(activity).apply{text="授权手机存储"}
        panel.addView(permission)
        val run=Button(activity).apply{text="完整克隆 / 立即更新两个仓库"}
        panel.addView(run)
        val scroll=ScrollView(activity).apply{addView(panel)}
        val dialog=AlertDialog.Builder(activity).setTitle("本地资料来源 · 日记与健康").setView(scroll)
            .setPositiveButton("关闭",null).create()
        fun render(){
            if(activity.isDestroyed||!dialog.isShowing)return
            val currentBusy=busy.get()
            val allowed=permitted()
            permission.isEnabled=Build.VERSION.SDK_INT>=30&&!allowed&&!currentBusy
            run.isEnabled=allowed&&token.isNotBlank()&&!currentBusy
            status.text=buildString{
                if(!allowed)append("需要 Android 11+ 文件管理权限。\n")
                if(token.isBlank())append("请在 My Think 设置添加私库 PAT。\n")
                if(currentBusy)append("正在同步（可能需要几分钟）…\n")
                for(spec in BackupRepository.known){
                    append("\n").append(spec.name).append(" · ")
                    append(if(LocalRepositoryBackup.isReady(root(),spec))"目录存在" else "尚未克隆")
                    append("\n").append(p.getString("status_"+spec.name,"未执行"))
                    val last=p.getLong("last_"+spec.name,0)
                    if(last>0)append("\n上次成功：").append(DateFormat.getDateTimeInstance().format(Date(last)))
                    append("\n")
                }
            }
        }
        permission.setOnClickListener{
            if(Build.VERSION.SDK_INT>=30)runCatching{
                activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+activity.packageName)))
            }.onFailure{Toast.makeText(activity,"请在系统设置授权文件管理权限，返回后重新打开本页",Toast.LENGTH_LONG).show()}
            dialog.dismiss()
        }
        run.setOnClickListener{
            // Pressing the button explicitly authorizes the private repository copies to shared storage.
            p.edit().putBoolean("enabled",automatic.isChecked).apply()
            if(!update(context,token,true){activity.runOnUiThread{render()}})
                Toast.makeText(activity,"当前无法开始同步",Toast.LENGTH_SHORT).show()
            render()
        }
        dialog.show()
        render()
    }
}
