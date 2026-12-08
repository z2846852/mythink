package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.AtomicFile
import android.util.Base64
import android.view.Gravity
import android.widget.*
import com.z2846852.mykit.SecureStore
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.YearMonth
import java.util.concurrent.Executors

/** The gallery owns this UI. An interrupted upload can resume from its compressed local draft. */
internal class GalleryMeals(private val host: Activity, private val changed: () -> Unit) {
    private val io = Executors.newSingleThreadExecutor()
    private val prefs = host.getSharedPreferences("gallery_meals_v1",Activity.MODE_PRIVATE)
    private val queue = AtomicFile(File(host.filesDir,"gallery-meal-pending.json"))
    private val batchQueue=AtomicFile(File(host.filesDir,"gallery-meal-batch.json"))
    private val batchCursor=AtomicFile(File(host.filesDir,"gallery-meal-batch-cursor.json"))
    private var busy = false
    fun hasBatch() = batchQueue.baseFile.exists()
    fun offerBatchResume() {
        if(busy){toast("正在上传，请稍等");return}
        AlertDialog.Builder(host).setTitle("有未完成的批量上传")
            .setMessage("继续前会重新核对照片。照片若移动、修改或不可见，将暂停，不会上传替换后的图。")
            .setNegativeButton("稍后",null).setNeutralButton("放弃未上传部分"){_,_->
                AlertDialog.Builder(host).setTitle("放弃未上传的任务？")
                    .setMessage("只清除手机上的剩余上传队列。系统相册和已上传的餐照都不会删除。")
                    .setNegativeButton("取消",null).setPositiveButton("放弃"){_,_->
                        io.execute{synchronized(BATCH_LOCK){batchQueue.delete();batchCursor.delete()}}
                    }.show()
            }.setPositiveButton("继续"){_,_->submitBatch(emptyList())}.show()
    }
    private fun write(file:AtomicFile,json:JSONObject){
        val stream=file.startWrite()
        try {stream.write(json.toString().toByteArray(Charsets.UTF_8));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    fun submitBatch(photos:List<GalleryMealBatch.Photo>):Boolean {
        if(busy){toast("正在上传，请稍等");return false}
        if(queue.baseFile.exists()){toast("请先在「餐照」重试上次的单张上传");return false}
        if(photos.size>100_000){toast("本次选择超过 10 万张，请缩小范围");return false}
        if(photos.isNotEmpty()&&hasBatch()){toast("请先继续上次的批量上传");return false}
        busy=true
        val progress=android.app.ProgressDialog(host).apply{
            setTitle("上传餐照");setMessage("正在准备…");setCancelable(false)
            setButton(android.content.DialogInterface.BUTTON_NEGATIVE,"暂停"){_,_-> pauseBatch.set(true)}
        }
        pauseBatch.set(false)
        progress.show()
        io.execute {
            var completed=0
            val result=runCatching {
                synchronized(BATCH_LOCK){
                    if(photos.isNotEmpty()){
                        require(!hasBatch()){"有未完成的批量上传"}
                        val list=JSONArray()
                        photos.forEach{p->
                            val zone=ZoneId.systemDefault()
                            val time=if(p.time>0)java.time.Instant.ofEpochMilli(p.time).atZone(zone).toOffsetDateTime()
                                else LocalDateTime.of(p.date,LocalTime.NOON).atZone(zone).toOffsetDateTime()
                            list.put(JSONObject().put("u",p.uri.toString()).put("t",time.toString()).put("k",p.key))
                        }
                        write(batchQueue,JSONObject().put("p",list).put("i",0).put("id",java.util.UUID.randomUUID().toString()))
                    }
                    val batch=JSONObject(batchQueue.readFully().toString(Charsets.UTF_8))
                    val pending=batch.getJSONArray("p")
                    val remote=remote()
                    val id=batch.optString("id","legacy")
                    var i=batch.getInt("i")
                    val cursor=runCatching{JSONObject(batchCursor.readFully().toString(Charsets.UTF_8))}.getOrNull()
                    if(cursor?.optString("id")==id)i=maxOf(i,cursor.getInt("i")).coerceAtMost(pending.length())
                    while(i<pending.length()&&!pauseBatch.get()&&!host.isDestroyed){
                        val p=pending.getJSONObject(i)
                        val uri=Uri.parse(p.getString("u"))
                        require(uri.scheme=="content"){"照片来源已失效"}
                        val time=OffsetDateTime.parse(p.getString("t"))
                        val day=time.toLocalDate()
                        val meal=when(time.hour){in 5..10->meals[0];in 11..14->meals[1];in 17..21->meals[2];else->meals[3]}
                        val current=i+1
                        host.runOnUiThread{if(progress.isShowing)progress.setMessage("正在处理 "+current+"/"+pending.length())}
                        val key=p.optString("k")
                        require(key.isNotBlank()){"旧批次未保存照片身份，请重新选择，避免传错图"}
                        require(key.substringBefore('|')==uri.toString()){"上传队列中的照片身份不匹配"}
                        GalleryExternalAccess.requireMatch(host.contentResolver,listOf(key))
                        val bytes=compress(uri)
                        GalleryExternalAccess.requireMatch(host.contentResolver,listOf(key))
                        saveCache(YearMonth.from(day),remote.upload(day,meal,"",bytes,time))
                        i++;completed++;write(batchCursor,JSONObject().put("id",id).put("i",i))
                    }
                    if(i>=pending.length()){batchQueue.delete();batchCursor.delete()}
                }
            }
            host.runOnUiThread {
                busy=false
                if(host.isDestroyed)return@runOnUiThread
                progress.dismiss();changed()
                result.fold({toast("已处理 "+completed+" 张"+if(hasBatch())"；可继续上次上传" else "")},
                    {toast("已处理 "+completed+" 张；"+(it.message?:"上传失败")+"。未完成部分已留下")})
            }
        }
        return true
    }
    private val pauseBatch=java.util.concurrent.atomic.AtomicBoolean()
    private var pickerDay: LocalDate? = null
    private val names = arrayOf("早餐","午餐","晚餐","加餐")
    private val meals = arrayOf("breakfast","lunch","dinner","snack")
    private fun dp(x: Int) = (x * host.resources.displayMetrics.density).toInt()
    private fun remote() = GalleryMealRemote(host,SecureStore(host,"soul_vault","soul_token_v1").read("pat").orEmpty())
    private fun toast(s: String) = Toast.makeText(host,s,Toast.LENGTH_LONG).show()
    fun close() = io.shutdown()
    private var lastRefresh: YearMonth? = null
    fun refreshDay(day: LocalDate, force: Boolean = true) {
        val month=YearMonth.from(day)
        if(!force && lastRefresh==month)return
        lastRefresh=month
        io.execute {
            runCatching { remote().month(month).also { GalleryMealIndex.days(it);saveCache(month,it) } }
                .onSuccess {host.runOnUiThread {if(!host.isDestroyed)changed()} }
        }
    }
    private fun status(index: JSONObject, day: LocalDate) = runCatching {
        GalleryMealIndex.status(GalleryMealIndex.days(index).optJSONObject(day.toString()))
    }.getOrNull()
    fun cachedStatus(day: LocalDate) = status(cached(YearMonth.from(day)),day)
    private fun cached(month: YearMonth) = runCatching { prefs.getString(month.toString(),null)?.let { JSONObject(it) } }.getOrNull() ?: GalleryMealIndex.newMonth()
    private fun saveCache(month: YearMonth, json: JSONObject) { prefs.edit().putString(month.toString(),json.toString()).apply() }
    fun saveState(out: android.os.Bundle) { pickerDay?.let{out.putString("gallery.meal.picker",it.toString())} }
    fun restoreState(saved: android.os.Bundle?) { pickerDay = saved?.getString("gallery.meal.picker")?.let { LocalDate.parse(it) } }

    fun open(initial: LocalDate) {
        var month = YearMonth.from(initial)
        var selected = initial
        var version = 0
        val panel = LinearLayout(host).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(4),dp(14),dp(4))}
        val nav = LinearLayout(host).apply {gravity=Gravity.CENTER_VERTICAL}
        val title = TextView(host).apply {gravity=Gravity.CENTER;textSize=17f}
        val previous = Button(host).apply{text="‹";contentDescription="上个月"}
        val next = Button(host).apply{text="›";contentDescription="下个月"}
        nav.addView(previous);nav.addView(title,LinearLayout.LayoutParams(0,dp(44),1f));nav.addView(next)
        panel.addView(nav)
        val calendar = LinearLayout(host).apply {orientation=LinearLayout.VERTICAL}
        panel.addView(calendar)
        val detail = TextView(host).apply {setPadding(0,dp(8),0,dp(4));textSize=14f}
        panel.addView(detail)
        val connection = TextView(host).apply {textSize=12f}
        panel.addView(connection)
        val dialog = AlertDialog.Builder(host).setTitle("餐照").setView(ScrollView(host).apply {addView(panel)})
            .setNegativeButton("关闭",null).setNeutralButton("刷新确认",null).setPositiveButton("添加餐照",null).create()
        var index = cached(month)
        fun render() {
            title.text = month.toString()
            calendar.removeAllViews()
            val week = LinearLayout(host)
            listOf("一","二","三","四","五","六","日").forEach { name ->
                week.addView(TextView(host).apply{text=name;gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(27),1f))
            }
            calendar.addView(week)
            val offset = month.atDay(1).dayOfWeek.value - 1
            for (base in 0 until offset + month.lengthOfMonth() step 7) {
                val row = LinearLayout(host)
                repeat(7) { i ->
                    val n = base + i - offset + 1
                    val cell = TextView(host).apply {gravity=Gravity.CENTER;textSize=14f}
                    row.addView(cell,LinearLayout.LayoutParams(0,dp(42),1f))
                    if (n !in 1..month.lengthOfMonth()) return@repeat
                    val date = month.atDay(n)
                    val state = status(index,date)
                    cell.text = badge(n.toString(),state)
                    cell.contentDescription = date.toString()+" "+stateLabel(state)
                    if (date == selected) cell.setBackgroundColor(0x334c9bdd)
                    cell.setOnClickListener { selected=date;render() }
                }
                calendar.addView(row)
            }
            val count=runCatching { GalleryMealIndex.days(index).optJSONObject(selected.toString())?.getJSONArray("p")?.length() }.getOrNull() ?: 0
            detail.text = selected.toString()+" · "+stateLabel(status(index,selected))+(if(count>0)" · "+count+" 张" else "")
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.text = if (queue.baseFile.exists()) "重试上次上传" else "添加餐照"
        }
        fun refresh() {
            val m=month;val request=++version
            connection.text="正在读取私有 MyHealthData…"
            io.execute {
                val result=runCatching { remote().month(m).also { GalleryMealIndex.days(it);saveCache(m,it) } }
                host.runOnUiThread {
                    if(!dialog.isShowing || request!=version)return@runOnUiThread
                    result.onSuccess {
                        index=it;connection.text="红：待 AI 确认　绿：已确认"
                        changed();render()
                    }.onFailure { connection.text=(it.message?:"远端读取失败")+"（上次记录可能过期）" }
                }
            }
        }
        fun shift(n: Long) {month=month.plusMonths(n);selected=month.atDay(1);index=cached(month);render();refresh()}
        previous.setOnClickListener{shift(-1)};next.setOnClickListener{shift(1)}
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{refresh()}
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(busy)return@setOnClickListener
            if(queue.baseFile.exists()) { submit();dialog.dismiss();return@setOnClickListener }
            runCatching {
                pickerDay=selected
                @Suppress("DEPRECATION")
                host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                    addCategory(Intent.CATEGORY_OPENABLE);type="image/*"
                },PICK_PHOTO)
            }.onSuccess{dialog.dismiss()}.onFailure{pickerDay=null;toast("找不到系统照片选择器")}
        }
        render();refresh()
    }

    fun onPicker(uri: Uri?) {
        val day = pickerDay ?: LocalDate.now()
        pickerDay = null
        if (uri != null) add(day,uri)
    }
    fun add(day: LocalDate, uri: Uri, capturedAt: Long = 0, expectedKey: String? = null) {
        if (busy) return
        if (queue.baseFile.exists()) { open(day);toast("请先重试上次未上传的餐照");return }
        if(capturedAt>0)showForm(day,uri,java.time.Instant.ofEpochMilli(capturedAt).atZone(ZoneId.systemDefault()).toLocalDateTime(),expectedKey)
        else {
            io.execute {
                val taken=runCatching {
                    host.contentResolver.openInputStream(uri)?.use { input ->
                        val exif=android.media.ExifInterface(input)
                        exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                            LocalDateTime.parse(it,java.time.format.DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss",java.util.Locale.ROOT))
                        }
                    }
                }.getOrNull()
                host.runOnUiThread {if(!host.isDestroyed&&!host.isFinishing)showForm(day,uri,taken,expectedKey)}
            }
        }
    }
    private fun showForm(fallback:LocalDate,uri:Uri,taken:LocalDateTime?,expectedKey:String?) {
        val form = LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,dp(18),0)}
        val meal = Spinner(host).apply {adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,names)}
        var whenEaten=taken ?: LocalDateTime.of(fallback,LocalTime.now().withSecond(0).withNano(0))
        var mealWasEdited=false
        fun defaultMeal()=when(whenEaten.hour){in 5..10->0;in 11..14->1;in 17..21->2;else->3}
        meal.setSelection(defaultMeal())
        val date=Button(host)
        val clock=Button(host)
        val caption=TextView(host).apply{text=if(taken!=null)"默认使用拍摄时间，点下面可改" else "未找到拍摄时间，已预填，可改"}
        form.addView(caption)
        form.addView(LinearLayout(host).apply{
            addView(date,LinearLayout.LayoutParams(0,dp(48),1f))
            addView(clock,LinearLayout.LayoutParams(0,dp(48),1f))
        })
        fun renderTime(){
            date.text=whenEaten.toLocalDate().toString()
            clock.text=whenEaten.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        }
        date.setOnClickListener {
            android.app.DatePickerDialog(host,{_,year,month,day->
                whenEaten=LocalDateTime.of(LocalDate.of(year,month+1,day),whenEaten.toLocalTime())
                renderTime()
            },whenEaten.year,whenEaten.monthValue-1,whenEaten.dayOfMonth).show()
        }
        clock.setOnClickListener {
            val before=defaultMeal()
            android.app.TimePickerDialog(host,{_,hour,minute->
                mealWasEdited=mealWasEdited || meal.selectedItemPosition!=before
                whenEaten=LocalDateTime.of(whenEaten.toLocalDate(),LocalTime.of(hour,minute))
                if(!mealWasEdited)meal.setSelection(defaultMeal())
                renderTime()
            },whenEaten.hour,whenEaten.minute,true).show()
        }
        renderTime()
        val note = EditText(host).apply{hint="食材或份量（可不填）";filters=arrayOf(android.text.InputFilter.LengthFilter(160))}
        form.addView(meal);form.addView(note)
        AlertDialog.Builder(host).setTitle("保存餐照")
            .setMessage("只上传压缩图到私有 MyHealthData，原图不上传。")
            .setView(form).setNegativeButton("取消",null).setPositiveButton("保存并上传"){_,_->
                val kind=meals[meal.selectedItemPosition.coerceIn(0,meals.lastIndex)]
                val remark=note.text.toString().trim()
                val recorded=whenEaten.atZone(ZoneId.systemDefault()).toOffsetDateTime()
                submit {
                    val keys=expectedKey?.let{listOf(it)}.orEmpty()
                    GalleryExternalAccess.requireMatch(host.contentResolver,keys)
                    val jpeg=compress(uri)
                    GalleryExternalAccess.requireMatch(host.contentResolver,keys)
                    val data=JSONObject().put("d",recorded.toLocalDate().toString()).put("m",kind).put("n",remark).put("t",recorded.toString())
                        .put("jpg",Base64.encodeToString(jpeg,Base64.NO_WRAP))
                    val stream=queue.startWrite()
                    try { stream.write(data.toString().toByteArray(Charsets.UTF_8));queue.finishWrite(stream) }
                    catch(e:Exception){queue.failWrite(stream);throw e}
                }
            }.show()
    }
    private fun submit(prepare: () -> Unit = {}) {
        if(busy)return
        busy=true;toast("正在上传餐照…")
        io.execute {
            val result=runCatching {
                prepare()
                val draft=JSONObject(queue.readFully().toString(Charsets.UTF_8))
                val day=LocalDate.parse(draft.getString("d"))
                val index=remote().upload(day,draft.getString("m"),draft.getString("n"),Base64.decode(draft.getString("jpg"),Base64.DEFAULT),draft.optString("t").takeIf { it.isNotBlank() }?.let { OffsetDateTime.parse(it) })
                saveCache(YearMonth.from(day),index)
                queue.delete()
                day
            }
            host.runOnUiThread {
                busy=false
                if(host.isDestroyed)return@runOnUiThread
                result.onSuccess { day -> changed();toast("餐照已上传 · "+stateLabel(cachedStatus(day))) }
                    .onFailure { toast((it.message?:"上传失败")+(if(queue.baseFile.exists())"；已保留压缩图，可在「餐照」重试" else "；未上传")) }
            }
        }
    }
    private fun compress(uri: Uri): ByteArray {
        val src=GalleryOriginalImage.decode(host.contentResolver,uri).bitmap
        try {
            for (edge in listOf(1280,1024,896,720,576,448)) {
                val scale=minOf(1.0,edge.toDouble()/maxOf(src.width,src.height))
                val resized=Bitmap.createScaledBitmap(src,(src.width*scale).toInt().coerceAtLeast(1),(src.height*scale).toInt().coerceAtLeast(1),true)
                try {
                    for(quality in listOf(86,76,65,54)){
                        val out=ByteArrayOutputStream()
                        check(resized.compress(Bitmap.CompressFormat.JPEG,quality,out))
                        if(out.size() in 1..GalleryMealIndex.MAX_IMAGE)return out.toByteArray()
                    }
                } finally { if(resized!==src)resized.recycle() }
            }
            error("餐照无法压缩到 200 KB 内")
        } finally {src.recycle()}
    }
    companion object {
        private val BATCH_LOCK=Any()
        const val PICK_PHOTO=7195
        fun badge(text: String,state: String?): CharSequence {
            if(state==null)return text
            val color=if(state==GalleryMealIndex.CONFIRMED)0xff68d99c.toInt() else 0xfffa7a7a.toInt()
            return android.text.SpannableString(text+" ●").apply {
                setSpan(android.text.style.ForegroundColorSpan(color),length-1,length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        fun stateLabel(state: String?) = when(state){GalleryMealIndex.CONFIRMED->"AI 已确认";GalleryMealIndex.PENDING->"待 AI 确认";else->"无餐照"}
    }
}
