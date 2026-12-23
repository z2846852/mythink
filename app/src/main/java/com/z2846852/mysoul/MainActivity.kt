package com.z2846852.mysoul

import android.app.Activity
import net.cachapa.expandablelayout.ExpandableLayout
import android.app.AlertDialog
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowInsets
import android.os.Build
import com.z2846852.mykit.FourQuadrantCalendar
import com.z2846852.mykit.UpdateConfig
import com.z2846852.mykit.UpdateManager
import com.z2846852.mykit.UploadActionBar
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.*
import com.z2846852.mykit.SecureStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Counts only visible repositories; missing registry data is not zero pending work. */
internal data class HomeDevSummary(val total:Int,val cached:Int,val registered:Int,val pending:Int,
    val failed:Int,val running:Int,val readErrors:Int){
    companion object{
        fun from(rows:List<CachedRepo?>):HomeDevSummary{
            val known=rows.filterNotNull().map{it.overview}
            val registered=known.mapNotNull{it.requirements}
            fun states(o:RepoOverview)=listOf(DashboardStatus.runLabel(o.build,o.buildNote),DashboardStatus.runLabel(o.test,o.testNote))
            return HomeDevSummary(rows.size,known.size,registered.size,registered.sumOf{it.pending},
                known.count{"失败" in states(it)},known.count{states(it).any{s->s=="运行中"||s=="排队中"}},
                known.count{it.releaseError!=null||it.requirementsNote=="读取失败"||"读取失败" in states(it)})
        }
    }
}

class MainActivity:Activity() {
    private val executor=Executors.newSingleThreadExecutor()
    private lateinit var body:LinearLayout
    private var diaryChrome:LinearLayout?=null
    private val prefs by lazy{getSharedPreferences("soul",MODE_PRIVATE)}
    private val archive by lazy{Archive(this)}
    private val vault by lazy{SecureStore(this,"soul_vault","soul_token_v1")}
    private val updater by lazy{UpdateManager(this,UpdateConfig(
        repository="z2846852/mythink",tagPrefix="v0.1.",apkAsset="MyThink-release.apk",
        manifestAsset="MyThink-updates.json",requiresToken=false,preferSystemInstaller=true))}
    private val colors=SoulColors
    private var syncRunning=false
    private var syncStatus:TextView?=null
    private var syncAction:UploadActionBar?=null
    private var syncFilter="待上传"
    private var syncPage=0
    private var screen=0
    @Volatile private var generation=0
    private var diaryPage=1
    private var diaryRepo=""
    private var token=""
    private val featureUsage by lazy{ThinkFeatureUsage.get(this)}
    private var vaultError=""
    private var owner="z2846852"
    private val tabs=listOf("时间线","","日记","认知","","财务","茧房","TXT")
    private val txtWorker = Executors.newFixedThreadPool(2)
    private var txtSource: TxtSource? = null
    private var txtPage: TxtShelfPage? = null
    private val bootApp get()=application as ThinkApp
    private var bootUiBuilt=false
    override fun onCreate(state:Bundle?){
        bootApp.phase="恢复界面状态"
        val discardState=bootApp.discardSavedState()
        super.onCreate(if(discardState)null else state)
        val requestedTab=intent.getStringExtra(ThinkTabChrome.MAIN_EXTRA)?.takeIf { it.startsWith("main:") && ThinkLastTab.valid(it) }
        val requestedSettings=intent.getStringExtra(ThinkTabChrome.SETTINGS_EXTRA)?.takeIf(ThinkLastTab::valid)
        val lastEntry=if(discardState) ThinkLastTab.main(0) else requestedTab ?: if(requestedSettings!=null) ThinkLastTab.main(0) else ThinkLastTab.read(this)
        bootApp.phase="读取更新版本"
        val oldVersionPrefs=getSharedPreferences("mykit-update-z2846852:mysoul",MODE_PRIVATE)
        val nextVersionPrefs=getSharedPreferences("mykit-update-z2846852:mythink",MODE_PRIVATE)
        if(!nextVersionPrefs.contains("observed_version")){
            oldVersionPrefs.getString("observed_version",null)
                ?.takeIf{it.matches(Regex("""0[.]1[.]\d+"""))}
                ?.let{nextVersionPrefs.edit().putString("observed_version",it).commit()}
        }
        updater.recordInstalledVersion()
        bootApp.phase="恢复后台任务"
        WelfareSyncJobs.restore(this)
        MonthlyReviewReminder.schedule(this)
        runCatching{DiaryReminder.schedule(this)}
        bootApp.phase="读取本机设置"
        owner=prefs.getString("owner","z2846852")?:"z2846852"
        diaryRepo=prefs.getString("diary_repo","")?:""
        try{token=vault.read("pat")?:""}catch(e:Exception){vaultError="凭据无法解密，请在设置重新录入。"}
        // This migration only removes regenerable GitHub response files, not personal records.
        executor.execute{archive.purgeLegacyApiCaches()}
        bootApp.phase="加载首页"
        try{
            val special=intent.getBooleanExtra(MonthlyReviewReminder.EXTRA,false)||intent.getBooleanExtra("open_diary",false)
            show(if(intent.getBooleanExtra(MonthlyReviewReminder.EXTRA,false))3 else if(intent.getBooleanExtra("open_diary",false))2 else ThinkLastTab.mainIndex(lastEntry))
            bootUiBuilt=true
            if(!special&&state==null&&!discardState&&requestedSettings==null){
                when(lastEntry){
                    ThinkLastTab.GALLERY->openGallery()
                    ThinkLastTab.COMPUTER->ThinkTabChrome.open(this,ThinkLastTab.COMPUTER)
                    ThinkLastTab.BACKUP->openBackup()
                }
            }
            intent.removeExtra(ThinkTabChrome.MAIN_EXTRA)
            intent.removeExtra(ThinkTabChrome.SETTINGS_EXTRA)
            if(requestedSettings!=null) settings(requestedSettings)
        }catch(error:RuntimeException){
            runCatching{bootApp.record(error)}
            val fallback=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL
                setPadding(dp(22),dp(34),dp(22),dp(22))
                setBackgroundColor(colors.bg)
            }
            label(fallback,"首页没能打开",22f)
            label(fallback,"没有清除日记或设置。可查看本机错误日志，或重试。",15f)
            button(fallback,"更新与错误日志"){bootApp.showDiagnostics(this)}
            button(fallback,"重试打开"){recreate()}
            setContentView(fallback)
        }
    }
    override fun onPostResume(){
        super.onPostResume()
        if(bootUiBuilt){
            bootApp.uiReady()
            if(intent.getBooleanExtra(MonthlyReviewReminder.EXTRA,false)){
                intent.removeExtra(MonthlyReviewReminder.EXTRA);show(3);openMonthlyReview()
            }else if(runCatching{MonthlyReviewStore(this).firstReminder()}.getOrDefault(false)){
                AlertDialog.Builder(this).setTitle("月度认知复盘待完成")
                    .setMessage("请完成本人回答，再独立触发 AI 分析。未完成会持续提示。")
                    .setPositiveButton("开始复盘"){_,_->show(3);openMonthlyReview()}
                    .setNegativeButton("稍后",null).show()
            }
            runCatching{MonthlyReviewReminder.update(this)}
            if(android.os.Build.VERSION.SDK_INT>=33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean("diary_notification_requested",false)){
                prefs.edit().putBoolean("diary_notification_requested",true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),9286)
            }
        }
    }
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus && bootUiBuilt){
            IngestRuntime.resumeOptedIn(this){hasWindowFocus() && !isFinishing && !isDestroyed}
        }
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent);setIntent(intent)
        val next=intent.getStringExtra(ThinkTabChrome.MAIN_EXTRA)
        val from=intent.getStringExtra(ThinkTabChrome.SETTINGS_EXTRA)?.takeIf(ThinkLastTab::valid)
        intent.removeExtra(ThinkTabChrome.MAIN_EXTRA)
        intent.removeExtra(ThinkTabChrome.SETTINGS_EXTRA)
        if(intent.getBooleanExtra("open_diary",false)&&screen!=2)show(2)
        else if(next?.startsWith("main:")==true&&ThinkLastTab.valid(next))openFeatureTab(ThinkLastTab.mainIndex(next))
        if(from!=null)settings(from)
    }
    private fun openBackup(){ThinkTabChrome.open(this,ThinkLastTab.BACKUP)}
    private fun openGallery(){
        featureUsage.record(ThinkFeature.ALBUM)
        ThinkTabChrome.open(this,ThinkLastTab.GALLERY)
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun shape(color:Int,radius:Int=16,border:Int?=null)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(radius).toFloat();if(border!=null)setStroke(dp(1),border)
    }
    private fun label(parent:LinearLayout,s:String,size:Float=15f):TextView=TextView(this).apply{
        text=s;textSize=size;setTextColor(if(size>=19)colors.text else colors.muted)
        if(size>=19)setTypeface(typeface,Typeface.BOLD)
        setPadding(0,dp(6),0,dp(6));setTextIsSelectable(true);parent.addView(this)
    }
    private fun button(parent:LinearLayout,s:String,act:()->Unit)=Button(this).apply{
        text=s;isAllCaps=false;setTextColor(colors.text);textSize=14f;minHeight=dp(48)
        background=shape(colors.panel,14,colors.line)
        setPadding(dp(12),dp(9),dp(12),dp(9));setOnClickListener{act()}
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6);bottomMargin=dp(6)})
    }
    private fun card(parent:LinearLayout,accent:Int=colors.line):LinearLayout=LinearLayout(this).apply{
        orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(10),dp(14),dp(10));background=shape(colors.panel,16,accent)
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6);bottomMargin=dp(6)})
    }
    private fun actionCard(parent:LinearLayout,title:String,desc:String,accent:Int,action:()->Unit){
        val c=card(parent,accent);label(c,title,19f).setTextColor(accent);label(c,desc)
        c.isClickable=true;c.isFocusable=true;c.contentDescription=title+" "+desc;c.setOnClickListener{action()}
        // The card is the accessible touch target.
        for(i in 0 until c.childCount)(c.getChildAt(i) as? TextView)?.setTextIsSelectable(false)
    }
    private fun show(n:Int){
        txtPage?.close();txtPage=null
        screen=n;generation++;syncStatus=null;syncAction=null;diaryChrome=null
        if(hasWindowFocus())ThinkLastTab.save(this,ThinkLastTab.main(n))
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(colors.bg)}
        root.setOnApplyWindowInsetsListener{v,insets->
            if(Build.VERSION.SDK_INT>=30){
                val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side=if(n==1)8 else 16
                v.setPadding(dp(side)+bars.left,dp(if(n==1)4 else 8)+bars.top,dp(side)+bars.right,dp(if(n==1)4 else 8)+bars.bottom)
            }else{
                @Suppress("DEPRECATION")
                val side=if(n==1)8 else 16
                v.setPadding(dp(side)+insets.systemWindowInsetLeft,dp(if(n==1)4 else 8)+insets.systemWindowInsetTop,dp(side)+insets.systemWindowInsetRight,dp(if(n==1)4 else 8)+insets.systemWindowInsetBottom)
            }
            insets
        }
        val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        if(n==2){
            val inBook=diaryBook!=null
            if(inBook){
                header.addView(diaryTap("‹","返回书架",24f){diaryBack()},LinearLayout.LayoutParams(dp(40),dp(48)))
                val title=diaryText(diaryBook.orEmpty(),22f,colors.text,true).apply{gravity=Gravity.CENTER_VERTICAL}
                header.addView(title,LinearLayout.LayoutParams(0,dp(48),1f))
                root.addView(header)
            }else root.addView(ThinkTabChrome.header(this,"日记",{settings()},{updater.checkAndUpdate()}))
            diaryChrome=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            root.addView(diaryChrome)
        }else if(n==0){
            val title=diaryText("My Think",21f,colors.text,true).apply{gravity=Gravity.CENTER_VERTICAL}
            header.addView(title,LinearLayout.LayoutParams(0,dp(48),1f))
            header.addView(diaryTap("福利","打开福利清单",14f,colors.purple){openWelfare()},LinearLayout.LayoutParams(dp(48),dp(48)))
            header.addView(diaryTap("设置","设置",14f){settings()},LinearLayout.LayoutParams(dp(52),dp(48)))
            header.addView(diaryTap("更新","检查并更新 My Think",14f){updater.checkAndUpdate()},LinearLayout.LayoutParams(dp(52),dp(48)))
            root.addView(header)
        }else if(n!=7){
            val heading=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            label(heading,when(n){4->"同步";6->"茧房";else->tabs[n]},27f)
            label(heading,if(n==4)"个人记录同步" else "MY THINK / "+listOf("","","DIARY","BRAIN","","FINANCE","EXPLORE")[n],11f)
            header.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
            val settings=TextView(this).apply{text="设置";textSize=14f;setTextColor(colors.muted);gravity=Gravity.CENTER;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(colors.panel,14,colors.line);setOnClickListener{settings()}}
            if(n==3)header.addView(diaryTap("福利清单","打开福利清单",14f,colors.purple){openWelfare()},LinearLayout.LayoutParams(dp(72),dp(48)))
            header.addView(settings)
            header.addView(diaryTap("更新","检查并更新 My Think",14f){updater.checkAndUpdate()},LinearLayout.LayoutParams(dp(52),dp(48)))
            root.addView(header)
        }
        // Same compact installed-version row as My Plan; keep book reading immersive.
        if(n!=7&&(n!=2||diaryBook==null)){
            root.addView(ThinkTabChrome.version(this,updater),LinearLayout.LayoutParams(-1,-2))
        }
        val scroll=ScrollView(this).apply{isFillViewport=true;clipToPadding=n==2;isVerticalScrollBarEnabled=n!=1&&n!=2}
        body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(0,dp(if(n==1)0 else 6),0,dp(if(n==1)4 else 10))}
        if(n==6||n==7)root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        else {scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))}
        val nav=ThinkTabChrome.navigation(this,ThinkLastTab.main(n)){next->
            when(next){
                ThinkLastTab.GALLERY->openGallery()
                ThinkLastTab.BACKUP->openBackup()
                else->openFeatureTab(ThinkLastTab.mainIndex(next))
            }
        }
        if(n!=2||diaryBook==null)root.addView(nav)
        setContentView(root);root.requestApplyInsets()
        when(n){
            0->home();2->diary();3->brain();4->sync();5->finance();6->horizon()
            7->{
                if (token.isNotBlank() && txtSource == null) txtSource = DiaryRemote(applicationContext,token,bootApp.txtShelfCache.session())
                txtPage = TxtShelfPage(this,body,nav,txtSource,txtWorker,{settings()}).also { it.open() }
            }
        }
    }
    private fun openFeatureTab(next:Int){
        ThinkFeature.forTabEntry(screen,next)?.let(featureUsage::record)
        show(next)
    }
    private var timelineScope="全部日期"
    private var timelineKind="全部"
    private var timelinePage=0

    private fun openThisDayReplay(){
        featureUsage.record(ThinkFeature.THIS_DAY)
        val gallery=DiaryPhotoGallery(this,prefs,diaryExecutor)
        ThisDayReplay.open(this,diaryExecutor,diaryStore,gallery,
            requestPhotos={refresh->
                photoPermissionAction=refresh
                requestPermissions(gallery.permissions(),6181)
            },
            openDiary={entry->
                val book=runCatching{diaryStore.read(entry.book)}.getOrNull()
                if(book==null||diaryRunning||diaryFlush!=null||
                    entry.section !in DiaryFormat.parse(book.draft).sections){
                    toast("日记已变化，请重新打开回放")
                }else editDiary(book,entry.section,startEditing=false,returnScreen=0)
            },
            openPhotos={date->diaryPhotos(date.toString()){ }})
    }

    private fun home(){
        val g=generation
        val today=java.time.LocalDate.now()
        val version=packageManager.getPackageInfo(packageName,0).versionName?:"?"
        val kindNames=listOf("全部","日记","认知","实验","财务","照片关联")
        actionCard(body,"那年今日","播放往年同一天的日记片段与照片",colors.purple){openThisDayReplay()}
        val scopes=mutableListOf("全部日期","那年今日","无日期")
        val filters=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        body.addView(filters)
        val period=diaryTap(timelineScope,"选择时间范围",14f){}
        val category=diaryTap(timelineKind,"选择记录类型",14f){}
        filters.addView(period,LinearLayout.LayoutParams(0,dp(48),1f))
        filters.addView(category,LinearLayout.LayoutParams(0,dp(48),1f))
        filters.addView(diaryTap("选日","按日期查看照片",14f){
            android.app.DatePickerDialog(this,{_,y,m,d->
                diaryPhotos(java.time.LocalDate.of(y,m+1,d).toString()){if(!isDestroyed&&screen==0)show(0)}
            },today.year,today.monthValue-1,today.dayOfMonth).show()
        },LinearLayout.LayoutParams(dp(54),dp(48)))
        filters.addView(diaryTap("同步","个人记录同步",14f){show(4)},LinearLayout.LayoutParams(dp(54),dp(48)))
        val status=diaryText("正在整理本地人生记录…",12f,colors.muted)
        status.setPadding(dp(4),dp(4),dp(4),dp(8));body.addView(status)
        val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        body.addView(list)
        val currentFinance=financeOld.toList()
        executor.execute{
            val items=mutableListOf<SoulTimeline.Item>()
            val errors=mutableListOf<String>()
            val books=runCatching{diaryStore.books()}
            books.onFailure{errors.add("日记")}
            val bookList=books.getOrDefault(emptyList())
            runCatching{
                val entries=DiaryIndex.entries(bookList.associate{it.name to it.draft})
                for(e in entries){
                    val book=bookList.firstOrNull{it.name==e.book}?:continue
                    val section=e.section
                    val excerpt=e.body.trim().replace(Regex("\\s+")," ").take(120)
                    items.add(SoulTimeline.Item(e.date,"日记",e.title,book.name+" · "+excerpt){
                        if(diaryRunning||diaryStore.read(book.name)!=book){toast("日记已变化，请刷新时间线");return@Item}
                        diaryBook=book.name;diaryVolume=section.volume;diaryQuery=""
                        editDiary(book,section,startEditing=true,returnScreen=0)
                    })
                }
            }.onFailure{errors.add("日记索引")}
            runCatching{
                for(event in archive.entries("belief")){
                    val payload=event.getJSONObject("payload")
                    val date=runCatching{java.time.Instant.parse(event.optString("captured_at")).atZone(java.time.ZoneId.systemDefault()).toLocalDate()}.getOrNull()
                    val title=payload.optString("topic").ifBlank{"未命名观点"}
                    val belief=payload.optString("belief")
                    val reason=payload.optString("reason")
                    items.add(SoulTimeline.Item(date,"认知",title,belief.take(120)){
                        AlertDialog.Builder(this).setTitle(title).setMessage(belief+"\n\n证据 / 修正原因："+reason.ifBlank{"未填写"}).setPositiveButton("关闭",null).show()
                    })
                }
            }.onFailure{errors.add("认知")}
            runCatching{
                for(event in archive.entries("experiment")){
                    val record=ExperimentRecord.parse(event.getJSONObject("payload"))
                    val date=runCatching{java.time.Instant.parse(event.optString("captured_at")).atZone(java.time.ZoneId.systemDefault()).toLocalDate()}.getOrNull()
                    items.add(SoulTimeline.Item(date,"实验",record.title,record.summary().take(120)){
                        AlertDialog.Builder(this).setTitle(record.title).setMessage(record.detail()).setPositiveButton("关闭",null).show()
                    })
                }
            }.onFailure{errors.add("实验")}
            runCatching{
                val book=bookList.firstOrNull{it.name=="杂记"}
                val current=book?.let{FinanceDiary.extract(it.draft,if(it.pending)"本地未同步草稿" else "本地 blob "+it.sha.take(8),DiaryJotInbox.financeTargets(runCatching{diaryStore.jots()}.getOrDefault(emptyList())))}.orEmpty()
                for(e in FinanceDiary.merge(current,currentFinance)){
                    items.add(SoulTimeline.Item(e.date,"财务",if(e.planned)"计划 · "+e.section else e.section,e.text.take(120)){financeEvidence(e)})
                }
            }.onFailure{errors.add("财务")}
            runCatching{
                // Only dates explicitly associated on this phone; no MediaStore scan or automatic upload.
                for((key,value) in prefs.all){
                    if(!key.startsWith("diary/photos/")||value !is Set<*>||value.isEmpty())continue
                    val day=runCatching{java.time.LocalDate.parse(key.removePrefix("diary/photos/"))}.getOrNull()?:continue
                    items.add(SoulTimeline.Item(day,"照片关联",value.size.toString()+" 张本地照片引用","点击查看当天及前后日期；原图是否仍可访问需实际读取"){
                        diaryPhotos(day.toString()){if(!isDestroyed&&screen==0)show(0)}
                    })
                }
            }.onFailure{errors.add("照片关联")}
            runOnUiThread{
                if(g!=generation||screen!=0||isDestroyed)return@runOnUiThread
                scopes.addAll(items.mapNotNull{it.date?.year}.distinct().sortedDescending().map{it.toString()+" 年"})
                if(timelineScope !in scopes){timelineScope="全部日期";timelinePage=0}
                fun render(reset:Boolean=false){
                    if(reset)timelinePage=0
                    period.text=timelineScope+" ▾";category.text=timelineKind+" ▾"
                    val days=SoulTimeline.group(items,timelineScope,timelineKind,today)
                    val pageCount=((days.size+19)/20).coerceAtLeast(1)
                    timelinePage=timelinePage.coerceIn(0,pageCount-1)
                    list.removeAllViews()
                    status.text="本地 · "+days.sumOf{it.value.size}+" 条记录 · "+days.size+" 个日期组 · v"+version+
                        if(errors.isEmpty())"" else " · 读取异常："+errors.distinct().joinToString("、")
                    if(days.isEmpty())label(list,"暂无匹配记录。日记可同步，相册可按日期查找。",13f)
                    for(day in days.drop(timelinePage*20).take(20)){
                        val date=day.key
                        val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),dp(12),0,dp(4))}
                        header.addView(diaryText(date?.toString()?:"日期未知",18f,colors.text,true),LinearLayout.LayoutParams(0,-2,1f))
                        if(date!=null)header.addView(diaryTap("照片","查看 "+date+" 的照片",13f){diaryPhotos(date.toString()){if(!isDestroyed&&screen==0)show(0)}},LinearLayout.LayoutParams(dp(54),dp(48)))
                        list.addView(header)
                        for(item in day.value){
                            val accent=when(item.kind){"日记"->colors.green;"认知"->colors.purple;"实验"->colors.green;"财务"->colors.amber;else->colors.blue}
                            val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(52);setPadding(dp(4),dp(6),dp(4),dp(6));isFocusable=true
                                val v=android.util.TypedValue()
                                if(theme.resolveAttribute(android.R.attr.selectableItemBackground,v,true)&&v.resourceId!=0)setBackgroundResource(v.resourceId)
                                setOnClickListener{item.open()}}
                            val text=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),0,dp(6),0)}
                            text.addView(diaryText(item.kind+" · "+item.title,14f,accent,true).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
                            text.addView(diaryText(item.detail,12f,colors.muted).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
                            row.addView(View(this).apply{setBackgroundColor(accent)},LinearLayout.LayoutParams(dp(3),dp(30)))
                            row.addView(text,LinearLayout.LayoutParams(0,-2,1f))
                            row.addView(diaryText("›",20f,colors.muted),LinearLayout.LayoutParams(dp(20),-2))
                            list.addView(row);diaryLine(list)
                        }
                    }
                    if(pageCount>1){
                        val nav=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
                        nav.addView(diaryTap("上一页","上一页"){if(timelinePage>0){timelinePage--;render()}}.apply{isEnabled=timelinePage>0},LinearLayout.LayoutParams(0,dp(48),1f))
                        nav.addView(diaryText((timelinePage+1).toString()+"/"+pageCount,13f,colors.muted))
                        nav.addView(diaryTap("下一页","下一页"){if(timelinePage+1<pageCount){timelinePage++;render()}}.apply{isEnabled=timelinePage+1<pageCount},LinearLayout.LayoutParams(0,dp(48),1f));list.addView(nav)
                    }
                    label(list,"照片仅列出本地已关联日期；财务为日记原始证据，计划不当作实际资产。",11f)
                }
                period.setOnClickListener{AlertDialog.Builder(this).setTitle("时间范围").setItems(scopes.toTypedArray()){_,i->timelineScope=scopes[i];render(true)}.show()}
                category.setOnClickListener{AlertDialog.Builder(this).setTitle("记录类型").setItems(kindNames.toTypedArray()){_,i->timelineKind=kindNames[i];render(true)}.show()}
                render()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun exportDevMigration(){
        AlertDialog.Builder(this).setTitle("迁移到 My Dev")
            .setMessage("导出隐藏仓库、排序、Workflow 配置、反馈与正式需求的本地草稿。不包含 PAT、日记、相册、财务或认知数据。请保存到本机，导入后可删除文件；原草稿不会删除。")
            .setNegativeButton("取消",null).setPositiveButton("选择保存位置"){_,_->
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
                    addCategory(Intent.CATEGORY_OPENABLE);type="application/json";putExtra(Intent.EXTRA_TITLE,"MyDev-migration.json")
                },7102)
            }.show()
    }
    @Deprecated("Android activity result API")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==7314){
            if(resultCode==RESULT_OK)data?.data?.let{atlasViewer?.load(it)}
            return
        }
        if(requestCode!=7102||resultCode!=RESULT_OK)return
        val uri=data?.data?:return
        val account=owner
        val snapshot=prefs.all.toMap()
        executor.execute{
            val result=runCatching{
                val repo="[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"
                val draft=Regex("(requirement-draft|feedback-inbox)/"+repo)
                val configuration=Regex(repo+"/(build|test|order)")
                val entries=JSONObject()
                for((key,value) in snapshot){
                    if(!(key=="dev_sort_recent"||key=="dev_bulk_excluded/"+account.lowercase(java.util.Locale.ROOT)||draft.matches(key)||configuration.matches(key)))continue
                    when(value){
                        is Set<*>->entries.put(key,JSONArray(value.toList()))
                        is String,is Boolean,is Int->entries.put(key,value)
                        else->error("开发设置类型无效")
                    }
                }
                val bytes=JSONObject().put("schema_version",1).put("account",account).put("entries",entries).toString(2).toByteArray(Charsets.UTF_8)
                require(bytes.size<=16*1024*1024){"迁移文件过大，请先处理部分草稿"}
                contentResolver.openOutputStream(uri,"wt")?.use{it.write(bytes)}?:error("无法写入所选文件")
                entries.length()
            }
            runOnUiThread{if(!isDestroyed)result.onSuccess{toast("已导出 "+it+" 项；请在 My Dev 设置中导入")}.onFailure{toast(it.message?:"导出失败")}}
        }
    }

    private var financeOld=emptyList<FinanceDiary.Evidence>()
    private var financeBusy=false
    private var financeMessage=""
    private var financeLimit=40
    private var financeHistoryPage=1
    private var financeLegacyOpen=false

    private fun finance(){
        label(body,"财务",25f)
        
        val book=runCatching{diaryStore.read("杂记")}.getOrNull()
        financeSyncControls(book?.pending==true)
        if(book==null){
            label(body,"尚无本地杂记，请先下拉日记。")
            button(body,"打开日记"){openFeatureTab(2)}
        }
        if(book!=null)financeLedgerPanel(book)
        val legacy=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        legacy.visibility=if(financeLegacyOpen)View.VISIBLE else View.GONE
        button(body,"旧财务原文与 Git 历史"){
            financeLegacyOpen=!financeLegacyOpen
            legacy.visibility=if(financeLegacyOpen)View.VISIBLE else View.GONE
        }
        body.addView(legacy,LinearLayout.LayoutParams(-1,-2))
        val current=book?.let{FinanceDiary.extract(it.draft,if(it.pending)"本地未同步草稿" else "本地 blob "+it.sha.take(8),DiaryJotInbox.financeTargets(runCatching{diaryStore.jots()}.getOrDefault(emptyList())))}.orEmpty()
        val all=FinanceDiary.merge(current,financeOld)
        label(legacy,"当前存单候选",19f)
        val deposits=FinanceDiary.deposits(current).sortedBy{it.maturity}
        if(deposits.isEmpty())label(legacy,"未找到明确的利率与到期日。未知不按零处理。")
        for(d in deposits){
            val c=card(legacy)
            val principal=d.principal?.stripTrailingZeros()?.toPlainString()?.plus(" 元")?:"本金未知"
            label(c,d.bank+" · "+d.annualRate.stripTrailingZeros().toPlainString()+"% · "+principal,19f)
            val days=java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(),d.maturity)
            label(c,"到期 "+d.maturity+" · "+if(days<0)"日期已过（兑付状态未知）" else "剩 "+days+" 天")
            button(c,"查看原始记录"){financeEvidence(d.source)}
        }
        label(legacy,"资产与余额候选",19f)
        label(legacy,"仅识别带金额的历史语句，含消费或收入的可能性；不同统计口径不合计、不计算收益。",13f)
        val candidates=FinanceDiary.balanceCandidates(all)
        if(candidates.isEmpty())label(legacy,"暂无可识别的日期与金额候选")
        for(e in candidates.take(financeLimit)){
            val t=label(legacy,e.date.toString()+" · "+e.text,14f)
            t.setTextIsSelectable(false);t.setOnClickListener{financeEvidence(e)}
        }
        if(candidates.size>financeLimit)button(legacy,"查看更多资产候选"){financeLimit+=40;show(5)}
        label(legacy,"历史版本",19f)
        label(legacy,"按 Git 提交选取旧版杂记，重复记录不会当作新收入。当前会话已追加 "+financeOld.size+" 条历史候选。",13f)
        if(financeMessage.isNotBlank())label(legacy,financeMessage,13f)
        button(legacy,if(financeBusy)"读取中…" else "选择 Git 历史版本"){if(!financeBusy)financeHistory(financeHistoryPage)}
        if(financeOld.isNotEmpty())button(legacy,"清空历史候选（不删除日记）"){financeOld=emptyList();financeMessage="已清空本次历史候选";show(5)}
        label(legacy,"财务证据 · "+all.size+" 条",19f)
        for(e in all.take(financeLimit)){
            val t=label(legacy,(e.date?.toString()?:"日期未知")+(if(e.planned)" · 计划" else "")+" · "+e.text,13f)
            t.setTextIsSelectable(false);t.setOnClickListener{financeEvidence(e)}
        }
        if(all.size>financeLimit)button(legacy,"查看更多财务证据"){financeLimit+=40;show(5)}
    }

    private fun financeSyncControls(pending:Boolean){
        val busy=diaryRunning||diaryFlush!=null
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        body.addView(row,LinearLayout.LayoutParams(-1,-2))
        fun action(text:String,description:String,run:()->Unit){
            val control=diaryTap(text,description,14f,if(busy)colors.muted else colors.blue,run)
            control.isEnabled=!busy
            row.addView(control,LinearLayout.LayoutParams(0,dp(48),1f))
        }
        action("↓ 下拉","仅拉取日记，保留本地草稿"){diaryPull()}
        action(if(pending)"↑↓ 同步（待上传）" else "↑↓ 同步","上传本地变更并拉取日记"){diarySync(refreshFinance=true)}
        if(diaryRunning){
            val progress=android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
                isIndeterminate=true;contentDescription="日记操作正在执行"
            }
            body.addView(progress,LinearLayout.LayoutParams(-1,dp(8)))
        }
        if(diaryStatus.isNotBlank())label(body,diaryStatus,12f)
        if(pending)label(body,"本机有未同步记录；下拉不上传，双向同步会更新财务余额表。",12f)
    }

    private fun financeLedgerPanel(book:DiaryStore.Book){
        val entries=runCatching{FinanceLedger.read(book.draft)}
        val rows=entries.getOrElse{
            label(body,"账本读取失败："+(it.message?:"请检查杂记"),13f)
            return
        }
        val (accounts,groups,archived)=runCatching{
            val hidden=FinanceLedger.archived(book.draft,rows)
            val active=FinanceLedger.accountCards(rows).filterNot{it.name in hidden}
            Triple(active,FinanceLedger.groups(active),hidden)
        }.getOrElse{label(body,"无法整理账户："+(it.message?:"余额超出计算范围"),13f);return}
        label(body,"银行与平台",21f)
        label(body,"点卡片看明细，拖动 ↗ 跨银行转账。银行间默认用银行卡。",13f)
        val grid=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        body.addView(grid,LinearLayout.LayoutParams(-1,-2))
        for(pair in groups.chunked(2)){
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            grid.addView(row,LinearLayout.LayoutParams(-1,-2))
            for(group in pair)financeAccountCard(row,book,group,groups,accounts)
            if(pair.size==1)row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        }
        button(body,"添加账户"){financeLedgerAdd(book,FinanceLedger.Kind.BALANCE,null)}
        if(archived.isNotEmpty())button(body,"已归档存单 · "+archived.size){
            val names=archived.sorted()
            AlertDialog.Builder(this).setTitle("恢复哪笔存单？").setItems(names.toTypedArray()){_,i->
                val name=names[i]
                financeSaveAccountChange(book){FinanceLedger.setArchived(it,name,financeDay(),false)}
            }.setNegativeButton("取消",null).show()
        }
        if(rows.isEmpty())label(body,"暂无流水。可先核对余额，也可先记录变动。",13f)
        else{
            label(body,"最近流水 · "+rows.size+" 笔",17f)
            val newest=rows.asReversed().sortedByDescending{it.date}
            for(row in newest.take(financeLimit)){
                val account=if(row.kind==FinanceLedger.Kind.TRANSFER)row.account+" → "+row.to else row.account
                val c=card(body)
                label(c,account+" · "+FinanceLedger.money(row.fen),16f)
                label(c,row.date.toString()+" · "+row.kind.label+(row.note.takeIf{it.isNotBlank()}?.let{" · "+it}?:""),13f)
            }
            if(newest.size>financeLimit)button(body,"更多流水"){financeLimit+=40;show(5)}
        }
    }

    private fun financeAccountCard(row:LinearLayout,book:DiaryStore.Book,group:FinanceLedger.Group,groups:List<FinanceLedger.Group>,accounts:List<FinanceLedger.Account>){
        val tile=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(5),dp(10),dp(10))
            background=shape(colors.panel,16,colors.line)
        }
        row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(4),dp(3),dp(4))})
        val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        tile.addView(header,LinearLayout.LayoutParams(-1,-2))
        val title=TextView(this).apply{text=group.name;textSize=16f;setTextColor(colors.text);setTypeface(typeface,Typeface.BOLD);maxLines=2}
        header.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        val handle=diaryTap("↗","从 "+group.name+" 转账",17f){financeGroupTarget(book,group,groups)}
        header.addView(handle,LinearLayout.LayoutParams(dp(48),dp(48)))
        val amount=label(tile,group.caption,16f)
        amount.setTextIsSelectable(false)
        amount.setTextColor(if(group.subtotal==null)colors.muted else colors.text)
        tile.contentDescription=group.name+" "+amount.text
        tile.isFocusable=true
        tile.setOnClickListener{financeGroupDetails(book,group,accounts)}
        // Explicit income shortcut; never route salary to a time-deposit account.
        val salaryAccount=group.members.firstOrNull{it.name==group.name&&!FinanceLedger.isDeposit(it.name)}
        if(group.name in listOf("招行","平安","中行")&&salaryAccount!=null){
            val salary=diaryTap("＋ 新增工资",group.name+" 新增工资",13f){
                financeLedgerAdd(book,FinanceLedger.Kind.ADD,salaryAccount.name,initialNote="工资")
            }
            salary.isEnabled=!diaryRunning&&diaryFlush==null
            tile.addView(salary,LinearLayout.LayoutParams(-1,dp(44)))
        }
        fun start(source:View)=source.startDragAndDrop(android.content.ClipData.newPlainText("",""),
            View.DragShadowBuilder(tile),group.name,0)
        tile.setOnLongClickListener{start(it)}
        val slop=android.view.ViewConfiguration.get(this).scaledTouchSlop
        var downX=0f
        var downY=0f
        var started=false
        handle.setOnTouchListener{v,event->
            when(event.actionMasked){
                android.view.MotionEvent.ACTION_DOWN->{downX=event.rawX;downY=event.rawY;started=false;v.parent.requestDisallowInterceptTouchEvent(true);true}
                android.view.MotionEvent.ACTION_MOVE->{
                    if(!started&&(kotlin.math.abs(event.rawX-downX)>slop||kotlin.math.abs(event.rawY-downY)>slop)){
                        started=start(v)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP->{v.parent.requestDisallowInterceptTouchEvent(false);if(!started)v.performClick();true}
                android.view.MotionEvent.ACTION_CANCEL->{v.parent.requestDisallowInterceptTouchEvent(false);true}
                else->true
            }
        }
        tile.setOnDragListener{_,event->
            val from=event.localState as? String
            when(event.action){
                android.view.DragEvent.ACTION_DRAG_STARTED->from!=null&&from!=group.name&&groups.any{it.name==from}
                android.view.DragEvent.ACTION_DRAG_ENTERED->{tile.background=shape(colors.panel,16,colors.blue);true}
                android.view.DragEvent.ACTION_DRAG_EXITED,android.view.DragEvent.ACTION_DRAG_ENDED->{tile.background=shape(colors.panel,16,colors.line);true}
                android.view.DragEvent.ACTION_DROP->{
                    if(from==null||from==group.name||groups.none{it.name==from})false
                    else{financeGroupTransfer(book,groups.first{it.name==from},group);true}
                }
                else->true
            }
        }
    }

    private fun financeDay()=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))

    private fun financeGroupDetails(book:DiaryStore.Book,group:FinanceLedger.Group,accounts:List<FinanceLedger.Account>){
        val members=group.members
        val labels=members.map{it.name+" · "+(it.balance?.let(FinanceLedger::money)?:"余额未核对")}
        AlertDialog.Builder(this).setTitle(group.name+" · "+group.caption).setItems(labels.toTypedArray()){_,i->
            financeAccountActions(book,members[i].name,accounts)
        }.setNegativeButton("关闭",null).show()
    }

    private fun financeGroupTarget(book:DiaryStore.Book,from:FinanceLedger.Group,groups:List<FinanceLedger.Group>){
        val targets=groups.filter{it.name!=from.name}
        if(targets.isEmpty())return
        AlertDialog.Builder(this).setTitle("从 "+from.name+" 转入").setItems(targets.map{it.name}.toTypedArray()){_,i->
            financeGroupTransfer(book,from,targets[i])
        }.setNegativeButton("取消",null).show()
    }

    private fun financeGroupTransfer(book:DiaryStore.Book,from:FinanceLedger.Group,to:FinanceLedger.Group){
        fun choose(group:FinanceLedger.Group,title:String,accept:(String)->Unit){
            val default=group.defaultTransfer
            if(default!=null){accept(default);return}
            val names=group.members.map{it.name}
            AlertDialog.Builder(this).setTitle(title).setItems(names.toTypedArray()){_,i->accept(names[i])}
                .setNegativeButton("取消",null).show()
        }
        choose(from,"选择转出账户"){source->
            choose(to,"选择转入账户"){target->financeLedgerAdd(book,FinanceLedger.Kind.TRANSFER,source,target)}
        }
    }

    private fun financeSaveAccountChange(book:DiaryStore.Book,change:(String)->String){
        if(diaryRunning||diaryFlush!=null){toast("日记正在编辑或同步");return}
        diaryRunning=true
        diaryExecutor.execute{
            val result=runCatching{diaryStore.edit("杂记",book.draft,change(book.draft),"存单账户操作",true)}
            runOnUiThread{
                diaryRunning=false
                if(!isDestroyed&&!isFinishing)result.fold({toast("已保存到本机，未上传");if(screen==5)show(5)},
                    {toast(it.message?:"保存失败")})
            }
        }
    }

    private fun financeCloseDeposit(book:DiaryStore.Book,account:FinanceLedger.Account,accounts:List<FinanceLedger.Account>){
        val name=account.name
        val amount=account.balance
        if(amount==null||amount<0){toast("请先核对存单余额");return}
        if(amount==0L){
            AlertDialog.Builder(this).setTitle("移除 "+name+"？").setMessage("余额已经为零。只从总览移除，历史仍在，也可恢复。")
                .setNegativeButton("取消",null).setPositiveButton("移出总览"){_,_->
                    financeSaveAccountChange(book){FinanceLedger.setArchived(it,name,financeDay(),true)}
                }.show()
            return
        }
        val bank=FinanceLedger.groupName(name)
        val targets=accounts.filter{it.name!=name&&!FinanceLedger.isDeposit(it.name)&&FinanceLedger.groupName(it.name)==bank}.map{it.name}
        if(targets.isEmpty()){toast("先添加同银行的回款账户");return}
        fun confirm(to:String){
            AlertDialog.Builder(this).setTitle("到期结清").setMessage(name+" → "+to+"："+
                FinanceLedger.money(amount)+" 本金。结清后从总览移除，历史保留。利息另记入账。")
                .setNegativeButton("取消",null).setPositiveButton("确认结清"){_,_->
                    val id=java.util.UUID.randomUUID().toString()
                    financeSaveAccountChange(book){FinanceLedger.settle(it,name,to,financeDay(),id)}
                }.show()
        }
        if(targets.size==1)confirm(targets.single())
        else AlertDialog.Builder(this).setTitle("请选择收款账户").setItems(targets.toTypedArray()){_,i->confirm(targets[i])}
            .setNegativeButton("取消",null).show()
    }

    private fun financeTransferTarget(book:DiaryStore.Book,from:String,accounts:List<FinanceLedger.Account>){
        val targets=accounts.map{it.name}.filter{it!=from}
        AlertDialog.Builder(this).setTitle("从 "+from+" 转入哪个账户？").setItems(targets.toTypedArray()){_,index->
            financeLedgerAdd(book,FinanceLedger.Kind.TRANSFER,from,targets[index])
        }.setNegativeButton("取消",null).show()
    }

    private fun financeAccountActions(book:DiaryStore.Book,account:String,accounts:List<FinanceLedger.Account>){
        val kinds=listOf(FinanceLedger.Kind.ADD,FinanceLedger.Kind.SUB,FinanceLedger.Kind.TRANSFER,FinanceLedger.Kind.BALANCE)
        val deposit=accounts.firstOrNull{it.name==account&&FinanceLedger.isDeposit(it.name)}
        val actions=kinds.map{it.label}+listOfNotNull(deposit?.let{if(it.balance==0L)"移出总览" else "到期结清"})
        AlertDialog.Builder(this).setTitle(account).setItems(actions.toTypedArray()){_,index->
            if(index==kinds.size&&deposit!=null)financeCloseDeposit(book,deposit,accounts)
            else if(kinds[index]==FinanceLedger.Kind.TRANSFER)financeTransferTarget(book,account,accounts)
            else financeLedgerAdd(book,kinds[index],account)
        }.setNegativeButton("取消",null).show()
    }

    private fun financeLedgerAdd(book:DiaryStore.Book,kind:FinanceLedger.Kind,account:String?,recipient:String="",initialNote:String=""){
        if(diaryRunning||diaryFlush!=null){toast("日记正在编辑或同步");return}
        runCatching{FinanceLedger.read(book.draft)}.getOrElse{toast("账本读取失败，请检查杂记");return}
        val fields=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),0)}
        fun field(h:String):EditText=EditText(this).apply{hint=h;isSingleLine=true;fields.addView(this)}
        val newName=if(account==null)field("新账户名称") else null
        val amount=field(if(kind==FinanceLedger.Kind.BALANCE)"实际余额（元）" else "金额（元），也可填 2万")
        val date=field("日期 YYYY-MM-DD").apply{setText(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString())}
        val note=field("备注（选填）").apply{setText(initialNote)}
        if(newName==null)amount.requestFocus()
        val title=when{
            account==null->"添加账户"
            kind==FinanceLedger.Kind.TRANSFER->account+" → "+recipient
            else->account+" · "+kind.label
        }
        val view=android.widget.ScrollView(this).apply{addView(fields)}
        val dlg=AlertDialog.Builder(this).setTitle(title).setView(view)
            .setNegativeButton("取消",null).setPositiveButton("保存到本机",null).create()
        val id=java.util.UUID.randomUUID().toString()
        dlg.setOnShowListener{
            val save=dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            (newName?:amount).requestFocus()
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            save.setOnClickListener{
                if(diaryRunning||diaryFlush!=null){toast("日记正在编辑或同步");return@setOnClickListener}
                val next=runCatching{
                    val entry=FinanceLedger.Entry(id,java.time.LocalDate.parse(date.text.toString().trim()),kind,
                        FinanceLedger.amount(amount.text.toString()),account?:newName?.text?.toString()?.trim().orEmpty(),recipient,note.text.toString().trim())
                    FinanceLedger.append(book.draft,entry)
                }.getOrElse{toast(it.message?:"请检查日期、金额和账户");return@setOnClickListener}
                save.isEnabled=false
                diaryRunning=true
                diaryExecutor.execute{
                    val result=runCatching{diaryStore.edit("杂记",book.draft,next,"财务流水录入",true)}
                    runOnUiThread{
                        diaryRunning=false
                        if(isDestroyed||isFinishing)return@runOnUiThread
                        result.fold({dlg.dismiss();toast("已保存到本机，未上传");if(screen==5)show(5)},
                            {save.isEnabled=true;toast(it.message?:"保存失败")})
                    }
                }
            }
        }
        dlg.show()
    }

    private fun financeEvidence(e:FinanceDiary.Evidence){
        AlertDialog.Builder(this).setTitle(e.section).setMessage(
            (e.date?.toString()?:"日期未知")+(if(e.planned)" · 计划" else "")+"\n来源："+e.source+"\n\n"+e.text)
            .setPositiveButton("关闭",null).show()
    }

    private fun financeHistory(page:Int){
        if(token.isBlank()){toast("请先配置 GitHub PAT");return}
        if(financeBusy)return
        financeBusy=true;financeMessage="读取提交列表…";show(5)
        val credential=token
        diaryExecutor.execute{
            val result=runCatching{DiaryRemote(applicationContext,credential).history(page)}
            runOnUiThread{
                financeBusy=false
                if(isDestroyed||screen!=5)return@runOnUiThread
                result.fold({arr->
                    financeMessage="选择历史提交";show(5)
                    val entries=(0 until arr.length()).map{arr.getJSONObject(it)}
                    val labels=entries.map{j->j.optString("sha").take(8)+" · "+j.optJSONObject("commit")?.optString("message").orEmpty().take(80)}.toMutableList()
                    if(page>1)labels.add("上一页")
                    if(entries.size==20)labels.add("下一页")
                    if(labels.isEmpty()){toast("没有更多历史");return@fold}
                    AlertDialog.Builder(this).setTitle("Git 历史 · 第 "+page+" 页").setItems(labels.toTypedArray()){_,i->
                        when{
                            i<entries.size->financeReadVersion(entries[i].optString("sha"))
                            labels[i]=="上一页"->{financeHistoryPage=page-1;financeHistory(page-1)}
                            else->{financeHistoryPage=page+1;financeHistory(page+1)}
                        }
                    }.setNegativeButton("取消",null).show()
                },{financeMessage="读取历史失败，现有记录保留";show(5)})
            }
        }
    }

    private fun financeReadVersion(sha:String){
        if(financeBusy||!sha.matches(Regex("[0-9a-f]{40}")))return
        financeBusy=true;financeMessage="读取 "+sha.take(8)+"…";show(5)
        val credential=token
        diaryExecutor.execute{
            val result=runCatching{FinanceDiary.extract(DiaryRemote(applicationContext,credential).historicalBook("杂记",sha),sha,DiaryJotInbox.financeTargets(runCatching{diaryStore.jots()}.getOrDefault(emptyList())))}
            runOnUiThread{
                financeBusy=false
                if(isDestroyed)return@runOnUiThread
                result.fold({rows->
                    financeOld=FinanceDiary.merge(financeOld,rows)
                    financeMessage="已读取 "+sha.take(8)+" · "+rows.size+" 条候选"
                },{financeMessage="读取历史文件失败（可能不存在），现有记录保留"})
                if(screen==5)show(5)
            }
        }
    }

    private fun settings(returnTab:String?=null){
        fun returnToTab(){if(returnTab!=null)ThinkTabChrome.open(this,returnTab)}
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(12))}
        val scroll=ScrollView(this).apply{addView(panel)}
        label(panel,updater.versionSummary(),15f)
        val dialog=AlertDialog.Builder(this).setTitle("设置").setView(scroll)
            .setPositiveButton("保存",null).setNegativeButton("关闭"){_,_->returnToTab()}.create()
        dialog.setOnCancelListener{returnToTab()}
        button(panel,"检查并更新"){dialog.dismiss();updater.menu()}
        button(panel,"更新与错误日志"){dialog.dismiss();bootApp.showDiagnostics(this)}
        button(panel,"个人记录同步"){dialog.dismiss();show(4)}
        button(panel,"功能使用统计"){dialog.dismiss();ThinkUsageSettings.show(this,featureUsage,token)}
        button(panel,"导出旧开发配置与草稿 → My Plan"){dialog.dismiss();exportDevMigration()}
        button(panel,"My Plan 独立应用下载"){dialog.dismiss();link("https://github.com/z2846852/myplan/releases/latest")}
        label(panel,"GitHub 账号",19f)
        label(panel,"用户名",12f)
        val name=EditText(this).apply{setText(owner);hint="GitHub 用户名";isSingleLine=true}
        panel.addView(name)
        label(panel,"PAT",12f)
        val secret=EditText(this).apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine=true
            transformationMethod=null
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            hint="GitHub PAT"
            setText(token)
        }
        panel.addView(secret)
        if(vaultError.isNotBlank())label(panel,vaultError,12f)
        label(panel,"清空 PAT 后保存即可删除凭据。",12f)
        dialog.show()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val o=name.text.toString().trim()
            val t=secret.text.toString().trim()
            if(!o.matches(Regex("[A-Za-z0-9-]{1,39}"))){name.error="用户名无效";return@setOnClickListener}
            try{
                if(t!=token){
                    txtPage?.close()
                    txtSource=null
                    bootApp.txtShelfCache.clear()
                }
                if(t.isBlank())vault.delete("pat") else vault.write("pat",t)
                token=t;owner=o;vaultError=""
                prefs.edit().putString("owner",owner).apply()
                dialog.dismiss();show(screen);diaryDaily();returnToTab()
            }catch(e:Exception){toast("无法保存凭据")}
        }
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun link(url:String){val u=Uri.parse(url);if(u.scheme=="https"&&u.host=="github.com")startActivity(Intent(Intent.ACTION_VIEW,u))}
    private val diaryStore by lazy{DiaryStore(this)}
    private val diaryExecutor=Executors.newSingleThreadExecutor()
    private var diaryBook:String?=null
    private var diaryVolume:Int?=null
    private var diaryQuery=""
    private var diaryRunning=false
    private var diaryFlush:(()->Boolean)?=null
    private var diaryStatus=""
    private fun diaryDaily(){
        if(token.isBlank()||diaryRunning||diaryFlush!=null)return
        // Pending drafts must remain available for explicit upload review.
        if(runCatching{diaryStore.books().any{it.pending}}.getOrDefault(true))return
        val day=java.time.LocalDate.now().toString()
        if(prefs.getString("diary_auto_day","")==day)return
        prefs.edit().putString("diary_auto_day",day).apply()
        diarySync(includeJots=false)
    }
    override fun onResume(){super.onResume();ThinkLastTab.save(this,ThinkLastTab.main(screen));diaryDaily();featureUsage.onOpen(token)}
    override fun onPause(){diaryFlush?.invoke();super.onPause()}
    private fun diarySync(includeJots:Boolean=true,onlyJots:Boolean=false,refreshFinance:Boolean=false){
        if(diaryRunning||diaryFlush!=null)return
        if(token.isBlank()){toast("请在设置配置日记仓库 PAT");return}
        diaryRunning=true;diaryStatus="正在同步日记…"
        if(screen==2||screen==5)show(screen)
        val credential=token
        diaryExecutor.execute{
            val result=runCatching{DiaryRemote(applicationContext,credential).sync(diaryStore,includeJots,onlyJots,refreshFinance)}
            runOnUiThread{
                diaryRunning=false
                diaryStatus=result.fold({r->"上传 "+r.uploaded+" 本 · 拉取 "+r.loaded+" 本 · 碎碎念 "+r.jots+" 条"+(if(r.financeUpdated)" · 余额表已更新" else "")+if(r.errors.isEmpty())" · 完成" else "\n"+r.errors.joinToString("\n")},
                    {e->"同步失败："+(e.message?:e.javaClass.simpleName).replace(credential,"[PAT]").take(200)})
                if(!isDestroyed&&diaryFlush==null){if(screen==2)show(2) else if(screen==0)show(0) else if(screen==5)show(5)}
            }
        }
    }
    private fun diaryPull(){
        if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑，请稍后下拉");return}
        val credential=token
        if(credential.isBlank()){toast("请在设置配置日记仓库 PAT");return}
        diaryRunning=true;diaryStatus="正在下拉日记，不上传草稿…"
        if(screen==2||screen==5)show(screen)
        diaryExecutor.execute{
            val result=runCatching{DiaryRemote(applicationContext,credential).pullBooks(diaryStore)}
            runOnUiThread{
                diaryRunning=false
                diaryStatus=result.fold({r->
                    "下拉 "+r.loaded+" 本 · 自动合并 "+r.merged+" 本 · 未上传"+if(r.conflicts.isEmpty())"" else
                        "；还有 "+r.conflicts.sumOf{it.plan.conflicts.size}+" 处待处理"
                },{e->"下拉失败："+(e.message?:e.javaClass.simpleName).replace(credential,"[PAT]").take(160)})
                if(!isDestroyed&&!isFinishing&&diaryFlush==null){
                    if(screen==2){show(2);if(diaryBook!=null)toast(diaryStatus)}
                    else if(screen==0)show(0) else if(screen==5)show(5)
                    val conflicts=result.getOrNull()?.conflicts.orEmpty()
                    if((screen==2||screen==5)&&conflicts.isNotEmpty())diaryReviewPull(credential,conflicts)
                }
            }
        }
    }
    private fun diaryReviewPull(credential:String,conflicts:List<DiaryRemote.PullConflict>){
        val selected=conflicts.map{mutableListOf<DiaryPullMerge.Choice>()}
        fun finish(){
            if(diaryRunning||diaryFlush!=null){toast("日记正在编辑或同步，请重新下拉");return}
            diaryRunning=true
            diaryExecutor.execute{
                val result=runCatching{DiaryRemote(applicationContext,credential)
                    .applyPullConflicts(diaryStore,conflicts.zip(selected.map{it.toList()}))}
                runOnUiThread{
                    diaryRunning=false
                    diaryStatus=result.fold({"冲突已合并到本机 · 未上传"},
                        {e->"未应用合并："+(e.message?:"请重新下拉").replace(credential,"[PAT]").take(160)})
                    if(!isDestroyed&&!isFinishing&&diaryFlush==null&&(screen==2||screen==5)){show(screen);toast(diaryStatus)}
                }
            }
        }
        fun open(bookIndex:Int,partIndex:Int){
            if(isDestroyed||isFinishing)return
            if(bookIndex==conflicts.size){
                AlertDialog.Builder(this).setTitle("保存合并结果？")
                    .setMessage("只保存到本机，不上传。可以先查看 Diff，再决定何时同步。")
                    .setNegativeButton("取消",null).setPositiveButton("保存到本机"){_,_->finish()}.show()
                return
            }
            val book=conflicts[bookIndex];val part=book.plan.conflicts[partIndex]
            val dialog=AlertDialog.Builder(this).setTitle("《"+book.expected.name+"》冲突 "+(partIndex+1)+"/"+book.plan.conflicts.size+" · 原第 "+part.start+" 行")
            val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(6))}
            fun showSide(title:String,lines:List<String>){
                panel.addView(diaryText(title,14f,colors.blue,true))
                val value=lines.joinToString("\n").ifEmpty{"（此处删除）"}
                panel.addView(diaryText(value,14f,colors.text).apply{setTextIsSelectable(true);setPadding(0,dp(4),0,dp(14))})
            }
            showSide("本机",part.local);showSide("远端",part.remote)
            val scroll=android.widget.ScrollView(this).apply{addView(panel)}
            dialog.setNegativeButton("取消",null)
            val controls=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            controls.addView(scroll,LinearLayout.LayoutParams(-1,dp(265)))
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            controls.addView(row,LinearLayout.LayoutParams(-1,-2))
            val visible=dialog.setView(controls).create()
            val choices=listOf("保留本机" to DiaryPullMerge.Choice.LOCAL,"保留远端" to DiaryPullMerge.Choice.REMOTE,"保留双方" to DiaryPullMerge.Choice.BOTH)
            for((label,choice) in choices){
                row.addView(diaryTap(label,label,13f){
                    selected[bookIndex].add(choice);visible.dismiss()
                    if(partIndex+1==book.plan.conflicts.size)open(bookIndex+1,0)else open(bookIndex,partIndex+1)
                },LinearLayout.LayoutParams(0,dp(48),1f))
            }
            visible.show()
        }
        open(0,0)
    }
    private fun diaryPendingDiff(){
        if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑，请完成后查看");return}
        val pending=runCatching{diaryStore.books().filter{it.pending}}.getOrElse{toast("无法读取本地草稿");return}
        val jots=runCatching{diaryStore.jots().filterNot{it.synced}.sortedBy{it.created}}.getOrElse{toast("无法读取碎碎念");return}
        if(pending.isEmpty()&&jots.isEmpty()){toast("没有待上传修改");return}
        fun jotDiff(){
            val added=DiaryJotInbox.append("",jots).removePrefix(DiaryJotInbox.INTRO)
            diaryDiff("碎碎念.txt · 待追加 ${jots.size} 条",
                "只预览本机待追加内容；已有内容不改。\n\n"+added.lineSequence().joinToString("\n"){"+ "+it},
                uploadJots={diarySync(onlyJots=true)})
        }
        fun open(book:DiaryStore.Book){
            val progress=android.app.ProgressDialog(this).apply{setMessage("计算本地差异…");setCancelable(true);show()}
            diaryExecutor.execute{
                val result=runCatching{
                    val rows=GitSideDiff.align(book.baseline,book.draft)
                    val changed=rows.indices.filter{rows[it].changed}
                    val included=BooleanArray(rows.size)
                    for(i in changed)for(j in maxOf(0,i-3)..minOf(rows.lastIndex,i+3))included[j]=true
                    val removed=rows.count{it.changed&&it.oldNo!=null}
                    val added=rows.count{it.changed&&it.newNo!=null}
                    buildString{
                        append("本地已同步基线 → 待上传草稿\n")
                        append("+"+added+" / -"+removed+" 行 · 远端冲突仍由同步时检查\n")
                        append("基线 "+book.sha.take(12)+"\n\n")
                        var gap=false
                        for(i in rows.indices){
                            if(!included[i]){gap=true;continue}
                            val row=rows[i]
                            if(gap||i==0){append("@@ 原 "+(row.oldNo?:"—")+" / 新 "+(row.newNo?:"—")+" @@\n");gap=false}
                            if(row.changed){
                                if(row.oldNo!=null)append("- ").append(row.oldNo).append(" | ").append(row.old).append("\n")
                                if(row.newNo!=null)append("+ ").append(row.newNo).append(" | ").append(row.new).append("\n")
                            }else append("  ").append(row.oldNo).append(" | ").append(row.old).append("\n")
                        }
                        if(gap)append("… 未修改内容省略 …\n")
                    }
                }
                runOnUiThread{
                    if(isDestroyed||isFinishing||!progress.isShowing)return@runOnUiThread
                    progress.dismiss()
                    if(diaryRunning||diaryFlush!=null||runCatching{diaryStore.read(book.name)!=book}.getOrDefault(true)){
                        toast("草稿已变化，请重新打开 Diff");return@runOnUiThread
                    }
                    result.fold({diaryDiff(book.name+" · 待上传 Diff",it)},{toast("无法展示完整差异："+(it.message?:"计算失败").take(100))})
                }
            }
        }
        // Sync uploads all modified books, including both sides of a cross-book move.
        val choices=pending.map{it.name+".txt"}+(if(jots.isEmpty())emptyList() else listOf("碎碎念.txt · ${jots.size} 条"))
        if(choices.size==1){if(pending.isEmpty())jotDiff() else open(pending.single())}
        else AlertDialog.Builder(this).setTitle("待上传 Diff")
            .setItems(choices.toTypedArray()){_,i->if(i==pending.size)jotDiff() else open(pending[i])}
            .setNegativeButton("关闭",null).show()
    }
    private fun diaryActions(parent:LinearLayout,vararg actions:Pair<String,()->Unit>){
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        parent.addView(row)
        actions.forEach{(name,act)->
            val b=Button(this).apply{text=name;isAllCaps=false;textSize=12f;setTextColor(colors.text);background=shape(colors.panel,8,colors.line)
                setPadding(dp(4),dp(8),dp(4),dp(8));setOnClickListener{act()}}
            row.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(3),dp(2),dp(3))})
        }
    }
    private fun diaryDiff(title:String,content:String,commit:String?=null,uploadJots:(()->Unit)?=null){
        val colored=android.text.SpannableString(content)
        var offset=0
        for(line in content.split("\n")){val color=when{line.startsWith("+")->colors.green;line.startsWith("-")->colors.red;line.startsWith("@@")->colors.blue;else->null};if(color!=null&&line.isNotEmpty())colored.setSpan(android.text.style.ForegroundColorSpan(color),offset,offset+line.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);offset+=line.length+1}
        val t=TextView(this).apply{text=colored;textSize=13f;typeface=Typeface.MONOSPACE;setTextIsSelectable(true);setPadding(dp(12),dp(8),dp(12),dp(8))}
        val scroll=ScrollView(this).apply{addView(t)}
        val d=AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("关闭",null)
        if(commit!=null)d.setNeutralButton("GitHub 原始 Diff"){_,_->link("https://github.com/"+DIARY_REPO+"/commit/"+commit)}
        if(uploadJots!=null)d.setNeutralButton("上传碎碎念"){_,_->uploadJots()}
        d.show()
    }
    private fun gitHistory(repo:String){
        if(repo==DIARY_REPO&&token.isBlank()){toast("请配置 PAT");return}
        GitHistoryViewer(this,token,executor).open(repo,
            if(repo==DIARY_REPO) ({sha:String->diaryGitRestore(sha)}) else null)
    }
    private fun diaryHistory(){gitHistory(DIARY_REPO)}
    private fun diaryHash(text:String):String=java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun rememberDiary(book:String,text:String,s:DiaryFormat.Section,cursor:Int,scroll:Int){
        val index=DiaryFormat.parse(text).sections.indexOf(s)
        if(index<0)return
        prefs.edit().putString("diary_resume_"+book,JSONObject().put("index",index).put("hash",diaryHash(text.substring(s.start,s.end)))
            .put("cursor",cursor.coerceAtLeast(0)).put("scroll",scroll.coerceAtLeast(0)).toString()).apply()
    }
    private fun diaryResume(book:DiaryStore.Book):Pair<DiaryFormat.Section,JSONObject>?{
        val j=runCatching{JSONObject(prefs.getString("diary_resume_"+book.name,"")?:"")}.getOrNull()?:return null
        val sections=DiaryFormat.parse(book.draft).sections
        val hash=j.optString("hash")
        val indexed=sections.getOrNull(j.optInt("index",-1))
        val s=if(indexed!=null&&diaryHash(book.draft.substring(indexed.start,indexed.end))==hash)indexed else
            sections.filter{diaryHash(book.draft.substring(it.start,it.end))==hash}.singleOrNull()?:return null
        return s to j
    }
    private fun diaryContinue(book:DiaryStore.Book){
        if(diaryRunning)return
        val saved=diaryResume(book)
        val p=DiaryFormat.parse(book.draft)
        val s=saved?.first?:p.sections.lastOrNull{it.chapter}?:p.sections.lastOrNull()?:return
        diaryBook=book.name;diaryVolume=s.volume;diaryQuery=""
        editDiary(book,s,saved?.second?.optInt("cursor",-1)?:-1,saved?.second?.optInt("scroll",0)?:0,startEditing=true)
    }
    private fun diaryPanel(title:String,fill:(LinearLayout,AlertDialog)->Unit){
        val p=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))}
        val scroll=ScrollView(this).apply{addView(p)}
        val d=AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("关闭",null).create()
        d.show();fill(p,d)
    }
    private fun diaryChooseBook(title:String,exclude:String?=null,action:(DiaryStore.Book)->Unit){
        val bs=diaryStore.books().filter{it.name!=exclude&&DiaryFormat.isStructured(it.draft)}
        if(bs.isEmpty()){toast("没有可用作品，请先同步");return}
        AlertDialog.Builder(this).setTitle(title).setItems(bs.map{it.name}.toTypedArray()){_,i->action(bs[i])}.show()
    }
    private fun diaryChooseVolume(book:DiaryStore.Book,action:(Int)->Unit){
        val v=DiaryFormat.parse(book.draft).volumes
        AlertDialog.Builder(this).setTitle("选择目标卷").setItems(v.map{it.title}.toTypedArray()){_,i->action(v[i].id)}.show()
    }
    private fun diaryTrash(){
        diaryPanel("日记回收站"){p,d->
            val items=diaryStore.trash()
            if(items.isEmpty())label(p,"回收站为空")
            for(t in items){
                val c=card(p)
                label(c,t.book+" · "+t.volume+" · "+t.title,16f)
                label(c,if(t.wholeVolume)"整卷 · "+t.block.length+" 字符" else "章节 · "+t.block.length+" 字符",12f)
                diaryActions(c,"查看内容" to {diaryDiff("回收站 · "+t.title,t.block)},"恢复" to {
                    diaryChooseBook("恢复到哪本书"){b->
                        fun restore(v:Int){
                            if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑");return}
                            try{diaryStore.restoreTrash(t,b,v);d.dismiss();diaryBook=b.name;diaryVolume=null;show(2);toast("已恢复到本地，待上传")}
                            catch(e:Exception){toast(e.message?:"恢复失败")}
                        }
                        if(t.wholeVolume)restore(0)else diaryChooseVolume(b){restore(it)}
                    }
                })
            }
        }
    }
    private fun diarySnapshotList(book:DiaryStore.Book){
        diaryPanel(book.name+" · 本地历史"){p,d->
            val items=diaryStore.snapshots(book.name)
            if(items.isEmpty())label(p,"暂无快照")
            for(s in items){
                val c=card(p)
                label(c,java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(s.time)),15f)
                label(c,s.reason+" · "+s.draft.length+" 字符",12f)
                diaryActions(c,"比较" to {diaryDiff("历史 → 当前",DiaryFormat.diff(s.draft,book.draft))},
                    "恢复章节" to {diaryRestoreFrom(book,s.draft)},
                    "恢复全本" to restoreBook@{
                        if(!DiaryFormat.isStructured(s.draft)){toast("旧格式快照请按章节恢复");return@restoreBook}
                        AlertDialog.Builder(this).setTitle("恢复全本到该快照？").setMessage("当前版本先生成快照；只修改本地草稿。")
                            .setPositiveButton("恢复"){_,_->d.dismiss();diaryApply(book,{s.draft})}.setNegativeButton("取消",null).show()
                    })
            }
        }
    }
    private fun diaryRestoreFrom(book:DiaryStore.Book,historical:String){
        val past=DiaryFormat.parse(historical).sections.filter{it.chapter}
        val current=DiaryFormat.parse(book.draft).sections.filter{it.chapter}
        if(past.isEmpty()){toast("该版本未识别到章节");return}
        fun name(s:DiaryFormat.Section)=s.date+" · "+s.title.ifBlank{"无标题"}
        AlertDialog.Builder(this).setTitle("选择历史章节").setItems(past.map{ name(it) }.toTypedArray()){_,i->
            val old=past[i]
            val choices=listOf("作为新章节插入")+current.map{ name(it) }
            AlertDialog.Builder(this).setTitle("选择恢复位置（不按日期自动匹配）").setItems(choices.toTypedArray()){_,j->
                if(j==0){
                    diaryChooseVolume(book){v->
                        val next=runCatching{
                            if(DiaryFormat.isStructured(historical))DiaryFormat.restoreBlock(book.draft,v,historical.substring(old.start,old.end))
                            else{
                                val added=DiaryFormat.insertChapter(book.draft,v,null,old.title.replace('｜','|').replace('】',']'),"无")
                                val target=DiaryFormat.parse(added).sections.last{it.volume==v&&it.chapter}
                                DiaryFormat.editBody(added,target,DiaryFormat.displayBody(historical,old))
                            }
                        }.getOrElse{toast("历史章节格式不支持");return@diaryChooseVolume}
                        diaryConfirmRestore(book,next,DiaryFormat.displayBody(historical,old))
                    }
                }else{
                    val s=current[j-1]
                    val next=runCatching{DiaryFormat.restoreChapter(book.draft,s,historical,old)}.getOrElse{toast("恢复失败");return@setItems}
                    diaryConfirmRestore(book,next,DiaryFormat.diff(DiaryFormat.displayBody(book.draft,s),DiaryFormat.displayBody(historical,old)))
                }
            }.show()
        }.show()
    }
    private fun diaryConfirmRestore(book:DiaryStore.Book,next:String,preview:String){
        val t=TextView(this).apply{text=preview;textSize=14f;setTextIsSelectable(true);setPadding(dp(12),dp(8),dp(12),dp(8))}
        val scroll=ScrollView(this).apply{addView(t)}
        AlertDialog.Builder(this).setTitle("恢复预览 · 仅改本地").setView(scroll)
            .setPositiveButton("恢复"){_,_->diaryApply(book,{next})}.setNegativeButton("取消",null).show()
    }
    private fun diaryGitRestore(sha:String){
        if(token.isBlank()||diaryRunning)return
        diaryChooseBook("选择要恢复的作品"){book->
            val wait=AlertDialog.Builder(this).setMessage("读取指定 Git 版本…").setPositiveButton("关闭",null).create();wait.show()
            val credential=token
            diaryExecutor.execute{
                val result=runCatching{DiaryRemote(applicationContext,credential).historicalBook(book.name,sha)}
                runOnUiThread{
                    if(!isDestroyed&&wait.isShowing){
                        wait.dismiss()
                        result.fold({diaryRestoreFrom(book,it)},{toast("历史版本读取失败，原文未修改")})
                    }
                }
            }
        }
    }
    private fun diaryEntries()=DiaryIndex.entries(diaryStore.books().associate{it.name to it.draft})
    private fun diaryHighlight(text:String,query:String):CharSequence{
        if(query.isBlank())return text
        val s=android.text.SpannableString(text)
        var at=text.indexOf(query,ignoreCase=true)
        while(at>=0){
            s.setSpan(android.text.style.BackgroundColorSpan(0xFFB36B00.toInt()),at,at+query.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(android.text.style.ForegroundColorSpan(Color.WHITE),at,at+query.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            at=text.indexOf(query,at+query.length,ignoreCase=true)
        }
        return s
    }
    private fun diaryEntryList(title:String,entries:List<DiaryIndex.Entry>,query:String="",page:Int=0){
        diaryPanel(title+" · "+entries.size+" 条"){p,d->
            val books=diaryStore.books()
            if(entries.isEmpty())label(p,"没有匹配记录")
            for(e in entries.drop(page*60).take(60)){
                val c=card(p)
                label(c,e.book+" / "+e.volume+" · "+e.section.date,12f)
                label(c,e.title,16f).text=diaryHighlight(e.title,query)
                val summary=if(query.isBlank())e.body.take(100)else DiaryIndex.snippet(e,query)
                label(c,summary,13f).text=diaryHighlight(summary,query)
                button(c,"打开章节"){
                    val b=books.firstOrNull{it.name==e.book}?:return@button
                    if(diaryRunning||diaryStore.read(b.name)!=b||e.section !in DiaryFormat.parse(b.draft).sections||DiaryFormat.displayBody(b.draft,e.section)!=e.body){toast("日记已变化，请重新搜索");return@button}
                    d.dismiss();diaryBook=b.name;diaryVolume=e.section.volume;diaryQuery=""
                    editDiary(b,e.section)
                }
            }
            if(page>0)button(p,"上一页"){d.dismiss();diaryEntryList(title,entries,query,page-1)}
            if((page+1)*60<entries.size)button(p,"下一页"){d.dismiss();diaryEntryList(title,entries,query,page+1)}
        }
    }
    private val meaningIndex = MeaningIndex()
    private val meaningWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private data class LocalHit(val source:String,val heading:String,val text:String,val entry:DiaryIndex.Entry?=null)
    private fun localHits(books:Boolean,jots:Boolean,notes:Boolean)=buildList {
        if(books) diaryStore.books().filter{it.name in DiaryFormat.books}.let{ allowed ->
            DiaryIndex.entries(allowed.associate{it.name to it.draft}).forEach {
                add(LocalHit(it.book,it.title+" · "+it.section.date,it.body,it))
            }
        }
        if(jots) diaryStore.jots().filterNot{it.filed}.forEach {
            add(LocalHit("碎碎念",it.date.toString(),it.text))
        }
        if(notes) HorizonNotes.decode(getSharedPreferences("horizon_notes",MODE_PRIVATE)
            .getString("notes",null)?:"[]").forEach{
            add(LocalHit("茧房笔记",it.title,it.detail))
        }
    }

    private fun localMeaning(query:String,books:Boolean,jots:Boolean,notes:Boolean){
        if(query.isBlank() || query.length > 256){toast("请输入 1–256 字");return}
        if(!books && !jots && !notes){toast("请选择搜索范围");return}
        val dialog=AlertDialog.Builder(this).setTitle("本机语义搜索")
            .setMessage("加载本机模型，首次搜索会慢一些").setNegativeButton("取消",null).show()
        val job=meaningWorker.submit {
            val results=runCatching {
                val entries=localHits(books,jots,notes)
                val vocab=assets.open("semantic/vocab.txt").bufferedReader().use{it.readLines()}
                val hits=MeaningEncoder(assets.open("semantic/model.onnx").use{it.readBytes()},vocab).use { encoder ->
                    meaningIndex.rank(entries,query,{it.heading+" "+it.text},encoder::embed){i->
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                        if(i%10==0)runOnUiThread { if(dialog.isShowing)dialog.setMessage("已处理 "+i+" / "+entries.size+" 条 · 不上传原文") }
                    }
                }
                check(entries==localHits(books,jots,notes)){"changed"}
                hits
            }
            runOnUiThread {
                if(!isDestroyed && !isFinishing && dialog.isShowing){
                    dialog.dismiss()
                    results.onSuccess { hits ->
                        diaryPanel("语义相近 · 非精确匹配"){p,d->
                            if(hits.isEmpty())label(p,"没有足够相近的内容，试试换一种说法或用关键词")
                            hits.forEach{hit->
                                val c=card(p)
                                label(c,hit.source+" · "+hit.heading,14f)
                                label(c,hit.text.take(120),13f)
                                button(c,"查看原文"){
                                    if(runCatching{hit !in localHits(books,jots,notes)}.getOrDefault(true)){
                                        toast("内容已变化，请重新搜索");return@button
                                    }
                                    d.dismiss()
                                    if(hit.entry!=null)diaryEntryList(hit.heading,listOf(hit.entry),query)
                                    else diaryPanel(hit.heading){box,_->label(box,hit.text,16f)}
                                }
                            }
                        }
                    }.onFailure { toast("语义搜索未完成，请重试或改用关键词") }
                }
            }
        }
        dialog.setOnDismissListener{job.cancel(true)}
    }

    private fun diaryGlobalSearch(){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),0,dp(20),0)}
        val f=EditText(this).apply{isSingleLine=true;hint="输入词语或描述一件事"}
        box.addView(f)
        fun scope(title:String,selected:Boolean)=CheckBox(this).apply{text=title;isChecked=selected;box.addView(this)}
        val books=scope("三本书 · 回忆录、梦、杂记",true)
        val jots=scope("未归档碎碎念",false)
        val notes=scope("茧房笔记",false)
        label(box,"仅本机。语义预览会有错漏，首次较慢；具体字词请选关键词。",12f)
        AlertDialog.Builder(this).setTitle("本机搜索").setView(box)
            .setNeutralButton("语义预览"){_,_->localMeaning(f.text.toString().trim(),books.isChecked,jots.isChecked,notes.isChecked)}
            .setPositiveButton("关键词"){_,_->
                val q=f.text.toString().trim()
                if(q.isNotEmpty()){
                    if(books.isChecked&&!notes.isChecked&&!jots.isChecked)
                        diaryEntryList("搜索："+q,DiaryIndex.search(diaryEntries().filter{it.book in DiaryFormat.books},q),q)
                    else {
                        val matching=runCatching{localHits(books.isChecked,jots.isChecked,notes.isChecked)
                            .filter{it.heading.contains(q,true)||it.text.contains(q,true)||it.source.contains(q,true)}}
                        matching.onSuccess{hits->diaryPanel("关键词 · "+hits.size+" 条"){p,_->
                            if(hits.isEmpty())label(p,"没有匹配记录")
                            hits.take(60).forEach{h->button(p,h.source+" · "+h.heading+"\n"+h.text.take(58)){
                                if(runCatching{h in localHits(books.isChecked,jots.isChecked,notes.isChecked)}.getOrDefault(false))
                                    diaryPanel(h.heading){box,_->label(box,h.text,16f)}
                                else toast("内容已变化，请重新搜索")
                            }}
                            if(hits.size>60)label(p,"仅显示前 60 条，请缩小范围")
                        }}.onFailure{toast("本机记录读取失败")}
                    }
                }
            }.setNegativeButton("取消",null).show()
    }

    private fun diaryTimeline(){
        val entries=diaryEntries();val dated=DiaryIndex.timeline(entries)
        val years=dated.mapNotNull{it.date?.year}.distinct()
        val choices=listOf("全部日期","那年今日","无日期")+years.map{it.toString()+" 年"}
        AlertDialog.Builder(this).setTitle("日记时间轴").setItems(choices.toTypedArray()){_,i->
            val selected=when(i){0->dated;1->DiaryIndex.onThisDay(entries,java.time.LocalDate.now());2->entries.filter{it.date==null};else->dated.filter{it.date?.year==years[i-3]}}
            diaryEntryList(choices[i],selected)
        }.show()
    }
    private fun diaryHeatmap(parent:LinearLayout,entries:List<DiaryIndex.Entry>){
        val daily=DiaryIndex.dailyByBook(entries)
        val today=java.time.LocalDate.now()
        val names=DiaryFormat.books
        val tones=listOf("#71a8e8","#72cda2","#dfaa72")
        val years=(daily.keys.map{it.year}+today.year).distinct().sortedDescending()
        val ranges=JSONArray(listOf("最近52周")+years.map{it.toString()+"年"})
        val categories=JSONArray()
        names.forEachIndexed{i,name-> categories.put(JSONObject().put("label",name).put("color",tones[i])) }
        categories.put(JSONObject().put("label","预留").put("color","#283338").put("reserved",true))
        val active=mutableSetOf<Int>()
        var range=0
        var selectedDate:java.time.LocalDate?=null
        val calendar=FourQuadrantCalendar(this)
        parent.addView(calendar,LinearLayout.LayoutParams(-1,dp(264)))
        calendar.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){android.os.Handler(mainLooper).post{if(!v.isAttachedToWindow)calendar.destroy()}}
        })
        val detail=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        parent.addView(detail)
        fun showDate(){
            detail.removeAllViews()
            val date=selectedDate?:return
            val es=entries.filter{it.date==date&&(active.isEmpty()||names.indexOf(it.book) in active)}
            label(detail,date.toString()+" · "+es.sumOf{it.words}+" 字符 · "+es.size+" 条",13f)
            if(es.isNotEmpty())detail.addView(diaryTap("查看当天日记","查看 "+date+" 的章节",13f){diaryEntryList(date.toString(),es)})
        }
        fun draw(focus:Boolean){
            val first=if(range==0)today.minusWeeks(51).minusDays((today.dayOfWeek.value-1).toLong())
                else java.time.LocalDate.of(years[range-1],1,1)
            val last=if(range==0)today else first.plusYears(1).minusDays(1)
            if(selectedDate?.let{it<first||it>last}==true)selectedDate=null
            val days=JSONArray()
            daily.forEach{(date,counts)->
                if(date>=first&&date<=last){
                    val values=names.map{name->counts[name]?:0}+0
                    days.put(JSONObject().put("day",date.toString()).put("counts",JSONArray(values)))
                }
            }
            val options=JSONObject().put("start",first.toString()).put("end",last.toString())
                .put("ranges",ranges).put("rangeIndex",range).put("unit","字符").put("allowEmpty",true)
                .put("filterCategories",true).put("activeCategories",JSONArray(active.sorted()))
                .put("help","颜色深浅＝当日正文字符数，第四格预留。点击图例筛选书籍，点击日期查看下方详情。")
            calendar.setCalendar("日记日历",categories,days,intArrayOf(99,499,1499),selectedDate?.toString(),focus,options)
            showDate()
        }
        calendar.onDaySelected={key->
            selectedDate=runCatching{java.time.LocalDate.parse(key)}.getOrNull()
            showDate()
        }
        calendar.onRangeSelected={index->if(index in 0..years.size&&index!=range){range=index;draw(true)}}
        calendar.onCategorySelected={index->if(index in names.indices){if(!active.add(index))active.remove(index);draw(false)}}
        draw(true)
    }
    private fun diaryStats(){
        val entries=diaryEntries();val daily=DiaryIndex.daily(entries)
        val today=java.time.LocalDate.now()
        diaryPanel("日记统计 · 记录日期"){p,_->
            label(p,"正文字符（不含空白）",18f)
            for(name in DiaryFormat.books){
                val es=entries.filter{it.book==name}
                label(p,name+" · "+es.count{it.section.chapter}+" 章 · "+es.sumOf{it.words}+" 字符",15f)
            }
            label(p,"合计 "+entries.sumOf{it.words}+" 字符 · "+daily.size+" 个有日期的记录日")
            label(p,"热力图按日记日期统计，不代表实际写作/修改日期。无日期记录不纳入。",12f)
            diaryHeatmap(p,entries)

        }
    }
    private var photoPermissionAction:(()->Unit)?=null
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==6181){val action=photoPermissionAction;photoPermissionAction=null;action?.invoke()}
    }
    private fun diaryPhotos(date:String,after:()->Unit){
        val day=DiaryFormat.dateOf(date)?:run{toast("本章无日期，无法按日期查找");return}
        val gallery=DiaryPhotoGallery(this,prefs,executor)
        fun open(){
            if(!isDestroyed){
                if(gallery.hasAccess())gallery.open(day,after)
                else toast("未获得相册读取权限，可在系统设置授权")
            }
        }
        if(gallery.hasAccess())open() else {
            photoPermissionAction={open()}
            requestPermissions(gallery.permissions(),6181)
        }
    }
    internal fun openCognitionDiary(book:String,revision:String,first:Int,last:Int){
        CognitionDiaryLink.open(this,token,diaryExecutor,prefs,book,revision,first,last){passage->
            val local=runCatching{diaryStore.read(book.removeSuffix(".txt"))}.getOrNull()
            val match=local?.let{CognitionDiaryLink.match(it.draft,passage)}
            if(local==null||match==null||diaryRunning||diaryFlush!=null)false
            else{
                editDiary(local,match.section,startEditing=false,returnScreen=screen,evidenceAnchor=match.anchor)
                true
            }
        }
    }
    @android.annotation.SuppressLint("AppCompatCustomView") // Diary editor uses the platform Activity theme.
    private fun editDiary(book:DiaryStore.Book,section:DiaryFormat.Section,resumeCursor:Int=-1,resumeScroll:Int=0,startEditing:Boolean=true,returnScreen:Int=2,evidenceAnchor:String?=null){
        if(diaryRunning||diaryFlush!=null)return
        if(diaryStore.read(book.name)!=book||section !in DiaryFormat.parse(book.draft).sections){toast("日记已变化，请重新打开章节");return}
        val structured=DiaryFormat.isStructured(book.draft)
        val original=DiaryFormat.displayBody(book.draft,section)
        val undo=DiaryUndo(original)
        val originalSections=DiaryFormat.parse(book.draft).sections
        val sectionIndex=originalSections.indexOf(section)
        val newestFirst=prefs.getBoolean("diary_directory_reverse",true)
        val appearance=DiaryPageAppearance(prefs)
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL}
        val title=TextView(this).apply{text=book.name+" · "+DiaryDirectory.title(section);textSize=15f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTypeface(typeface,Typeface.BOLD);gravity=Gravity.CENTER_VERTICAL}
        val back=TextView(this).apply{text="‹";textSize=30f;gravity=Gravity.CENTER;contentDescription="返回目录"}
        val edit=TextView(this).apply{text="编辑";textSize=14f;gravity=Gravity.CENTER}
        val more=TextView(this).apply{text="⋯";textSize=24f;gravity=Gravity.CENTER;contentDescription="阅读与编辑选项"}
        top.addView(back,LinearLayout.LayoutParams(dp(48),dp(48)))
        top.addView(title,LinearLayout.LayoutParams(0,dp(48),1f))
        top.addView(edit,LinearLayout.LayoutParams(dp(52),dp(48)))
        top.addView(more,LinearLayout.LayoutParams(dp(48),dp(48)))
        panel.addView(top)
        val divider=View(this);panel.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        val content=FrameLayout(this);panel.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        val readerScroll=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
        val paper=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val heading=TextView(this).apply{text=DiaryDirectory.title(section);textSize=27f;setTypeface(typeface,Typeface.BOLD);setPadding(0,dp(16),0,dp(8))}
        val date=TextView(this).apply{textSize=13f;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(4));minimumHeight=dp(40);visibility=if(section.chapter)View.VISIBLE else View.GONE}
        val reader=TextView(this).apply{gravity=Gravity.TOP or Gravity.START;setTextIsSelectable(true)}
        fun photoCaption(){val day=DiaryFormat.dateOf(section.date);date.text=DiaryDirectory.dateLabel(section.date)+(if(day==null)"" else " · 相册 "+DiaryPhotoGallery.linked(prefs,day).size+" ›")}
        photoCaption()
        if(DiaryFormat.dateOf(section.date)!=null){date.isFocusable=true;date.setOnClickListener{diaryPhotos(section.date){photoCaption()}}}
        panel.addView(date,1,LinearLayout.LayoutParams(-1,-2))
        paper.addView(heading);paper.addView(reader,LinearLayout.LayoutParams(-1,-2))
        readerScroll.addView(paper,FrameLayout.LayoutParams(-1,-2))
        content.addView(readerScroll,FrameLayout.LayoutParams(-1,-1))
        val editScroll=ScrollView(this).apply{
            isVerticalScrollBarEnabled=false;visibility=View.GONE
        }
        val editPaper=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val input=object:EditText(this){
            var onCaretMoved:(()->Unit)?=null
            var onParagraphEnter:(()->Boolean)?=null
            private var handledEnter=false
            override fun onKeyDown(keyCode:Int,event:android.view.KeyEvent):Boolean{
                if(keyCode==android.view.KeyEvent.KEYCODE_ENTER&&event.hasNoModifiers()&&onParagraphEnter?.invoke()==true){
                    handledEnter=true
                    return true
                }
                return super.onKeyDown(keyCode,event)
            }
            override fun onKeyUp(keyCode:Int,event:android.view.KeyEvent):Boolean{
                if(keyCode==android.view.KeyEvent.KEYCODE_ENTER&&handledEnter){handledEnter=false;return true}
                return super.onKeyUp(keyCode,event)
            }
            override fun onCreateInputConnection(outAttrs:android.view.inputmethod.EditorInfo):android.view.inputmethod.InputConnection?{
                val target=super.onCreateInputConnection(outAttrs)?:return null
                return object:android.view.inputmethod.InputConnectionWrapper(target,false){
                    override fun commitText(text:CharSequence?,newCursorPosition:Int):Boolean{
                        if(text?.toString() in setOf("\n","\r\n")&&onParagraphEnter?.invoke()==true){
                            target.finishComposingText()
                            return true
                        }
                        return super.commitText(text,newCursorPosition)
                    }
                }
            }
            override fun onSelectionChanged(selStart:Int,selEnd:Int){
                super.onSelectionChanged(selStart,selEnd)
                if(selStart>=0&&selStart==selEnd)onCaretMoved?.invoke()
            }
        }.apply{
            gravity=Gravity.TOP or Gravity.START
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(false);setHorizontallyScrolling(false);setSelectAllOnFocus(false)
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION
            background=null;setText(original)
        }
        editPaper.addView(input,LinearLayout.LayoutParams(-1,-2))
        val editTail=View(this).apply{importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        editPaper.addView(editTail,LinearLayout.LayoutParams(-1,0))
        editScroll.addView(editPaper,FrameLayout.LayoutParams(-1,-2))
        content.addView(editScroll,FrameLayout.LayoutParams(-1,-1))
        val fast=GalleryFastScroll(this).apply{
            visibility=View.GONE
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(fast,FrameLayout.LayoutParams(dp(104),-1,Gravity.END).apply{
            topMargin=dp(6);bottomMargin=dp(6)
        })
        val status=TextView(this).apply{textSize=11f;gravity=Gravity.END or Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(3),dp(16),dp(3))}
        status.minimumHeight=dp(25);panel.addView(status,LinearLayout.LayoutParams(-1,-2))
        val shortcutScroll=HorizontalScrollView(this).apply{isFillViewport=true;isHorizontalScrollBarEnabled=true;isScrollbarFadingEnabled=false}
        val shortcuts=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        shortcutScroll.addView(shortcuts,FrameLayout.LayoutParams(-2,-2))
        val shortcutDivider=View(this)
        panel.addView(shortcutDivider,LinearLayout.LayoutParams(-1,dp(1)))
        panel.addView(shortcutScroll,LinearLayout.LayoutParams(-1,-2))
        fun shortcut(name:String,description:String):Button{
            val button=Button(this, null, android.R.attr.borderlessButtonStyle).apply{
                text=name;contentDescription=description;textSize=13f;isAllCaps=false
                minimumWidth=dp(48);minWidth=dp(48);minimumHeight=dp(48);minHeight=dp(48)
                setPadding(dp(6),0,dp(6),0);setSingleLine(true)
            }
            shortcuts.addView(button,LinearLayout.LayoutParams(-2,-2,1f))
            return button
        }
        val formatButton=shortcut("Format","格式化本章")
        val undoButton=shortcut("↶","撤销")
        val redoButton=shortcut("↷","重做")
        val firstButton=shortcut("页首","跳到正文顶部")
        val lastButton=shortcut("页尾","跳到正文底部")
        val prevButton=shortcut("上章","上一章")
        val nextButton=shortcut("下章","下一章")
        val d=android.app.Dialog(this,android.R.style.Theme_Material_NoActionBar)
        d.setContentView(panel);d.setCanceledOnTouchOutside(false);d.setCancelable(false)
        var expected=book.draft
        var edited=false
        var editing=false
        var checkpointed=false
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        val readKey="diary/read/"+book.name+"/"+diaryHash(original)
        fun updateShortcuts(){
            fun enable(b:Button,value:Boolean){b.isEnabled=value;b.alpha=if(value)1f else 0.4f}
            enable(formatButton,structured)
            enable(undoButton,editing&&undo.canUndo)
            enable(redoButton,editing&&undo.canRedo)
            enable(prevButton,DiaryDirectory.adjacent(originalSections,section,-1,newestFirst)!=null)
            enable(nextButton,DiaryDirectory.adjacent(originalSections,section,1,newestFirst)!=null)
        }
        fun updateStatus(){
            updateShortcuts()
            status.text=if(editing)(if(diaryStore.read(book.name)?.pending==true)"已保存 · 待上传" else "已保存")+" · "+DiaryFormat.wordCount(input.text.toString())+" 字" else DiaryFormat.wordCount(input.text.toString()).toString()+" 字"
        }
        fun applyAppearance(){
            val a=appearance.get()
            panel.setBackgroundColor(a.background);d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(a.background))
            d.window?.statusBarColor=a.background;d.window?.navigationBarColor=a.background
            d.window?.let{w->
                if(Build.VERSION.SDK_INT>=30){
                    val mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    w.insetsController?.setSystemBarsAppearance(if(a.light)mask else 0,mask)
                }else{
                    @Suppress("DEPRECATION")
                    w.decorView.systemUiVisibility=if(a.light)View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
                }
            }
            divider.setBackgroundColor(a.divider);shortcutDivider.setBackgroundColor(a.divider)
            listOf(formatButton,undoButton,redoButton,firstButton,lastButton,prevButton,nextButton).forEach{it.setTextColor(a.foreground)}
            listOf(title,back,heading,edit,more).forEach{it.setTextColor(a.foreground)}
            updateShortcuts()
            listOf(date,status).forEach{it.setTextColor(a.muted)}
            val margin=dp(a.margin)
            paper.setPadding(margin,0,margin,dp(24));input.setPadding(margin,dp(16),margin,dp(24))
            for(v in listOf(reader,input)){
                v.setTextColor(a.foreground);v.textSize=a.size.toFloat()
                v.typeface=Typeface.create(a.family,if(a.bold)Typeface.BOLD else Typeface.NORMAL)
                v.setLineSpacing(dp(a.lineExtra).toFloat(),1f);v.letterSpacing=a.letterSpacing
                v.includeFontPadding=false
                if(Build.VERSION.SDK_INT>=29)v.breakStrategy=android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY
                v.hyphenationFrequency=android.text.Layout.HYPHENATION_FREQUENCY_NONE
            }
            heading.typeface=Typeface.create(a.family,Typeface.BOLD)
            val styled=DiaryPageAppearance.readingText(input.text.toString(),a.size*resources.displayMetrics.scaledDensity,a.indent,dp(a.paragraphExtra))
            reader.text=if(evidenceAnchor==null)styled else CognitionDiaryLink.highlight(styled,evidenceAnchor).first
        }
        fun remember(){
            if(!editing)return
            val s=DiaryFormat.parse(expected).sections.getOrNull(sectionIndex)?:return
            rememberDiary(book.name,expected,s,input.selectionStart,editScroll.scrollY)
        }
        fun persist():Boolean{
            if(!edited){remember();return true}
            val next=DiaryFormat.editBody(book.draft,section,input.text.toString())
            if(next==expected){updateStatus();remember();return true}
            return try{
                val state=diaryStore.edit(book.name,expected,next,if(checkpointed)"自动保存" else "开始编辑前",!checkpointed);expected=next;checkpointed=true
                status.text=(if(state.pending)"已保存 · 待上传" else "已保存")+" · "+DiaryFormat.wordCount(input.text.toString())+" 字";remember();true
            }catch(e:Exception){status.text="保存失败，请勿退出："+(e.message?:"本地存储错误");false}
        }
        val task=Runnable{persist()}
        diaryFlush={handler.removeCallbacks(task);persist()}
        var programmatic=false
        var indentAt=-1
        fun applyEditor(value:String){
            val cursor=input.selectionStart.coerceAtLeast(0)
            programmatic=true
            try{input.setText(value);input.setSelection(cursor.coerceAtMost(value.length))}finally{programmatic=false}
            edited=true;updateShortcuts();diaryFlush?.invoke()
        }
        var draggingDiary=false
        fun updateFast(){
            val viewport=if(editing)editScroll else readerScroll
            val inner=if(editing)editPaper else paper
            val contentHeight=if(editing)input.height else paper.height
            val range=(inner.height-viewport.height).coerceAtLeast(0)
            fast.visibility=if(viewport.height>0&&contentHeight>viewport.height&&range>0)View.VISIBLE else View.GONE
            val fraction=if(range>0)viewport.scrollY.toFloat()/range else 0f
            fast.update(fraction,"本章 · "+(fraction*100).toInt().coerceIn(0,100)+"%")
        }
        fast.onSeek={fraction,finished->
            draggingDiary=!finished
            val viewport=if(editing)editScroll else readerScroll
            val inner=if(editing)editPaper else paper
            val range=(inner.height-viewport.height).coerceAtLeast(0)
            viewport.scrollTo(0,(range*fraction).toInt())
            fast.hint="本章 · "+(fraction*100).toInt().coerceIn(0,100)+"%"
        }
        readerScroll.setOnScrollChangeListener{_,_,_,_,_->updateFast()}
        editScroll.setOnScrollChangeListener{_,_,_,_,_->updateFast()}
        paper.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->updateFast()}
        editPaper.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->updateFast()}
        var centeringQueued=false
        fun centerTail(force:Boolean=false){
            if(centeringQueued&&!force)return
            centeringQueued=true
            editScroll.post{
                centeringQueued=false
                if(!editing||!d.isShowing||draggingDiary||(!force&&!input.hasFocus())||editScroll.height<=0)return@post
                val caret=input.selectionEnd
                if(caret<0||caret!=input.selectionStart)return@post
                val layout=input.layout?:return@post
                val line=layout.getLineForOffset(caret.coerceAtMost(input.length()))
                if(line<layout.lineCount-3)return@post
                val lineCenter=input.top+input.totalPaddingTop+(layout.getLineTop(line)+layout.getLineBottom(line))/2
                val maxScroll=(editPaper.height-editScroll.height).coerceAtLeast(0)
                editScroll.scrollTo(0,DiaryEditorViewport.center(lineCenter,editScroll.height,maxScroll))
            }
        }
        input.onCaretMoved={centerTail()}
        input.setOnFocusChangeListener{_,focused->if(focused)centerTail()}
        editScroll.addOnLayoutChangeListener{view,_,top,_,bottom,_,oldTop,_,oldBottom->
            val viewport=bottom-top
            if(viewport>0&&viewport!=oldBottom-oldTop){
                val space=DiaryEditorViewport.tailSpace(viewport)
                if(editTail.layoutParams.height!=space){
                    editTail.layoutParams=editTail.layoutParams.apply{height=space}
                    view.post{centerTail();updateFast()}
                }else centerTail()
            }
        }
        fun keyboard(show:Boolean){
            val manager=getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            if(show){input.requestFocus();input.post{manager.showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)}}
            else manager.hideSoftInputFromWindow(input.windowToken,0)
        }
        fun enterEdit(showKeyboard:Boolean=true){
            if(!structured){toast("旧格式只读，请先同步新版结构");return}
            prefs.edit().putInt(readKey,readerScroll.scrollY).apply()
            editing=true;readerScroll.visibility=View.GONE;editScroll.visibility=View.VISIBLE;edit.text="完成"
            if(resumeCursor>=0&&!edited){input.setSelection(resumeCursor.coerceIn(0,input.length()));editScroll.post{editScroll.scrollTo(0,resumeScroll)}}
            if(showKeyboard)keyboard(true)
            editScroll.post{updateFast()}
            updateStatus()
        }
        fun enterRead(){
            if(diaryFlush?.invoke()==false)return
            keyboard(false);input.clearFocus();editing=false;editScroll.visibility=View.GONE;readerScroll.visibility=View.VISIBLE
            edit.text=if(structured)"编辑" else "只读";applyAppearance();updateStatus()
            readerScroll.post{readerScroll.scrollTo(0,prefs.getInt(readKey,0));updateFast()}
        }
        fun close(){
            if(diaryFlush?.invoke()==false)return
            if(!editing)prefs.edit().putInt(readKey,readerScroll.scrollY).apply()
            keyboard(false);d.dismiss()
        }
        fun split(){
            if(diaryFlush?.invoke()==false)return
            val offset=input.selectionStart
            val current=diaryStore.read(book.name)?:return
            val s=DiaryFormat.parse(current.draft).sections.getOrNull(sectionIndex)?:return
            val changed=runCatching{DiaryFormat.splitChapter(current.draft,s,offset)}.getOrElse{toast(it.message?:"无法拆分");return}
            AlertDialog.Builder(this).setTitle("从光标拆分为两章？").setPositiveButton("拆分"){_,_->
                try{diaryStore.edit(current.name,current.draft,changed,"拆分章节",true);edited=false;diaryFlush=null;d.dismiss()}
                catch(e:Exception){toast("拆分失败，原文保留")}
            }.setNegativeButton("取消",null).show()
        }
        fun format(){
            val before=input.text.toString();val after=DiaryFormat.formatBody(before)
            if(before==after){toast("本章格式已统一");return}
            undo.record(after);applyEditor(after)
        }
        var nextPage:Pair<DiaryStore.Book,DiaryFormat.Section>?=null
        var nextEditing=false
        fun adjacent(delta:Int){
            if(diaryFlush?.invoke()==false)return
            val current=diaryStore.read(book.name)?:return
            val all=DiaryFormat.parse(current.draft).sections
            val currentSection=all.getOrNull(sectionIndex)?:return
            val next=DiaryDirectory.adjacent(all,currentSection,delta,newestFirst)?:run{toast("已到本书边界");return}
            if(!editing)prefs.edit().putInt(readKey,readerScroll.scrollY).apply()
            nextEditing=editing;keyboard(false);nextPage=current to next;d.dismiss()
        }
        fun jump(toEnd:Boolean){
            if(editing){
                input.setSelection(if(toEnd)input.length() else 0)
                input.post{
                    if(toEnd)centerTail(force=true) else editScroll.scrollTo(0,0)
                    remember()
                }
            }else{
                readerScroll.post{
                    val maxScroll=(paper.height-readerScroll.height).coerceAtLeast(0)
                    readerScroll.scrollTo(0,if(toEnd)maxScroll else 0)
                }
            }
        }
        formatButton.setOnClickListener{
            if(!editing)enterEdit(false)
            if(editing)format()
        }
        undoButton.setOnClickListener{undo.undo()?.let{applyEditor(it)}}
        redoButton.setOnClickListener{undo.redo()?.let{applyEditor(it)}}
        firstButton.setOnClickListener{jump(false)}
        lastButton.setOnClickListener{jump(true)}
        prevButton.setOnClickListener{adjacent(-1)}
        nextButton.setOnClickListener{adjacent(1)}
        back.setOnClickListener{close()}
        edit.isEnabled=structured;edit.text=if(structured)"编辑" else "只读"
        edit.setOnClickListener{if(editing)enterRead()else enterEdit()}
        more.setOnClickListener{
            val actions=mutableListOf<Pair<String,()->Unit>>("阅读与字体设置" to {appearance.settings(this){applyAppearance()}},
                "上一章" to {adjacent(-1)},"下一章" to {adjacent(1)})
            if(DiaryFormat.dateOf(section.date)!=null)actions.add(0,"当天及附近照片" to {diaryPhotos(section.date){photoCaption()}})
            if(editing){
                actions.add(0,"撤销" to {undo.undo()?.let{applyEditor(it)}?:toast("没有可撤销的内容")})
                actions.add(1,"重做" to {undo.redo()?.let{applyEditor(it)}?:toast("没有可重做的内容")})
                actions.add(2,"Format · 本章" to {format()})
                if(section.chapter)actions.add(3,"从光标拆分" to {split()})
            }
            diaryMenu("章节",actions)
        }
        input.onParagraphEnter=enter@{
            if(!editing||!appearance.get().autoIndent||programmatic)return@enter false
            val value=input.text?:return@enter false
            val correction=DiaryFormat.enterParagraph(value,input.selectionStart,input.selectionEnd)?:return@enter false
            programmatic=true
            try{
                input.beginBatchEdit()
                try{value.replace(correction.start,correction.end,correction.replacement)
                    input.setSelection(correction.cursor.coerceIn(0,value.length))
                }finally{input.endBatchEdit()}
            }finally{programmatic=false}
            edited=true;status.text="正在保存…";handler.removeCallbacks(task);handler.postDelayed(task,250)
            undo.record(value.toString());updateShortcuts();centerTail()
            true
        }
        input.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                if(programmatic)return
                indentAt=if(s!=null&&appearance.get().autoIndent&&start+count<=s.length&&
                    ((count==1&&s[start]=='\n')||(count==2&&s.subSequence(start,start+2).toString()=="\r\n")))start+count else -1
                edited=true;status.text="正在保存…";handler.removeCallbacks(task);handler.postDelayed(task,250)
            }
            override fun afterTextChanged(s:android.text.Editable?){
                if(programmatic||s==null)return
                if(indentAt>=0){
                    val at=indentAt;indentAt=-1;val correction=DiaryFormat.paragraphBreak(s,at)
                    if(correction!=null){
                        programmatic=true
                        try{s.replace(correction.start,correction.end,correction.replacement);input.setSelection(correction.cursor.coerceIn(0,s.length))}finally{programmatic=false}
                    }
                }
                undo.record(s.toString());updateShortcuts();centerTail()
            }
        })
        d.setOnKeyListener{_,key,event->
            if(key==android.view.KeyEvent.KEYCODE_BACK&&event.action==android.view.KeyEvent.ACTION_UP){if(editing)enterRead()else close();true}else false
        }
        d.setOnDismissListener{
            handler.removeCallbacks(task);diaryFlush?.invoke();diaryFlush=null
            if(!isDestroyed){
                val next=nextPage
                if(next!=null){diaryBook=next.first.name;diaryVolume=next.second.volume;editDiary(next.first,next.second,startEditing=nextEditing,returnScreen=returnScreen)}
                else if(evidenceAnchor==null)show(returnScreen)
            }
        }
        d.show()
        d.window?.let{w->
            w.setLayout(-1,-1)
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            if(Build.VERSION.SDK_INT>=30){
                w.setDecorFitsSystemWindows(false)
                panel.setOnApplyWindowInsetsListener{view,insets->
                    val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    val ime=insets.getInsets(WindowInsets.Type.ime())
                    view.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom))
                    WindowInsets.CONSUMED
                }
                panel.requestApplyInsets()
            }
        }
        applyAppearance();updateStatus()
        if(structured&&(startEditing||resumeCursor>=0))enterEdit(false)
        else readerScroll.post{
            val offset=evidenceAnchor?.let{CognitionDiaryLink.highlight(reader.text,it).second}?:-1
            val layout=reader.layout
            if(offset>=0&&layout!=null)readerScroll.scrollTo(0,paper.top+reader.top+layout.getLineTop(layout.getLineForOffset(offset)))
            else readerScroll.scrollTo(0,prefs.getInt(readKey,0))
        }
    }
    private fun diaryApply(book:DiaryStore.Book,change:(String)->String,after:(DiaryStore.Book)->Unit={show(2)}){
        if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑");return}
        if(!DiaryFormat.isStructured(book.draft)){toast("旧格式只读，请先同步新版结构");return}
        try{val next=diaryStore.edit(book.name,book.draft,change(book.draft),"章节/卷操作",true);after(next)}
        catch(e:Exception){toast(e.message?:"日记修改失败，原文保留")}
    }
    private fun diaryTitleDialog(title:String,value:String,action:(String)->Unit){
        val input=EditText(this).apply{isSingleLine=true;setText(value)}
        val d=AlertDialog.Builder(this).setTitle(title).setView(input).setPositiveButton("确定",null).setNegativeButton("取消",null).create()
        d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val s=input.text.toString().trim()
            if(s.isBlank()||s.any{it=='｜'||it=='】'||it=='\n'||it=='\r'}){input.error="请输入有效卷名";return@setOnClickListener}
            d.dismiss();action(s)
        }
    }
    private fun diaryEntryDialog(book:DiaryStore.Book,volume:Int,after:DiaryFormat.Section?,editing:DiaryFormat.Section?=null){
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(8))}
        label(panel,"日期（YYYYMMDD，可留空或填无）",13f)
        val date=EditText(this).apply{isSingleLine=true;hint="YYYYMMDD";setText(editing?.date?:DiaryFormat.dateField(java.time.LocalDate.now().toString()))};panel.addView(date)
        label(panel,"标题（可留空）",13f)
        val title=EditText(this).apply{isSingleLine=true;setText(editing?.title.orEmpty())};panel.addView(title)
        val d=AlertDialog.Builder(this).setTitle(if(editing==null)"新建章节" else "编辑日期和标题")
            .setView(panel).setPositiveButton("确定",null).setNegativeButton("取消",null).create()
        d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val dt=date.text.toString().trim().ifBlank{"无"};val name=title.text.toString()
            if(runCatching{DiaryFormat.dateField(dt)}.isFailure){date.error="请输入有效 YYYYMMDD 日期或无";return@setOnClickListener}
            if(name.any{it=='｜'||it=='】'||it=='\n'||it=='\r'}){title.error="标题不能包含结构分隔符";return@setOnClickListener}
            d.dismiss()
            if(editing!=null)diaryApply(book,{DiaryFormat.renameChapter(it,editing,dt,name)})
            else diaryApply(book,{DiaryFormat.insertChapter(it,volume,after,name,dt)}){next->
                diaryBook=next.name;diaryVolume=volume;diaryQuery=""
                val chapters=DiaryFormat.parse(next.draft).sections.filter{it.volume==volume&&it.chapter}
                val old=DiaryFormat.parse(book.draft).sections.filter{it.volume==volume&&it.chapter}
                val index=if(after==null)old.size else old.count{it.start<=after.start}
                editDiary(next,chapters[index],startEditing=true)
            }
        }
    }
    private fun diaryChapterMenu(book:DiaryStore.Book,p:DiaryFormat.Parsed,s:DiaryFormat.Section){
        if(!DiaryFormat.isStructured(book.draft)||diaryRunning)return
        val sections=p.sections.filter{it.volume==s.volume&&it.chapter}
        val index=sections.indexOf(s)
        val actions=mutableListOf<Pair<String,()->Unit>>()
        actions.add("编辑标题与日期" to {diaryEntryDialog(book,s.volume,null,s)})
        actions.add("在此章后插入" to {diaryEntryDialog(book,s.volume,s)})
        val before=p.sections.filter{it.volume==s.volume&&it.start<s.start}.lastOrNull()
        if(before!=null)actions.add("在此章前插入" to {diaryEntryDialog(book,s.volume,before)})
        if(index>0)actions.add("上移一章" to {diaryApply(book,{DiaryFormat.moveChapter(it,s,s.volume,index-1)})})
        if(index<sections.lastIndex)actions.add("下移一章" to {diaryApply(book,{DiaryFormat.moveChapter(it,s,s.volume,index+1)})})
        actions.add("移动到指定位置" to {
            AlertDialog.Builder(this).setTitle("选择目标卷").setItems(p.volumes.map{it.title}.toTypedArray()){_,v->
                val vol=p.volumes[v]
                val targets=p.sections.filter{it.volume==vol.id&&it.chapter&&it!=s}
                val choices=listOf("最前面")+targets.map{"在「"+it.title.ifBlank{it.date}+"」后"}
                AlertDialog.Builder(this).setTitle("选择插入位置").setItems(choices.toTypedArray()){_,pos->
                    diaryApply(book,{DiaryFormat.moveChapter(it,s,vol.id,pos)}){diaryVolume=vol.id;diaryQuery="";show(2)}
                }.show()
            }.show()
        })
        if(index<sections.lastIndex)actions.add("与下一章合并" to {
            AlertDialog.Builder(this).setTitle("合并同卷相邻章节？").setMessage("第二章标题和日期保留在正文；操作前自动创建快照。")
                .setPositiveButton("合并"){_,_->diaryApply(book,{DiaryFormat.mergeNext(it,s)})}.setNegativeButton("取消",null).show()
        })
        actions.add("跨书移动" to {
            diaryChooseBook("移动到哪本书",book.name){target->
                diaryChooseVolume(target){v->
                    if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑");return@diaryChooseVolume}
                    try{
                        val pair=DiaryFormat.moveAcross(book.draft,s,target.draft,v)
                        diaryStore.editTogether(listOf(book to pair.first,target to pair.second),"跨书移动")
                        diaryBook=target.name;diaryVolume=v;show(2);toast("已移动，待上传")
                    }catch(e:Exception){toast(e.message?:"移动失败")}
                }
            }
        })
        actions.add("删除章节" to {
            AlertDialog.Builder(this).setTitle("删除此章节？").setMessage("仅修改本地草稿。上传前可查看 Diff，Git 历史仍保留已上传版本。")
                .setPositiveButton("删除"){_,_->if(!diaryRunning&&diaryFlush==null)try{diaryStore.deleteToTrash(book,s,s.volume);show(2)}catch(e:Exception){toast("删除失败，原文保留")}}.setNegativeButton("取消",null).show()
        })
        AlertDialog.Builder(this).setTitle(s.title.ifBlank{s.date}).setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}.show()
    }
    private fun diaryVolumeMenu(book:DiaryStore.Book,p:DiaryFormat.Parsed,volume:DiaryFormat.Volume){
        if(!DiaryFormat.isStructured(book.draft)||diaryRunning)return
        val index=p.volumes.indexOf(volume)
        val actions=mutableListOf<Pair<String,()->Unit>>()
        actions.add("修改卷名" to {diaryTitleDialog("卷名",volume.title){name->diaryApply(book,{DiaryFormat.renameVolume(it,volume.id,name)})}})
        if(index>0)actions.add("向前移动一卷" to {diaryApply(book,{DiaryFormat.moveVolume(it,volume.id,index-1)}){diaryVolume=index;show(2)}})
        if(index<p.volumes.lastIndex)actions.add("向后移动一卷" to {diaryApply(book,{DiaryFormat.moveVolume(it,volume.id,index+1)}){diaryVolume=index+2;show(2)}})
        if(p.volumes.size>1)actions.add("删除整卷" to {
            AlertDialog.Builder(this).setTitle("删除整卷及其所有章节？").setMessage("本操作会删除本地草稿中的整卷内容。上传前可查看 Diff。")
                .setPositiveButton("删除"){_,_->if(!diaryRunning&&diaryFlush==null)try{diaryStore.deleteToTrash(book,null,volume.id);diaryVolume=null;show(2)}catch(e:Exception){toast("删除失败，原文保留")}}
                .setNegativeButton("取消",null).show()
        })
        AlertDialog.Builder(this).setTitle(volume.title).setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}.show()
    }
    private fun diaryFormatBooks(books:List<DiaryStore.Book>){
        if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑");return}
        if(books.isEmpty()||books.any{!DiaryFormat.isStructured(it.draft)}){toast("请先同步新格式日记");return}
        val changes=try{books.map{it to DiaryFormat.formatBook(it.draft)}}catch(e:Exception){toast("格式化校验失败，原文保留");return}
        val modified=changes.filter{it.first.draft!=it.second}
        if(modified.isEmpty()){toast("排版已经统一");return}
        val addedLines=modified.sumOf{(book,next)->next.count{it=='\n'}-book.draft.count{it=='\n'}}
        AlertDialog.Builder(this).setTitle("统一段落排版")
            .setMessage("将格式化 "+modified.size+" 本，净增加空行 "+addedLines+"。正文段首两个全角空格、段落之间空一行；保留章节标记及非空白文字。本地自动保存，上传前可查看 Diff。")
            .setPositiveButton("格式化"){_,_->
                if(diaryRunning||diaryFlush!=null){toast("正在同步或编辑，请重试");return@setPositiveButton}
                var completed=0
                try{
                    // Preflight all snapshots before writing any book. Each write is atomic.
                    check(modified.all{diaryStore.read(it.first.name)==it.first}){"本地日记已变化，请重新操作"}
                    diaryStore.editTogether(modified,"全书排版");completed=modified.size
                    toast("已格式化 "+completed+" 本 · 待上传")
                }catch(e:Exception){toast("已完成 "+completed+" 本；其余未修改，请重试")}
                show(2)
            }.setNegativeButton("取消",null).show()
    }
    private fun diaryBack(){
        diaryBook=null;diaryVolume=null;diaryQuery="";show(2)
    }
    @Suppress("DEPRECATION")
    override fun onBackPressed(){
        if(screen==7&&txtPage?.back()==true)return
        if(screen in setOf(4,5,6,7))show(0) else if(screen==2&&diaryBook!=null&&diaryFlush==null)diaryBack() else super.onBackPressed()
    }
    private fun diaryText(value:String,size:Float,color:Int,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size;setTextColor(color)
        if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    private fun diaryTap(value:String,description:String,size:Float=14f,accent:Int=colors.blue,action:()->Unit)=
        diaryText(value,size,accent).apply{
            gravity=Gravity.CENTER;minHeight=dp(44);contentDescription=description
            isClickable=true;isFocusable=true
            val v=android.util.TypedValue()
            if(theme.resolveAttribute(android.R.attr.selectableItemBackground,v,true)&&v.resourceId!=0)setBackgroundResource(v.resourceId)
            setOnClickListener{action()}
        }
    private fun diaryLine(parent:LinearLayout){
        parent.addView(View(this).apply{setBackgroundColor(colors.line)},LinearLayout.LayoutParams(-1,dp(1).coerceAtLeast(1)))
    }
    private fun diaryToolbar(parent:LinearLayout,fill:(LinearLayout)->Unit){
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        parent.addView(row,LinearLayout.LayoutParams(-1,-2));fill(row)
    }
    private fun diaryMenu(title:String,actions:List<Pair<String,()->Unit>>){
        AlertDialog.Builder(this).setTitle(title).setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}.show()
    }
    private fun diarySearchBook(){
        val f=EditText(this).apply{isSingleLine=true;setText(diaryQuery);hint="日期、标题、正文"}
        AlertDialog.Builder(this).setTitle("搜索本书").setView(f).setPositiveButton("搜索"){_,_->diaryQuery=f.text.toString().trim();show(2)}
            .setNeutralButton("清除"){_,_->diaryQuery="";show(2)}.setNegativeButton("取消",null).show()
    }
    private fun diarySyncCaption(pending:Int)=if(diaryRunning)"同步中…" else if(pending>0)pending.toString()+" 本待上传" else "已同步"
    private fun diary(){
        val books=runCatching{diaryStore.books()}.getOrElse{label(body,"本地日记读取失败，未覆盖原文件");return}
        val pending=books.count{it.pending}
        val jotPending=runCatching{diaryStore.jots().count{!it.synced}}.getOrDefault(0)
        val syncTint=if(pending>0||jotPending>0)colors.amber else colors.blue
        val syncDescription=if(pending>0||jotPending>0)"有待上传记录，点击同步" else "上传及拉取"
        val chrome=diaryChrome?:body
        val book=books.firstOrNull{it.name==diaryBook}
        if(book==null){
            diaryToolbar(chrome){row->
                row.addView(View(this),LinearLayout.LayoutParams(0,dp(44),1f))
                row.addView(diaryTap("Diff","查看全部待上传差异",14f,if(pending>0||jotPending>0)colors.amber else colors.muted){diaryPendingDiff()},LinearLayout.LayoutParams(dp(48),dp(44)))
                if(diaryRunning){
                    val holder=FrameLayout(this).apply{contentDescription="日记同步进行中"}
                    val spinner=ProgressBar(this,null,android.R.attr.progressBarStyleSmall).apply{
                        isIndeterminate=true;indeterminateTintList=android.content.res.ColorStateList.valueOf(colors.blue)
                    }
                    holder.addView(spinner,FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER))
                    row.addView(holder,LinearLayout.LayoutParams(dp(52),dp(44)))
                }else row.addView(diaryTap("同步",syncDescription,14f,syncTint){diarySync()},LinearLayout.LayoutParams(dp(52),dp(44)))
                row.addView(diaryTap("下拉","从 Git 拉取日记，不上传草稿",14f,if(diaryRunning)colors.muted else colors.blue){diaryPull()}.apply{
                    isEnabled=!diaryRunning;isClickable=!diaryRunning
                },LinearLayout.LayoutParams(dp(46),dp(44)))
                row.addView(diaryTap("搜索","全局搜索",14f){diaryGlobalSearch()},LinearLayout.LayoutParams(dp(46),dp(44)))
                row.addView(diaryTap("⋯","更多日记功能",24f){
                    val actions=mutableListOf<Pair<String,()->Unit>>(
                        "时间轴 / 那年今日" to {diaryTimeline()},
                        "Git 历史" to {diaryHistory()},
                        "回收站" to {diaryTrash()},
                        "字数 / 热力图" to {diaryStats()})
                    if(books.size==DiaryFormat.books.size)actions.add("三本书统一排版" to {diaryFormatBooks(books)})
                    diaryMenu("日记工具",actions)
                },LinearLayout.LayoutParams(dp(44),dp(44)))
            }
            diaryLine(chrome)
            val pendingCaption=listOfNotNull(pending.takeIf{it>0}?.let{"${it} 本待上传"},jotPending.takeIf{it>0}?.let{"${it} 条碎碎念待传"}).joinToString(" · ")
            val statusCaption=if(diaryRunning)diaryStatus.ifBlank{"正在同步日记…"} else listOf(pendingCaption,diaryStatus).filter{it.isNotBlank()}.joinToString(" · ").ifBlank{diarySyncCaption(pending)}
            diaryText(statusCaption,12f,if(!diaryRunning&&pendingCaption.isNotBlank())colors.amber else colors.muted).apply{
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,dp(4),0,dp(4))
                setOnClickListener{diaryDiff("同步详情",statusCaption)};body.addView(this)
            }
            diaryToolbar(body){row->
                val jotUnfiled=runCatching{diaryStore.jots().count{!it.filed}}.getOrNull()
                row.addView(diaryTap("碎碎念"+(jotUnfiled?.takeIf{it>0}?.let{" "+it}?:""),"碎碎念，未分类 "+(jotUnfiled?.toString()?:"未知"),12f,colors.purple){
                    featureUsage.record(ThinkFeature.JOTS)
                    val credential=token
                    val pull:(()->Unit)?=if(credential.isBlank())null else { { DiaryRemote(applicationContext,credential).pullJots(diaryStore) } }
                    DiaryJotDialog.open(this,diaryStore,diaryExecutor,pull){if(!isDestroyed&&screen==2)show(2)}
                },LinearLayout.LayoutParams(0,dp(48),1f))
                row.addView(diaryTap("AI 日记","查看 AI 日记和知识图谱",14f,colors.purple){openAiDiary()},LinearLayout.LayoutParams(0,dp(48),1f))
            }
            if(books.isNotEmpty())diaryHeatmap(body,DiaryIndex.entries(books.associate{it.name to it.draft}))
            for(n in DiaryFormat.books){
                val b=books.firstOrNull{it.name==n}
                val p=b?.let{DiaryFormat.parse(it.draft)}
                val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL;setPadding(dp(4),dp(8),0,dp(8));minimumHeight=dp(76)}
                val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_VERTICAL}
                info.addView(diaryText(n,20f,colors.text,true))
                val meta=if(b==null||p==null)"尚未下载" else p.volumes.size.toString()+" 卷 · "+p.sections.count{it.chapter}+" 章"
                info.addView(diaryText(meta,12f,colors.muted))
                if(b?.pending==true)info.addView(diaryText("待上传",12f,colors.amber))
                row.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                info.isClickable=true;info.isFocusable=true;info.contentDescription=n+" 作品管理"
                info.setOnClickListener{if(b!=null){diaryBook=n;diaryVolume=null;diaryQuery="";show(2)}else toast("请先同步")}
                val canWrite=b!=null&&!diaryRunning
                val latestVolume=p?.volumes?.lastOrNull()
                row.addView(diaryTap("续写","继续编辑 "+n,14f,if(canWrite)colors.blue else colors.muted){if(b!=null)diaryContinue(b)}.apply{
                    isEnabled=canWrite;isClickable=canWrite
                },LinearLayout.LayoutParams(dp(48),dp(48)))
                val canAdd=canWrite&&b!=null&&DiaryFormat.isStructured(b.draft)&&latestVolume!=null
                row.addView(diaryTap("新增一章","在 "+n+" 的最后一卷新增章节",14f,if(canAdd)colors.blue else colors.muted){
                    if(b!=null&&latestVolume!=null&&!diaryRunning)diaryEntryDialog(b,latestVolume.id,null)
                }.apply{isEnabled=canAdd;isClickable=canAdd},LinearLayout.LayoutParams(dp(80),dp(48)))
                row.addView(diaryTap("›","打开 "+n,24f){info.performClick()},LinearLayout.LayoutParams(dp(32),dp(48)))
                body.addView(row);diaryLine(body)
            }
            return
        }
        val structured=DiaryFormat.isStructured(book.draft)
        val p=DiaryFormat.parse(book.draft)
        var volume=p.volumes.firstOrNull{it.id==diaryVolume}?:p.volumes.lastOrNull()?:return
        diaryVolume=volume.id
        val newestFirst=prefs.getBoolean("diary_directory_reverse",true)
        val expansionKey="diary/expanded/"+book.name
        fun groupKey(v:DiaryFormat.Volume)=v.id.toString()+":"+v.title
        val expanded=prefs.getStringSet(expansionKey,null)?.toMutableSet()?:mutableSetOf(groupKey(volume))
        val searching=diaryQuery.isNotBlank()
        val title=diaryText("目录",17f,colors.text,true).apply{gravity=Gravity.CENTER_VERTICAL}
        diaryToolbar(chrome){row->
            row.addView(title,LinearLayout.LayoutParams(0,dp(48),1f))
            if(structured)row.addView(diaryTap("新增一章","新建章节（当前分卷）",14f,if(diaryRunning)colors.muted else colors.blue){
                if(!diaryRunning)diaryEntryDialog(book,volume.id,null)
            }.apply{isEnabled=!diaryRunning;isClickable=!diaryRunning},LinearLayout.LayoutParams(dp(80),dp(48)))
            row.addView(diaryTap("⌕","搜索本书",25f){diarySearchBook()},LinearLayout.LayoutParams(dp(48),dp(48)))
            row.addView(diaryTap("⋯","作品更多操作",24f){
                val actions=mutableListOf<Pair<String,()->Unit>>(
                    "继续编辑" to {diaryContinue(book)},
                    (if(newestFirst)"目录改为正序" else "目录改为倒序") to {
                        prefs.edit().putBoolean("diary_directory_reverse",!newestFirst).apply();show(2)
                    },
                    "本地历史" to {diarySnapshotList(book)},
                    "本地 Diff" to {diaryDiff(book.name+" · 未上传差异",DiaryFormat.diff(book.baseline,book.draft))},
                    "Git 历史" to {diaryHistory()},
                    "回收站" to {diaryTrash()})
                if(structured){
                    actions.add("全本排版" to {diaryFormatBooks(listOf(book))})
                    actions.add("卷管理 · "+volume.title to {diaryVolumeMenu(book,p,volume)})
                    actions.add("新建卷" to {diaryTitleDialog("卷名",java.time.LocalDate.now().year.toString()){name->
                        diaryApply(book,{DiaryFormat.addVolume(it,name)}){next->diaryVolume=DiaryFormat.parse(next.draft).volumes.last().id
                            prefs.edit().remove(expansionKey).apply();diaryQuery="";show(2)}
                    }})
                }
                actions.add("GitHub 原文" to {link("https://github.com/"+DIARY_REPO)})
                diaryMenu(book.name+" · 管理",actions)
            },LinearLayout.LayoutParams(dp(44),dp(48)))
        }
        val sections=p.sections.filter{s->
            (!searching||s.title.contains(diaryQuery,true)||s.date.contains(diaryQuery,true)||DiaryFormat.displayBody(book.draft,s).contains(diaryQuery,true))&&
            (s.kind!="卷"||DiaryFormat.displayBody(book.draft,s).isNotBlank())
        }
        val numbers=p.sections.filter{it.chapter}.groupBy{it.volume}
        val groups=p.volumes.let{if(newestFirst)it.asReversed() else it}.filter{v->!searching||sections.any{it.volume==v.id}}
        val panels=linkedMapOf<DiaryFormat.Volume,ExpandableLayout>()
        val indicators=linkedMapOf<DiaryFormat.Volume,TextView>()
        val headings=linkedMapOf<DiaryFormat.Volume,TextView>()
        fun rememberExpanded(){if(!searching)prefs.edit().putStringSet(expansionKey,expanded.toSet()).apply()}
        fun choose(v:DiaryFormat.Volume){
            volume=v;diaryVolume=v.id
            headings.forEach{(key,view)->view.setTextColor(if(key.id==v.id)colors.blue else colors.text)}
        }
        diaryToolbar(chrome){row->
            val summary=if(searching)"搜索："+diaryQuery else p.volumes.size.toString()+" 卷 · "+p.sections.count{it.chapter}+" 章"+(if(book.pending)" · 待上传" else "")
            row.addView(diaryText(summary,12f,colors.muted).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END},LinearLayout.LayoutParams(0,-2,1f))
            row.addView(diaryTap(if(searching)"清除" else "续写","继续编辑或清除搜索",13f){
                if(searching){diaryQuery="";show(2)}else diaryContinue(book)
            },LinearLayout.LayoutParams(dp(48),dp(40)))
            if(!searching)row.addView(diaryTap("折叠","折叠所有分卷",12f){
                expanded.clear();rememberExpanded()
                panels.forEach{(v,panel)->panel.collapse();indicators[v]?.animate()?.rotation(-90f)?.setDuration(220)?.start()}
            },LinearLayout.LayoutParams(dp(48),dp(40)))
        }
        diaryLine(chrome)
        if(!structured)diaryText("旧格式只读，请先同步新版结构。",13f,colors.amber).apply{setPadding(0,dp(8),0,dp(8));body.addView(this)}
        if(groups.isEmpty())label(body,"暂无内容")
        val scrollKey="diary/directory-scroll/"+book.name
        val directoryScroll=body.parent as? ScrollView
        for(v in groups){
            val contents=DiaryDirectory.order(sections.filter{it.volume==v.id},newestFirst)
            val group=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL
                background=shape(colors.bg,0)
            }
            body.addView(group,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(2);bottomMargin=dp(2)})
            val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(48);setPadding(dp(2),0,0,0);background=shape(colors.panel,8)}
            val arrow=diaryText("⌄",24f,colors.muted).apply{gravity=Gravity.CENTER;contentDescription="展开或折叠 "+v.title}
            indicators[v]=arrow;header.addView(arrow,LinearLayout.LayoutParams(dp(32),dp(48)))
            val heading=diaryText(v.title,17f,if(v.id==volume.id)colors.blue else colors.text,true)
            headings[v]=heading
            header.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
            header.addView(diaryText((if(searching)contents.count{it.chapter}else numbers[v.id]?.size?:0).toString()+" 章",12f,colors.muted))
            if(structured)header.addView(diaryTap("⋯","管理 "+v.title,22f,colors.muted){
                choose(v);diaryVolumeMenu(book,p,v)
            },LinearLayout.LayoutParams(dp(44),dp(48)))
            group.addView(header)
            val panel=ExpandableLayout(this).apply{
                setOrientation(ExpandableLayout.VERTICAL);setDuration(if(android.animation.ValueAnimator.areAnimatorsEnabled())180 else 0);setParallax(0f)
            }
            panels[v]=panel
            val inner=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),0,0,dp(2))}
            panel.addView(inner,FrameLayout.LayoutParams(-1,-2));group.addView(panel,LinearLayout.LayoutParams(-1,-2))
            var loaded=false
            fun populate(){
                if(loaded)return
                loaded=true
                if(contents.isEmpty())inner.addView(diaryText("暂无章节",13f,colors.muted))
                for(s in contents){
                    val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(48)}
                    val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),dp(3),dp(4),dp(3))}
                    val idx=numbers[s.volume]?.indexOf(s)?.plus(1)?:0
                    val name=DiaryDirectory.title(s)
                    info.addView(diaryText(name,16f,colors.text).apply{
                        text=diaryHighlight(name,diaryQuery);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                    })
                    val detail=if(s.chapter)"第"+idx+"章 · "+(if(name==DiaryDirectory.dateLabel(s.date))"" else DiaryDirectory.dateLabel(s.date)+" · ") else ""
                    info.addView(diaryText(detail+DiaryFormat.wordCount(DiaryFormat.displayBody(book.draft,s))+" 字",12f,colors.muted))
                    row.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                    info.isClickable=true;info.isFocusable=true;info.setOnClickListener{if(!diaryRunning){
                        choose(v);prefs.edit().putInt(scrollKey,directoryScroll?.scrollY?:0).apply();editDiary(book,s)
                    }}
                    if(s.chapter&&structured)row.addView(diaryTap("⋮","章节操作 "+name,20f,colors.muted){choose(v);diaryChapterMenu(book,p,s)},LinearLayout.LayoutParams(dp(48),dp(48)))
                    inner.addView(row);diaryLine(inner)
                }
            }
            val open=searching||groupKey(v) in expanded
            if(open){populate();panel.expand(false)}else panel.visibility=View.GONE
            arrow.rotation=if(open)0f else -90f
            header.isClickable=true;header.isFocusable=true
            header.contentDescription=v.title+"，点击展开或折叠"
            header.setOnClickListener{
                val next=!panel.isExpanded
                if(next){populate();choose(v);expanded.add(groupKey(v));panel.expand()}
                else{expanded.remove(groupKey(v));panel.collapse()}
                rememberExpanded();arrow.animate().rotation(if(next)0f else -90f).setDuration(220).start()
            }
        }
        if(!searching)directoryScroll?.post{directoryScroll.scrollTo(0,prefs.getInt(scrollKey,0))}
    }
    private fun records():JSONArray {
        // Migrate legacy local entries once, with stable IDs so retries cannot duplicate them.
        val old=JSONArray(prefs.getString("beliefs","[]"))
        for(i in 0 until old.length()){
            val r=old.getJSONObject(i)
            val id=java.util.UUID.nameUUIDFromBytes(("legacy:"+i+":"+r.toString()).toByteArray(Charsets.UTF_8)).toString()
            archive.save("belief",r,id,r.optString("time"))
        }
        if(old.length()>0)prefs.edit().remove("beliefs").commit()
        return JSONArray(archive.entries("belief").map{it.getJSONObject("payload")})
    }
    private val cognitionFile by lazy{android.util.AtomicFile(java.io.File(filesDir,"cognition-current.json"))}
    private var cognitionBusy=false
    private var cognitionMessage=""
    private var cognitionCategory=""
    private var cognitionQuery=""
    private var cognitionChanges=false
    private var horizonSyncing=false
    private var horizonMessage=""
    private fun syncHorizon(upload:Boolean){
        if(horizonSyncing)return
        if(token.isBlank()){toast("请先在设置里配置私有 My Diary 的 GitHub 凭据");return}
        val local=HorizonLocal(this)
        val snapshot=runCatching{local.state()}.getOrElse{
            toast("本机茧房历史无法读取，已保留原数据");return
        }
        val credentials=token
        horizonSyncing=true
        horizonMessage=if(upload)"正在上传标记…" else "正在下载卡片与标记…"
        if(screen==6)show(6)
        executor.execute{
            val result=runCatching{
                val cloud=HorizonCloud(applicationContext,credentials)
                val catalog=if(upload)null else cloud.catalog()
                val remote=if(upload)cloud.upload(snapshot.events,snapshot.remoteSeen) else cloud.read()
                require(remote.sha!=null||!snapshot.remoteSeen){"远端历史文件找不到，本机记录保留"}
                remote to catalog
            }
            runOnUiThread{
                if(isDestroyed||isFinishing)return@runOnUiThread
                horizonSyncing=false
                val merged=result.mapCatching{(remote,catalog)->
                    val latest=local.state()
                    val events=HorizonHistory.merge(latest.events,remote.events)
                    local.persist(HorizonLocal.State(events,remote.events,latest.remoteSeen||remote.sha!=null))
                    catalog?.let(local::saveCatalog)
                    if(upload)"上传已核对" else "下载完成"
                }
                horizonMessage=merged.getOrElse{
                    "同步未完成，本机保留："+(it.message?:"请重试").replace(credentials,"[凭据]").take(110)
                }
                if(screen==6)show(6)
            }
        }
    }
    private fun horizon(){
        val storage=getSharedPreferences("horizon_notes",MODE_PRIVATE)
        val local=HorizonLocal(this)
        val notes=runCatching{HorizonNotes.decode(storage.getString("notes",null)?:"[]")}.getOrElse{
            label(body,"本机记录无法读取，已保留原数据。",14f);return
        }
        val state=runCatching{local.state()}.getOrElse{
            label(body,"本机反应历史无法读取，已保留原数据。",14f);return
        }
        val facts=local.catalog()
        val byId=facts.associateBy{it.id}
        val latest=HorizonHistory.latest(state.events)
        val confirmedIds=state.confirmed.mapTo(hashSetOf()){it.id}
        val pending=state.events.count{it.id !in confirmedIds}
        val ordered=facts.map{it.asNote()}+notes
        val tools=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        body.addView(tools)
        tools.addView(diaryText("${facts.size} 条事实 · ${pending} 待上传",13f,colors.muted).apply{
            gravity=Gravity.CENTER_VERTICAL
        },LinearLayout.LayoutParams(0,dp(48),1f))
        fun choose(){
            AlertDialog.Builder(this).setTitle("茧房 · 全部记录")
                .setItems(ordered.map{(byId[it.id]?.topic?:it.kind.label)+" · "+it.title}.toTypedArray()){_,index->
                    val n=ordered[index];showHorizonNote(notes,n,byId[n.id])
                }.setNegativeButton("关闭",null).show()
        }
        tools.addView(diaryTap("列表","查看全部记录",13f){choose()},LinearLayout.LayoutParams(dp(46),dp(48)))
        tools.addView(diaryTap("同步","下载卡片和历史，或上传标记",13f){
            if(horizonSyncing)toast(horizonMessage) else AlertDialog.Builder(this).setTitle("茧房同步")
                .setItems(arrayOf("下载卡片与历史","上传标记历史")){_,i->syncHorizon(i==1)}
                .setNegativeButton("关闭",null).show()
        },LinearLayout.LayoutParams(dp(46),dp(48)))
        tools.addView(diaryTap("＋","新增本机记录",17f){
            val kinds=HorizonKind.entries
            AlertDialog.Builder(this).setTitle("添加哪种记录？")
                .setItems(kinds.map{it.label+"｜"+it.description}.toTypedArray()){_,index->editHorizon(notes,null,kinds[index])}
                .setNegativeButton("取消",null).show()
        },LinearLayout.LayoutParams(dp(38),dp(48)))
        if(horizonMessage.isNotBlank())label(body,horizonMessage,12f)
        val nodes=ordered.mapIndexed{i,n->
            val marks=latest[n.id].orEmpty()
            val f=byId[n.id]
            WelfareGraphView.Node(i+1,n.title,f?.topic?:n.kind.label,
                marks.values.any{it.value.visible()},marks[HorizonAxis.ACTION]?.value==HorizonReaction.TRIED,f?.keyword.orEmpty())
        }
        var graph:WelfareGraphView?=null
        val surface=WelfareGraphView(this,nodes,nodes,explicitRelations=emptyList(),persistentSelection=true,centerSparse=true,quietOverview=true){id->
            id?.let{ordered.getOrNull(it-1)}?.let{showHorizonNote(notes,it,byId[it.id]){graph?.selectNode(null)}}
        }
        graph=surface
        surface.contentDescription="茧房星图，点击一颗星打开，缩放查看关键词；也可以用列表。"
        body.addView(surface,LinearLayout.LayoutParams(-1,0,1f))
        label(body,"点星看事实与出处，缩放看关键词",13f)
    }
    private fun showHorizonNote(notes:List<HorizonNote>,note:HorizonNote,fact:HorizonFacts.Entry?,onClose:()->Unit={}){
        val local=HorizonLocal(this)
        val original=runCatching{local.state()}.getOrElse{toast("本机历史无法读取，未改动");return}
        val originalMarks=HorizonHistory.latest(original.events)[note.id].orEmpty()
        val view=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(8))
        }
        label(view,(fact?.topic?:note.kind.label)+"\n\n"+note.detail,16f)
        listOfNotNull(fact?.source,fact?.extraSource).forEachIndexed{i,url->
            button(view,if(fact?.extraSource==null)"查看出处" else "查看出处 ${i+1}"){
                runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)))}
                    .onFailure{toast("无法打开出处")}
            }
        }
        val choices=HorizonAxis.entries.associateWith{axis->
            label(view,axis.label,14f)
            val previous=originalMarks[axis]?.value
            val options=HorizonReaction.choices(axis,previous==HorizonReaction.OLD_KNOWN).sortedBy{it.visible()}
            val control=android.widget.Spinner(this).apply{
                adapter=android.widget.ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,options.map{it.label})
                setSelection(options.indexOfFirst{it==previous}.coerceAtLeast(0))
                contentDescription=axis.label
                minimumHeight=dp(48)
            }
            view.addView(control,LinearLayout.LayoutParams(-1,-2))
            options to control
        }
        val entries=original.events.filter{it.card==note.id}.asReversed()
        if(entries.isNotEmpty())button(view,"看变化历史 · ${entries.size} 次"){
            val date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
            AlertDialog.Builder(this).setTitle("标记历史")
                .setItems(entries.map{
                    (if(it.time==0L)"旧版导入" else date.format(java.util.Date(it.time)))+
                        " · "+it.value.axis.label+"："+it.value.label
                }.toTypedArray(),null).setPositiveButton("关闭",null).show()
        }
        val builder=AlertDialog.Builder(this).setTitle(note.title)
            .setView(ScrollView(this).apply{addView(view)})
            .setNegativeButton("取消",null).setPositiveButton("保存",null)
        if(fact==null)builder.setNeutralButton("编辑"){_,_->editHorizon(notes,note,note.kind)}
        val dialog=builder.create();dialog.setOnDismissListener{onClose()};dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val result=runCatching{
                val now=local.state()
                val changes=choices.mapNotNull{(axis,selection)->
                    val v=selection.first[selection.second.selectedItemPosition]
                    val before=originalMarks[axis]?.value
                    if(v==before||(before==null&&!v.visible()))null
                    else HorizonEvent(java.util.UUID.randomUUID().toString(),note.id,v,System.currentTimeMillis())
                }
                if(changes.isNotEmpty())local.persist(now.copy(events=HorizonHistory.merge(now.events,changes)))
            }
            result.onSuccess{dialog.dismiss();if(screen==6)show(6)}
                .onFailure{toast("标记未保存，原记录保留")}
        }
    }
    private fun editHorizon(current:List<HorizonNote>,old:HorizonNote?,kind:HorizonKind){
        val editor=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(8))
        }
        val title=android.widget.EditText(this).apply{
            hint="标题";setSingleLine(true);setText(old?.title.orEmpty())
            filters=arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        val detail=android.widget.EditText(this).apply{
            hint=kind.prompt;gravity=Gravity.TOP;minLines=3;maxLines=6
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(old?.detail.orEmpty())
            filters=arrayOf(android.text.InputFilter.LengthFilter(2000))
        }
        editor.addView(title);editor.addView(detail)
        val dialog=AlertDialog.Builder(this).setTitle(kind.label)
            .setView(editor).setNegativeButton("取消",null).setPositiveButton("保存",null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val heading=title.text.toString().trim()
            val bodyText=detail.text.toString().trim()
            if(heading.isEmpty()){title.error="请填标题";return@setOnClickListener}
            if(bodyText.isEmpty()){detail.error="请填内容";return@setOnClickListener}
            val note=HorizonNote(old?.id?:java.util.UUID.randomUUID().toString(),kind,heading,bodyText)
            val next=HorizonNotes.upsert(current,note)
            val storage=getSharedPreferences("horizon_notes",MODE_PRIVATE)
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.isEnabled=false
            executor.execute{
                val saved=runCatching{storage.edit().putString("notes",HorizonNotes.encode(next)).commit()}.getOrDefault(false)
                runOnUiThread{
                    if(isDestroyed||isFinishing)return@runOnUiThread
                    if(saved){dialog.dismiss();if(screen==6)show(6)}
                    else {save.isEnabled=true;toast("保存失败，原记录未改动")}
                }
            }
        }
    }
    private fun openWelfare(){
        featureUsage.record(ThinkFeature.WELFARE)
        WelfareBoard(this,prefs){if(!isDestroyed&&screen==3)show(3)}.open()
    }
    private fun welfarePanel(){
        val selected=WelfareCatalog.decode(prefs.getStringSet("cognition_welfare_selection_v1",emptySet()).orEmpty())
        actionCard(body,"福利星球 · 已点亮 ${selected.size}/${WelfareCatalog.options.size}",
            "星图 · 双击点亮 · 编辑可记录实验反馈",colors.purple){
            openWelfare()
        }
    }

    private fun openMonthlyReview(){
        MonthlyReviewDialog(this,token,executor){if(!isDestroyed&&screen==3)show(3)}.open()
    }
    private var atlasViewer:Atlas3D?=null
    private fun openAtlasViewer(){
            if(atlasViewer==null){
                runCatching{
                    val viewer=Atlas3D(this,executor,token)
                    atlasViewer=viewer
                    viewer.show{if(atlasViewer===viewer)atlasViewer=null}
                }.onFailure{
                    atlasViewer=null
                    android.widget.Toast.makeText(this,"图谱启动失败，请检查系统 WebView",android.widget.Toast.LENGTH_LONG).show()
                }
            }
    }
    private fun openAiDiary(){
        diaryPanel("AI 日记"){p,d->
            button(p,"3D 知识图谱"){d.dismiss();openAtlasViewer()}
            val status=label(p,"正在从私有日记仓库读取…",14f)
            val credential=token
            if(credential.isBlank()){status.text="请先配置日记仓库 PAT";return@diaryPanel}
            diaryExecutor.execute{
                val result=runCatching{DiaryRemote(applicationContext,credential).pullAiDiary()}
                runOnUiThread{
                    if(isDestroyed||!d.isShowing)return@runOnUiThread
                    result.onSuccess{raw->
                        if(raw==null){status.text="暂无 AI 日记。请先通过 AI 聊天整理上传。"}
                        else {
                            val entries=DiaryIndex.entries(mapOf("AI日记" to raw)).sortedByDescending{it.section.date}
                            status.text="私仓 · "+entries.size+" 篇 · 只读"
                            if(entries.isEmpty())label(p,raw,15f)
                            else entries.forEach{e->
                                button(p,e.section.date+" · "+e.title){
                                    diaryPanel(e.title){content,_->
                                        label(content,e.section.date,12f)
                                        label(content,e.body,16f)
                                    }
                                }
                            }
                        }
                    }.onFailure{status.text="AI 日记读取失败，请检查网络及私仓权限。"}
                }
            }
        }
    }
    private fun brain(){
        actionCard(body,"3D 知识图谱","全量 · 知识点 · 领域 · 来源 · 版本谱系",colors.green){
            openAtlasViewer()
        }
        val reviewStore=MonthlyReviewStore(this)
        val pending=runCatching{reviewStore.pending().size}.getOrDefault(0)
        actionCard(body,"月度认知复盘",reviewStore.due().toString()+" · "+if(pending>0)"待完成 "+pending+" 期" else "已完成 · 查看历史",if(pending>0)Color.rgb(215,65,65) else colors.green){openMonthlyReview()}
        actionCard(body,"生活知识库","按专题查记录和出处 · 红色标出知识盲区与信息茧房线索",colors.purple){
            LifeKnowledgeDialog.open(this,executor)
        }
        actionCard(body,"认知星图与模型","星图 · 时间轴 · 模型 · 原文证据",colors.purple){
            featureUsage.record(ThinkFeature.COGNITION_MODELS)
            CognitionEvidenceDialog.open(this,token,executor)
        }
        welfarePanel()
        actionCard(body,"研究资料总览","有效记录 · 批量归类 · 删除与 MD 预览",colors.purple){
            val catalog=WelfareSync(this,prefs,"").cachedCatalog()?.map{WelfareCatalog.Option(it.id,it.category,it.title,it.keyword?:it.title.take(3))}?:WelfareCatalog.options
            ResearchOverview.open(this,prefs,catalog){ }
        }
        actionCard(body,"现实反馈 · 实验记录","从福利星球记录假设、投入和真实反馈；按时间查看",colors.green){
            timelineKind="实验";timelineScope="全部日期";timelinePage=0;show(0)
        }
        val cached=runCatching{CognitionRun.parse(String(cognitionFile.readFully(),Charsets.UTF_8))}.getOrNull()
        val overview=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(9))
            background=shape(colors.panel,12,colors.line)
        }
        body.addView(overview,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
        val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        overview.addView(top,LinearLayout.LayoutParams(-1,-2))
        val heading=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        heading.addView(diaryText("AI 问卷",20f,colors.text,true))
        heading.addView(diaryText("只读，由 AI 作答",12f,colors.muted))
        top.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        top.addView(diaryTap(if(cognitionBusy)"刷新中" else "刷新","从私有 mydiary 刷新认知问卷",13f){
            if(cognitionBusy)return@diaryTap
            if(token.isBlank()){toast("请先配置 GitHub PAT");return@diaryTap}
            cognitionBusy=true;cognitionMessage="";show(3)
            val credential=token
            executor.execute{
                val result=runCatching{
                    val raw=Source(applicationContext,credential).cognitionDocument()
                    CognitionRun.parse(raw)
                    val stream=cognitionFile.startWrite()
                    try{stream.write(raw.toByteArray(Charsets.UTF_8));cognitionFile.finishWrite(stream)}
                    catch(e:Exception){cognitionFile.failWrite(stream);throw e}
                }
                runOnUiThread{
                    cognitionBusy=false
                    cognitionMessage=if(result.isSuccess)"已刷新" else "读取或校验失败，保留原缓存"
                    if(!isDestroyed&&screen==3)show(3)
                }
            }
        }.apply{isEnabled=!cognitionBusy},LinearLayout.LayoutParams(dp(64),dp(48)))
        val more=diaryTap("⋯","认知更多操作",19f){}
        more.setOnClickListener{
            PopupMenu(this,more).apply{
                menu.add("问卷历史 / Diff").setOnMenuItemClickListener{
                    if(token.isBlank())toast("请先配置 GitHub PAT")
                    else GitHistoryViewer(this@MainActivity,token,executor).open(CognitionRun.REPO,onlyPath=CognitionRun.PATH)
                    true
                }
                menu.add("旧观点记录").setOnMenuItemClickListener{
            val old=records()
            val content=(0 until old.length()).reversed().joinToString("\n\n"){i->
                val r=old.getJSONObject(i);r.optString("topic")+"\n"+r.optString("time")+"\n"+r.optString("belief")+"\n"+r.optString("reason")
            }.ifBlank{"没有旧观点"}
            AlertDialog.Builder(this@MainActivity).setTitle("旧观点 · ${old.length()} 条").setMessage(content).setPositiveButton("关闭",null).show()
                    true
                }
            }.show()
        }
        top.addView(more,LinearLayout.LayoutParams(dp(48),dp(48)))
        if(cached==null){
            label(overview,when{
                cognitionBusy->"正在读取问卷…"
                cognitionMessage.isNotBlank()->cognitionMessage
                else->"还没有本机问卷。点「刷新」读取已发布的答案。"
            },13f)
            return
        }
        label(overview,"问卷 V${cached.questionnaireVersion} · 答案 V${cached.answerVersion} · ${cached.date}",12f)
        val metrics=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        overview.addView(metrics)
        listOf(Triple("事实",cached.count("FACT"),colors.green),Triple("推断",cached.count("INFERENCE"),colors.purple),
            Triple("未知",cached.count("UNKNOWN"),colors.amber)).forEach{(name,count,tone)->
            metrics.addView(diaryText("$name $count",13f,tone,true).apply{
                gravity=Gravity.CENTER;setPadding(dp(2),dp(4),dp(2),dp(4));background=shape(colors.bg,7)
            },LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(2),dp(2),dp(2))})
        }
        if(cached.coverage.isNotBlank()||cognitionMessage.isNotBlank()||cognitionBusy)
            label(overview,listOf(cached.coverage,if(cognitionBusy)"正在后台读取，仍可浏览缓存" else cognitionMessage)
                .filter{it.isNotBlank()}.joinToString("\n"),12f)

        val search=EditText(this).apply{
            hint="搜索题目或答案";contentDescription="搜索认知题目或答案";isSingleLine=true
            setText(cognitionQuery);setTextColor(colors.text);setHintTextColor(colors.muted)
            setPadding(dp(12),0,dp(12),0);background=shape(colors.panel,9,colors.line)
        }
        body.addView(search,LinearLayout.LayoutParams(-1,dp(48)).apply{bottomMargin=dp(4)})
        val controls=LinearLayout(this)
        body.addView(controls)
        val categories=listOf("")+cached.items.map{it.category}.distinct()
        if(cognitionCategory !in categories)cognitionCategory=""
        val category=diaryTap("分类","筛选问卷分类",13f){}
        category.maxLines=1;category.ellipsize=android.text.TextUtils.TruncateAt.END
        val changes=diaryTap("仅看变化","切换仅看变化",13f){}
        controls.addView(category,LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(changes,LinearLayout.LayoutParams(0,dp(48),1f))
        val counter=label(body,"",12f)
        counter.setTextIsSelectable(false)
        val answers=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        body.addView(answers)
        fun renderAnswers(){
            category.text=cognitionCategory.ifBlank{"全部分类"}+" ▾"
            category.contentDescription="筛选问卷分类："+cognitionCategory.ifBlank{"全部"}
            changes.isSelected=cognitionChanges
            changes.text=if(cognitionChanges)"✓ 仅看变化" else "仅看变化"
            changes.background=shape(if(cognitionChanges)colors.selected else colors.bg,9)
            val rows=cached.filtered(cognitionCategory,cognitionQuery,cognitionChanges)
            counter.text="显示 ${rows.size} / ${cached.items.size} 道题"
            answers.removeAllViews()
            if(rows.isEmpty()){
                label(answers,"没有匹配的题目，取消筛选或换个关键词试试。",13f)
                return
            }
            val grouped=rows.groupBy{if(it.id=="META")"附加题" else it.category}
            for((section,items) in grouped){
                val title=label(answers,section+" · "+items.size,14f)
                title.setTextColor(colors.purple);title.setTypeface(title.typeface,Typeface.BOLD)
                val group=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(colors.panel,10,colors.line)}
                answers.addView(group,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
                items.forEachIndexed{i,item->
                    val (state,tone)=when(item.certainty){
                        "FACT"->"明确事实" to colors.green
                        "INFERENCE"->"推断" to colors.purple
                        else->"未知" to colors.amber
                    }
                    val change=when(item.change){"INITIAL"->"首次作答";"CHANGED"->"答案变化";"EVIDENCE"->"新增证据";else->"无变化"}
                    val row=LinearLayout(this).apply{
                        orientation=LinearLayout.VERTICAL;minimumHeight=dp(48);setPadding(dp(12),dp(8),dp(12),dp(8))
                        isClickable=true;isFocusable=true
                        contentDescription=item.question+"，"+state+"，"+change+"，查看答案和依据"
                        setOnClickListener{
                            AlertDialog.Builder(this@MainActivity).setTitle(item.question)
                                .setMessage(item.answer+"\n\n"+state+" · "+change+"\n\n依据\n"+item.evidence.joinToString("\n"))
                                .setPositiveButton("关闭",null).show()
                        }
                    }
                    row.addView(diaryText(item.question+"  ›",15f,colors.text,true))
                    row.addView(diaryText(item.answer,13f,colors.muted).apply{
                        maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END
                    })
                    row.addView(diaryText(item.id+" · "+state+(if(item.change=="UNCHANGED")"" else " · "+change),11f,tone))
                    group.addView(row,LinearLayout.LayoutParams(-1,-2))
                    if(i<items.lastIndex)group.addView(View(this).apply{setBackgroundColor(colors.line)},
                        LinearLayout.LayoutParams(-1,dp(1)).apply{setMargins(dp(12),0,dp(12),0)})
                }
            }
        }
        category.setOnClickListener{
            AlertDialog.Builder(this).setTitle("认知分类").setSingleChoiceItems(
                categories.map{it.ifBlank{"全部"}}.toTypedArray(),categories.indexOf(cognitionCategory)){d,i->
                cognitionCategory=categories[i];d.dismiss();renderAnswers()
            }.setNegativeButton("关闭",null).show()
        }
        changes.setOnClickListener{cognitionChanges=!cognitionChanges;renderAnswers()}
        search.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                cognitionQuery=s?.toString().orEmpty().trim();renderAnswers()
            }
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        renderAnswers()
    }
    private fun kindTitle(kind:String)=when(kind){
        "repositories"->"仓库列表";"development"->"构建 / 测试";"releases"->"版本 / 下载统计";"diary"->"日记提交";"downloads"->"下载趋势";"belief"->"认知观点";"experiment"->"实验记录";else->kind
    }
    private fun showRecord(r:Archive.Record,repo:String){
        val box=ScrollView(this)
        val text=TextView(this).apply{setPadding(dp(16),dp(12),dp(16),dp(16));textSize=13f;setTextIsSelectable(true);text="读取中…"}
        box.addView(text)
        val dialog=AlertDialog.Builder(this).setTitle(kindTitle(r.kind)+" · "+r.title).setView(box).setNegativeButton("关闭",null)
        if(r.sent)dialog.setNeutralButton("GitHub 原文"){_,_->link("https://github.com/$repo/blob/HEAD/"+r.path)}
        dialog.show()
        // Preview reads local data only, and does not queue behind a running upload.
        kotlin.concurrent.thread {
            val value=runCatching{archive.preview(r.path)}.getOrElse{"读取失败："+it.message}
            runOnUiThread{if(!isDestroyed)text.text=value}
        }
    }
    private fun sync(){
        label(body,"只同步你主动保存的个人观点与实验记录；浏览、刷新仓库不会产生待上传记录。")
        try{records()}catch(e:Exception){label(body,"旧数据迁移失败："+e.message);return}
        val repo=prefs.getString("data_repo",DIARY_REPO).orEmpty()
            .takeUnless{it.isBlank()||it.equals("$owner/mysoul",true)||it.equals("z2846852/mysoul",true)}?:DIARY_REPO
        val overview=card(body,colors.amber)
        label(overview,"同步目标",19f)
        label(overview,repo)
        button(overview,"更改目标仓库"){if(syncRunning){toast("同步期间不能更改目标");return@button}
            val input=EditText(this).apply{setText(repo);isSingleLine=true;hint="owner/repo"}
            AlertDialog.Builder(this).setTitle("目标仓库").setView(input).setPositiveButton("保存"){_,_->
                val next=input.text.toString().trim()
                if(ArchivePath.validRepo(next)){prefs.edit().putString("data_repo",next).apply();syncPage=0;show(4)}else toast("仓库名无效")
            }.setNegativeButton("取消",null).show()
        }
        val total=archive.count();val pending=archive.pending(repo)
        label(overview,"本地 $total 条 · 已确认 ${total-pending} 条 · 待上传 $pending 条")
        val state=label(overview,if(syncRunning)"同步执行中…" else prefs.getString("sync_last_"+repo,"尚无同步记录")?:"",14f)
        syncStatus=state
        fun startUpload(){
            if(syncRunning||pending==0)return
            if(token.isBlank()){toast("请设置目标仓库 Contents: Read and write 权限的 PAT");settings();return}
            syncRunning=true;syncAction?.render(pending,true);state.text="检查目标仓库…"
            val credential=token
            executor.execute{
                val result=try{
                    val r=archive.sync(repo,Source(applicationContext,credential)){done,failed,total,p->
                        runOnUiThread{if(!isDestroyed)syncStatus?.text="本次已确认 $done / $total · 失败 $failed\n当前：$p"}
                    }
                    "本次已确认 ${r.done} 条 · 失败 ${r.failed} 条 · 剩余 ${r.remaining} 条"+(r.stopped?.let{"\n同步中止：$it"}?:"")
                }catch(e:Exception){"同步中止："+(e.message?:e.javaClass.simpleName)}
                prefs.edit().putString("sync_last_"+repo,java.time.Instant.now().toString()+"\n"+result).commit()
                runOnUiThread{if(!isDestroyed){syncRunning=false;if(screen==4||screen==0)show(screen)}}
            }
        }
        fun previewUpload(){
            val g=generation
            kotlin.concurrent.thread{
                val info=runCatching{archive.details(repo).filter{!it.sent}}
                runOnUiThread{
                    if(g!=generation||isDestroyed)return@runOnUiThread
                    info.onSuccess{rows->
                        val lines=rows.joinToString("\n"){kindTitle(it.kind)+" · "+it.title.take(120)+" · "+it.path}
                        AlertDialog.Builder(this).setTitle("待上传 · "+rows.size)
                            .setMessage(repo+"\n\n"+lines.ifBlank{"没有待上传记录"}).setPositiveButton("关闭",null).show()
                    }.onFailure{toast("待上传预览读取失败")}
                }
            }
        }
        val bar=UploadActionBar(this,colors.amber,colors.panel,colors.text,colors.muted,
            upload={startUpload()},details={previewUpload()})
        overview.addView(LinearLayout(this).apply{gravity=Gravity.END;addView(bar)})
        syncAction=bar
        bar.render(pending,syncRunning)
        button(overview,"打开 GitHub 已上传目录"){link("https://github.com/$repo/tree/HEAD/data/events")}
        val filters=LinearLayout(this)
        for(f in listOf("待上传","已失败","已上传","全部")){
            val b=Button(this).apply{text=f;isAllCaps=false;textSize=12f;isEnabled=f!=syncFilter;setOnClickListener{syncFilter=f;syncPage=0;show(4)}}
            filters.addView(b,LinearLayout.LayoutParams(0,-2,1f))
        }
        body.addView(filters)
        val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        body.addView(list);val loading=label(list,"读取记录明细…")
        val g=generation
        // Metadata parsing happens off the UI thread and may run while a sync is uploading.
        kotlin.concurrent.thread{
            val rows=runCatching{archive.details(repo)}
            runOnUiThread{
                if(g!=generation||isDestroyed)return@runOnUiThread
                list.removeView(loading)
                rows.onFailure{label(list,"读取明细失败："+it.message)}
                rows.onSuccess{all->
                    val selected=all.filter{when(syncFilter){"待上传"->!it.sent;"已失败"->!it.sent&&it.error!=null;"已上传"->it.sent;else->true}}
                    val totals=all.groupingBy{it.kind}.eachCount()
                    label(list,totals.entries.joinToString(" · "){kindTitle(it.key)+" "+it.value},13f)
                    label(list,"$syncFilter · ${selected.size} 条",19f)
                    val maxPage=((selected.size-1).coerceAtLeast(0))/20
                    syncPage=syncPage.coerceIn(0,maxPage)
                    if(selected.isEmpty())label(list,if(all.isEmpty())"没有需要同步的个人记录。保存观点或实验后才会出现。" else "没有符合条件的记录")
                    for(r in selected.drop(syncPage*20).take(20)){
                        val c=card(list,if(r.sent)colors.green else if(r.error!=null)colors.red else colors.amber)
                        label(c,kindTitle(r.kind)+" · "+(if(r.sent)"已上传" else if(r.error!=null)"失败" else "待上传"),17f)
                            .setTextColor(if(r.sent)colors.green else if(r.error!=null)colors.red else colors.amber)
                        label(c,r.title,19f)
                        label(c,r.description)
                        val time=runCatching{java.time.Instant.parse(r.capturedAt).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}.getOrDefault(r.capturedAt)
                        label(c,time+" · "+android.text.format.Formatter.formatShortFileSize(this,r.size),12f)
                        r.error?.let{label(c,it,13f).setTextColor(colors.red)}
                        button(c,"查看内容"){showRecord(r,repo)}
                    }
                    if(syncPage>0)button(list,"上一页"){syncPage--;show(4)}
                    if(syncPage<maxPage)button(list,"下一页"){syncPage++;show(4)}
                }
            }
        }
    }
    override fun onDestroy(){atlasViewer?.close();txtPage?.close();txtWorker.shutdownNow();generation++;executor.shutdownNow();diaryExecutor.shutdownNow();meaningWorker.shutdownNow();super.onDestroy()}
}

