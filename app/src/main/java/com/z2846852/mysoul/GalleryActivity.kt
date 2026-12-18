package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import com.z2846852.mykit.FourQuadrantCalendar
import org.json.JSONArray
import org.json.JSONObject
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Local media workspace; pending intents are never presented as remote success. */
class GalleryActivity:Activity(){
    private val updater by lazy{albumUpdater(this)}
    private data class Item(val observation:MediaObservation,val name:String,val album:String,val date:String,val fallback:Boolean,val video:Boolean,val kind:GalleryTimeline.Kind,val time:Long){
        val key=observation.key()
        val uri get()=Uri.parse(observation.uri)
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val previewWorker=Executors.newSingleThreadExecutor()
    private val galleryPrefs by lazy{getSharedPreferences("gallery_ui",MODE_PRIVATE)}
    private var columns=GalleryBrowseLayout.COLUMNS
    private var showDateOverlay=false
    private var groupDates=true
    private var photoRows=emptyList<GalleryBrowseLayout.Row>()
    private lateinit var fastScroll:GalleryFastScroll
    private var lastSeek=0L
    private var lastSeekRow=-1
    private var lastSeekOffset=-1L
    private var scrollGeometry:GalleryScrollGeometry?=null
    private var scrollGeometryRows:List<GalleryBrowseLayout.Row>?=null
    private var scrollGeometryKey:List<Int> = emptyList()
    private var rangePick=false
    private var rangeStart:String?=null
    private var dragSelecting=false
    private val diskThumbs by lazy{GalleryThumbnailDisk(cacheDir)}
    private var restoreKey:String?=null
    private var photoGesture=false
    private var pinching=false
    private var pinchSpan=0f
    private val thumbs=ThreadPoolExecutor(2,2,0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(512),ThreadPoolExecutor.DiscardOldestPolicy())
    private val cache=object:LruCache<String,Bitmap>(24*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.byteCount}
    private lateinit var journal:GalleryJournal
    private lateinit var status:TextView
    private lateinit var selectionStatus:TextView
    private lateinit var search:EditText
    private lateinit var stateFilter:Spinner
    private lateinit var grid:ListView
    private lateinit var browseHeader:LinearLayout
    private lateinit var calendarButton:Button
    private lateinit var searchPanel:LinearLayout
    private lateinit var filterPanel:LinearLayout
    private lateinit var visualTagButton:Button
    private lateinit var labelScanButton:Button
    private lateinit var visualProgress:ProgressBar
    private lateinit var visualStatus:TextView
    private var visualTag:Int?=null
    private var visualScope:String?=null
    private var visualSource:List<Item>?=null
    private var lastVisibleTagCount=-1
    private val modelTags by lazy{GalleryModelTags(this)}
    private val labels=lazy {
        GalleryLabelFilter<Item>(this,{it.key},{it.kind==GalleryTimeline.Kind.SCREENSHOT},{thumbnail(it,224)},::renderVisualProgress)
    }
    private lateinit var filterToggleButton:Button
    private var calendarOpen=false
    private var filtersOpen=false
    private lateinit var topButton:Button
    private var lastPermissionState:String?=null
    private var mediaDirty=true
    private var galleryForeground=false
    private var browseFilterRequest=0
    private val searchDebounce=Runnable{filter()}
    private fun queueSearch(){
        mediaHandler.removeCallbacks(searchDebounce)
        mediaHandler.postDelayed(searchDebounce,170)
    }
    private val mediaHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshOnExternalChange=Runnable {
        if(galleryForeground&&!destroyed&&mediaDirty){
            if(busy||advancedRunning||indexing||selectionMode){
                if(selectionMode&&::status.isInitialized){status.text="系统相册有变动；操作前会重新核对";status.visibility=View.VISIBLE}
                scheduleExternalRefresh()
            }else refresh()
        }
    }
    private fun scheduleExternalRefresh(){
        mediaHandler.removeCallbacks(refreshOnExternalChange)
        if(galleryForeground&&!destroyed)mediaHandler.postDelayed(refreshOnExternalChange,2200)
    }
    private val mediaObserver=object:android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())){
        override fun onChange(selfChange:Boolean){mediaDirty=true;scheduleExternalRefresh()}
    }
    private lateinit var calendar:FourQuadrantCalendar
    private lateinit var calendarHost:FrameLayout
    private lateinit var memoryButton:Button
    private lateinit var mealButton:Button
    private val galleryMeals by lazy { GalleryMeals(this,::updateMealBadge) }
    private val galleryMealBatch=lazy {
        GalleryMealBatch(this,galleryMeals,
            thumbnail={photo,edge->if(Build.VERSION.SDK_INT>=29)contentResolver.loadThumbnail(photo.uri,Size(edge,edge),null)
                else @Suppress("DEPRECATION") MediaStore.Images.Thumbnails.getThumbnail(contentResolver,ContentUris.parseId(photo.uri),MediaStore.Images.Thumbnails.MINI_KIND,null)},
            preview={photo->all.firstOrNull{it.key==photo.key}?.let{preview(it)}})
    }
    private fun toolbarChip(text:String,action:()->Unit)=button(text,action).apply{
        textSize=13f;setSingleLine(true);gravity=Gravity.CENTER
        setPadding(dp(3),0,dp(3),0)
        background=GradientDrawable().apply{setColor(SoulColors.panel);cornerRadius=dp(12).toFloat()}
    }
    private fun updateCalendarVisibility(){
        val show=calendarOpen||!scope.active||rangePick
        calendarHost.visibility=if(show)View.VISIBLE else View.GONE
        calendarButton.isSelected=show
        calendarButton.setTextColor(if(show)SoulColors.blue else SoulColors.text)
        calendarButton.contentDescription=if(show)"日历已显示" else "展开日期日历"
        if(::filterToggle.isInitialized)filterToggle.visibility=if(show&&criteria.active)View.VISIBLE else View.GONE
        if(::memoryButton.isInitialized)updateMemory()
    }
    private fun openGalleryBatch(){
        if(busy){toast("相册还在读取，请稍后");return}
        val dated=all.asSequence().filter{!it.video&&marks[it.key]?.hidden!=true&&marks[it.key]?.state!=GalleryState.TRASH}
            .mapNotNull{item->runCatching{LocalDate.parse(item.date)}.getOrNull()?.let{date->
                GalleryMealBatch.Photo(item.key,item.uri,date,item.time,item.kind==GalleryTimeline.Kind.SCREENSHOT)
            }}.toList()
        galleryMealBatch.value.open(dated)
    }
    private fun mealDay()=day?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
    private fun updateMealBadge(){
        if(!::mealButton.isInitialized)return
        val date=mealDay()
        val state=galleryMeals.cachedStatus(date)
        mealButton.text=GalleryMeals.badge("餐照",state)
        mealButton.contentDescription="餐照，"+date+"，"+GalleryMeals.stateLabel(state)
    }
    private var filteredCalendar:FourQuadrantCalendar?=null
    private lateinit var filterToggle:Button
    private lateinit var filterButton:Button
    private var criteria=GalleryFilter()
    private var globalFilter=false
    private var advancedEnabled=false
    private var matchedKeys:Set<String>?=null
    private var matchedScope:String?=null
    private var unknownLocations=0
    private var baseByDay=emptyMap<String,List<Item>>()
    private var baseDays=emptyList<GalleryTimeline.Day>()
    private var filteredDays=emptyList<GalleryTimeline.Day>()
    private var filteredBase:List<Item>?=null
    private var filteredKeys:Set<String>?=null
    private var renderedFilteredDays:List<GalleryTimeline.Day>?=null
    private var advancedRunning=false
    private var waitingLocation=false
    @Volatile private var filterRun=0
    // Worker-only cache. Store only presence, never coordinates; key includes media modification and size.
    private val locationCache=HashMap<String,MediaLocation>()
    private lateinit var dayBack:Button
    private lateinit var categoryBar:LinearLayout
    private val categoryButtons=mutableListOf<Button>()
    private var categories=emptySet<GalleryTimeline.Kind>()
    private val categoryNames=listOf("总览","照片","截图","视频","其他")
    private val categoryColors=listOf(SoulColors.blue,0xff4caf76.toInt(),0xff42a5f5.toInt(),0xffb58af0.toInt(),0xffb0b6bf.toInt())
    private lateinit var actions:LinearLayout
    private lateinit var mealSelectionButton:Button
    private var matchingItems=emptyList<Item>()
    private var indexedDays=emptyList<GalleryTimeline.Day>()
    private var calendarInitialized=false
    private data class BrowseInput(val query:String,val mode:Int,val scope:GalleryDateScope,val columns:Int,val groupDates:Boolean)
    private data class PreparedBrowse(
        val input:BrowseInput,val matching:List<Item>,val byDay:Map<String,List<Item>>,val days:List<GalleryTimeline.Day>,
        val visible:List<Item>,val rows:List<GalleryBrowseLayout.Row>
    )
    private var memoryDays:List<GalleryTimeline.Day>?=null
    private var memoryDate:java.time.LocalDate?=null
    private var memories=GalleryMemories.Choices(emptyList(),emptyList())
    private var lastMemory:String?=null
    private var scope=GalleryDateScope()
    private val day get()=scope.day
    private lateinit var scopeButton:Button
    private val indexWorker=Executors.newSingleThreadExecutor()
    private var indexedMeta=emptyMap<String,GalleryMediaMeta>()
    private var indexing=false
    @Volatile private var cancelIndex=false
    private var indexProgress=""
    private var indexListener:(()->Unit)?=null
    private var pendingRegion:List<Item>?=null
    private lateinit var adapter:BaseAdapter
    private var all=emptyList<Item>()
    private var visible=emptyList<Item>()
    private var marks=emptyMap<String,GalleryMark>()
    private val selected=linkedSetOf<String>()
    private var selectionMode=false
    private var busy=false
    private var readingError=""
    private var revision=0
    @Volatile private var destroyed=false
    @Volatile private var phoneMarks: Map<String, PhoneMark> = emptyMap()
    private val filters=listOf("日常图库","待整理","已整理","归档","回收区（待同步）","收藏","隐藏","全部","手机待复核","手机待发","手机已发")
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun label(s:String)=TextView(this).apply{text=s;textSize=14f;setTextColor(SoulColors.text);setPadding(dp(6),dp(6),dp(6),dp(6))}
    private fun button(s:String,action:()->Unit)=Button(this).apply{
        text=s;isAllCaps=false;textSize=12f;setTextColor(SoulColors.text)
        minHeight=0;minimumHeight=0;minWidth=0;minimumWidth=0
        setPadding(dp(9),dp(2),dp(9),dp(2))
        background=GradientDrawable().apply{setColor(SoulColors.panel);setStroke(dp(1),SoulColors.line);cornerRadius=dp(8).toFloat()}
        setOnClickListener{action()}
    }
    private fun permissions()=when{
        Build.VERSION.SDK_INT>=34->arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT>=33->arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO)
        else->arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    private fun granted(p:String)=checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private fun fullAccess()=if(Build.VERSION.SDK_INT>=33)granted(Manifest.permission.READ_MEDIA_IMAGES)&&granted(Manifest.permission.READ_MEDIA_VIDEO) else granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    private fun canRead()=permissions().any{granted(it)}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        galleryMeals.restoreState(savedInstanceState)
        journal=GalleryJournal(applicationContext)
        columns=GalleryBrowseLayout.normalizeColumns(galleryPrefs.getInt("columns",GalleryBrowseLayout.COLUMNS))
        showDateOverlay=galleryPrefs.getBoolean("date_overlay",false)
        groupDates=galleryPrefs.getBoolean("group_dates",true)
        scope=runCatching{GalleryDateScope(galleryPrefs.getBoolean("scope_all",false),galleryPrefs.getString("scope_day",null),galleryPrefs.getString("scope_start",null),galleryPrefs.getString("scope_end",null))}.getOrDefault(GalleryDateScope())
        restoreKey=galleryPrefs.getString("anchor",null)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(SoulColors.bg);isFocusableInTouchMode=true}
        root.setOnApplyWindowInsetsListener{v,insets->
            if(Build.VERSION.SDK_INT>=30){
                val b=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left+dp(8),b.top+dp(4),b.right+dp(8),b.bottom+dp(4))
            }else{
                @Suppress("DEPRECATION")
                v.setPadding(dp(8)+insets.systemWindowInsetLeft,insets.systemWindowInsetTop,dp(8)+insets.systemWindowInsetRight,insets.systemWindowInsetBottom)
            };insets
        }
        browseHeader=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(2),0,dp(2))}
        header.addView(toolbarChip("‹"){if(scope.active&&day!=null)closeDay() else finish()}.apply{contentDescription="返回"},
            LinearLayout.LayoutParams(dp(44),dp(46)))
        header.addView(label("手机相册").apply{
            textSize=16f;maxLines=1;setTypeface(typeface,Typeface.BOLD);gravity=Gravity.CENTER
            setPadding(0,0,0,0)
        },LinearLayout.LayoutParams(0,dp(46),1f))
        header.addView(toolbarChip("电脑相册"){
            startActivity(Intent(this, ComputerAlbumActivity::class.java))
        }.apply{
            setTextColor(SoulColors.green)
            setTypeface(typeface,Typeface.BOLD)
            contentDescription="打开电脑相册，浏览和筛选照片"
        }, LinearLayout.LayoutParams(dp(70),dp(46)).apply{marginEnd=dp(5)})
        header.addView(toolbarChip("搜索"){
            val show=searchPanel.visibility!=View.VISIBLE
            searchPanel.visibility=if(show)View.VISIBLE else View.GONE
            val keyboard=getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            if(show){search.requestFocus();search.post{keyboard?.showSoftInput(search,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)}}
            else {search.text.clear();keyboard?.hideSoftInputFromWindow(search.windowToken,0);search.clearFocus()}
        },LinearLayout.LayoutParams(dp(60),dp(46)).apply{marginEnd=dp(5)})
        header.addView(toolbarChip("更新"){updater.recordInstalledVersion();updater.checkAndUpdate()}.apply{contentDescription="检查并更新 My Think"},LinearLayout.LayoutParams(dp(48),dp(46)).apply{marginEnd=dp(4)})
        header.addView(toolbarChip("⋯"){showMenu()}.apply{contentDescription="更多相册操作"},LinearLayout.LayoutParams(dp(46),dp(46)))
        root.addView(header)
        val controls=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(0,0,0,dp(6))}
        fun chip(control:Button){controls.addView(control,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(4)})}
        calendarButton=toolbarChip("日历"){
            calendarOpen=!(calendarOpen||!scope.active)
            if(!scope.active){recentScope(30)}else{updateCalendarVisibility();if(calendarOpen)returnToTop()}
        };chip(calendarButton)
        scopeButton=toolbarChip("日期范围"){showScopeMenu()}.apply{contentDescription="选择浏览日期范围"}
        chip(scopeButton)
        filterToggleButton=toolbarChip("筛选"){
            filtersOpen=!filtersOpen
            filterPanel.visibility=if(filtersOpen)View.VISIBLE else View.GONE
            filterToggleButton.setTextColor(if(filtersOpen)SoulColors.blue else SoulColors.text)
            renderDay()
        };chip(filterToggleButton)
        mealButton=toolbarChip("餐照"){galleryMeals.open(mealDay())};chip(mealButton)
        updateMealBadge();root.addView(controls)
        searchPanel=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;visibility=View.GONE}
        search=EditText(this).apply{
            hint="搜索文件名、相册、日期或标签";isSingleLine=true;textSize=14f;setPadding(dp(9),0,dp(9),0)
        }
        searchPanel.addView(search,LinearLayout.LayoutParams(0,dp(46),1f));root.addView(searchPanel)
        filterPanel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
        val basicFilters=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        stateFilter=Spinner(this).apply{
            adapter=ArrayAdapter(this@GalleryActivity,android.R.layout.simple_spinner_dropdown_item,filters)
            contentDescription="整理状态筛选"
        }
        basicFilters.addView(stateFilter,LinearLayout.LayoutParams(0,dp(46),1f))
        filterButton=toolbarChip("高级"){showAdvancedFilter()}
        basicFilters.addView(filterButton,LinearLayout.LayoutParams(dp(84),dp(44)))
        filterPanel.addView(basicFilters)
        val tagRow=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        visualTagButton=toolbarChip("标签：全部 ▾"){chooseVisualTag()}
        tagRow.addView(visualTagButton,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(5)})
        labelScanButton=toolbarChip("扫描"){
            if(labels.isInitialized()&&labels.value.progress.running)labels.value.pause() else startVisualScan(true)
        }
        tagRow.addView(labelScanButton,LinearLayout.LayoutParams(dp(84),dp(44)))
        filterPanel.addView(tagRow)
        visualStatus=label("标签仅在手机上识别；旧结果会复用").apply{textSize=11f;setTextColor(SoulColors.muted)}
        visualProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            visibility=View.GONE
            progressTintList=android.content.res.ColorStateList.valueOf(SoulColors.blue)
            progressBackgroundTintList=android.content.res.ColorStateList.valueOf(SoulColors.line)
        }
        filterPanel.addView(visualStatus,LinearLayout.LayoutParams(-1,-2))
        filterPanel.addView(visualProgress,LinearLayout.LayoutParams(-1,dp(10)))
        root.addView(filterPanel)
        status=label("").apply{textSize=12f;setTextColor(SoulColors.muted);setPadding(dp(8),dp(5),dp(8),dp(5))}
        root.addView(status)
        memoryButton=button("那年今日"){openMemory()}.apply{
            visibility=View.GONE;gravity=Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(SoulColors.blue)
        }
        browseHeader.addView(memoryButton,LinearLayout.LayoutParams(-1,dp(48)))
        filterToggle=button("原始日历"){toggleAdvanced()}.apply{visibility=View.GONE}
        browseHeader.addView(filterToggle,LinearLayout.LayoutParams(-1,dp(48)))
        calendarHost=FrameLayout(this)
        calendarHost.addView(label("相册日历").apply{
            gravity=Gravity.CENTER;setTextColor(SoulColors.muted)
        },FrameLayout.LayoutParams(-1,-1))
        browseHeader.addView(calendarHost,LinearLayout.LayoutParams(-1,dp(264)))
        updateCalendarVisibility()
        dayBack=button("取消选中日期"){closeDay()}.apply{visibility=View.GONE;gravity=Gravity.START or Gravity.CENTER_VERTICAL;contentDescription="取消选中日期"}
        browseHeader.addView(dayBack,LinearLayout.LayoutParams(-1,dp(48)))
        categoryBar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;visibility=View.GONE}
        categoryNames.forEachIndexed{i,name->
            val control=button(name){
                toggleCalendarCategory(i)
            }.apply{setPadding(dp(2),dp(2),dp(2),dp(2));textSize=12f;maxLines=2}
            categoryButtons.add(control)
            categoryBar.addView(control,LinearLayout.LayoutParams(0,dp(48),1f))
        }
        browseHeader.addView(categoryBar)
        selectionStatus=label("点击日历中的日期查看照片").apply{textSize=12f;setPadding(dp(5),dp(3),dp(5),dp(3))}
        browseHeader.addView(selectionStatus)
        actions=LinearLayout(this).apply{visibility=View.GONE}
        listOf("整理" to {chooseAction(selected.toList())},
            "全选" to {
                selectionMode=true
                selected.addAll(visible.map{it.key})
                renderSelection()
            },
            "取消" to {selectionMode=false;selected.clear();renderSelection()}).forEach{(name,act)->
            actions.addView(button(name,act).apply{setPadding(dp(2),0,dp(2),0);setSingleLine(true)},
                LinearLayout.LayoutParams(0,dp(48),1f))
        }
        mealSelectionButton=button("记餐"){logSelectedMeals()}.apply{
            setSingleLine(true);setPadding(dp(1),0,dp(1),0);setTextColor(SoulColors.blue)
        }
        actions.addView(mealSelectionButton,LinearLayout.LayoutParams(0,dp(48),1f))
        actions.addView(button("描述"){selected.singleOrNull()?.let{editNote(it)}}.apply{
            setPadding(0,0,0,0);setSingleLine(true)
        },LinearLayout.LayoutParams(0,dp(48),1f))
        actions.addView(button("复核"){reviewSelected(selected.toList())}.apply{
            setPadding(0,0,0,0);setSingleLine(true);setTextColor(SoulColors.green)
        },LinearLayout.LayoutParams(0,dp(48),1f))
        val viewport=FrameLayout(this)
        grid=object:ListView(this){
            override fun dispatchTouchEvent(event:MotionEvent):Boolean{
                when(event.actionMasked){
                    MotionEvent.ACTION_DOWN->{
                        photoGesture=pointToPosition(event.x.toInt(),event.y.toInt())>0
                        pinching=false;pinchSpan=0f;dragSelecting=false
                    }
                    MotionEvent.ACTION_POINTER_DOWN->if(photoGesture&&event.pointerCount==2){
                        val cancel=MotionEvent.obtain(event)
                        cancel.action=MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel);cancel.recycle()
                        pinching=true;dragSelecting=false
                        pinchSpan=span(event)
                        return true
                    }
                }
                if(pinching){
                    when(event.actionMasked){
                        MotionEvent.ACTION_MOVE->if(event.pointerCount==2){
                            val next=span(event)
                            if(pinchSpan>0f){
                                val proposed=GalleryBrowseLayout.zoomColumns(columns,next/pinchSpan)
                                if(proposed!=columns){changeColumns(proposed);pinchSpan=next}
                                else if(next/pinchSpan>1.3f||next/pinchSpan<0.77f)pinchSpan=next
                            }
                        }
                        MotionEvent.ACTION_POINTER_UP->pinchSpan=0f
                        MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{pinching=false;photoGesture=false;pinchSpan=0f}
                    }
                    return true
                }
                if(dragSelecting){
                    if(event.actionMasked==MotionEvent.ACTION_MOVE){dragSelect(event);return true}
                    if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL){
                        dragSelecting=false
                        val cancel=MotionEvent.obtain(event);cancel.action=MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel);cancel.recycle();renderSelection();return true
                    }
                }
                return super.dispatchTouchEvent(event)
            }
        }.apply{
            divider=null;dividerHeight=0;isVerticalScrollBarEnabled=false
            cacheColorHint=Color.TRANSPARENT;clipToPadding=false
            addHeaderView(browseHeader,null,false)
        }
        viewport.addView(grid,FrameLayout.LayoutParams(-1,-1))
        topButton=button("↑"){returnToTop()}.apply{
            textSize=23f;contentDescription="回到顶部";visibility=View.GONE
            background=GradientDrawable().apply{setColor(0xe63a4e69.toInt());cornerRadius=dp(24).toFloat();setStroke(dp(1),SoulColors.blue)}
            elevation=dp(4).toFloat()
        }
        viewport.addView(topButton,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.END or Gravity.BOTTOM).apply{marginEnd=dp(12);bottomMargin=dp(12)})
        fastScroll=GalleryFastScroll(this).apply{
            onSeek={fraction,finished->
                val geometry=galleryScrollGeometry()
                val offset=geometry.offset(fraction)
                val target=geometry.locate(offset)
                val index=photoRows.getOrNull(target.position-1)?.start?:0
                hint=visible.getOrNull(index)?.date.orEmpty()+" · "+(if(visible.isEmpty())0 else index+1)+"/"+visible.size
                val now=android.os.SystemClock.uptimeMillis()
                if(photoRows.isNotEmpty()&&(finished||offset!=lastSeekOffset&&now-lastSeek>=65)){
                    if(target.position!=lastSeekRow)thumbs.queue.clear()
                    lastSeek=now;lastSeekRow=target.position;lastSeekOffset=offset
                    grid.setSelectionFromTop(target.position,-target.inset)
                }
                if(finished){lastSeekRow=-1;lastSeekOffset=-1L;grid.post{updateBrowseChrome()}}
                invalidate()
            }
        }
        viewport.addView(fastScroll,FrameLayout.LayoutParams(dp(104),-1,Gravity.END).apply{topMargin=dp(6);bottomMargin=dp(72)})
        root.addView(viewport,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(actions)
        adapter=object:BaseAdapter(){
            override fun getCount()=photoRows.size
            override fun getItem(position:Int)=photoRows[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getViewTypeCount()=2
            override fun getItemViewType(position:Int)=if(photoRows[position].header)0 else 1
            override fun getView(position:Int,convertView:View?,parent:ViewGroup?):View{
                val spec=photoRows[position]
                if(spec.header){
                    val header=(convertView as? TextView)?:label("").apply{
                        gravity=Gravity.CENTER_VERTICAL;setTypeface(typeface,Typeface.BOLD);textSize=13f
                        layoutParams=AbsListView.LayoutParams(-1,dp(40))
                    }
                    val items=visible.subList(spec.start,spec.start+spec.count)
                    val reviewed=items.count{marks[it.key]?.state==GalleryState.REVIEWED}
                    header.text=visible[spec.start].date+" · "+spec.count+" 项 · 已整理 "+reviewed
                    header.setOnClickListener{selectionMode=true;selected.addAll(items.map{it.key});renderSelection()}
                    return header
                }
                val row=convertView as? LinearLayout?:LinearLayout(this@GalleryActivity).apply{orientation=LinearLayout.HORIZONTAL}
                val width=galleryRowWidth()
                val gap=galleryRowGap()
                val edge=GalleryBrowseLayout.tileEdge(width,columns,gap)
                row.layoutParams=AbsListView.LayoutParams(-1,edge+gap)
                while(row.childCount>columns)row.removeViewAt(row.childCount-1)
                for(column in 0 until columns){
                    val item=if(column<spec.count)visible.getOrNull(spec.start+column)else null
                    val existing=row.getChildAt(column) as? FrameLayout
                    val lp=LinearLayout.LayoutParams(0,edge,1f).apply{marginEnd=if(column==columns-1)0 else gap}
                    if(item==null){
                        existing?.apply{visibility=View.INVISIBLE;setOnClickListener(null);setOnLongClickListener(null);(getChildAt(0) as? ImageView)?.tag=null}
                        if(existing==null)row.addView(FrameLayout(this@GalleryActivity).apply{visibility=View.INVISIBLE},lp)
                    }else{
                        val tile=bindTile(item,existing?.takeIf{it.childCount==2},edge)
                        if(tile!==existing){if(existing!=null)row.removeViewAt(column);row.addView(tile,column,lp)}
                    }
                    row.getChildAt(column).layoutParams=lp
                }
                return row
            }
        }
        grid.adapter=adapter
        grid.setItemsCanFocus(true)
        grid.setOnScrollListener(object:AbsListView.OnScrollListener{
            override fun onScrollStateChanged(view:AbsListView?,state:Int){}
            override fun onScroll(view:AbsListView?,firstVisibleItem:Int,visibleItemCount:Int,totalItemCount:Int){updateBrowseChrome()}
        })
        stateFilter.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){filter()}
        }
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){queueSearch()}
            override fun afterTextChanged(s:Editable?){}
        })
        setContentView(root);root.requestApplyInsets()
        val imageUris=linkedSetOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val videoUris=linkedSetOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        if(Build.VERSION.SDK_INT>=29){
            runCatching{MediaStore.getExternalVolumeNames(this)}.getOrDefault(emptySet()).forEach{volume->
                imageUris.add(MediaStore.Images.Media.getContentUri(volume));videoUris.add(MediaStore.Video.Media.getContentUri(volume))
            }
        }
        (imageUris+videoUris).forEach{uri->runCatching{contentResolver.registerContentObserver(uri,true,mediaObserver)}}
    }
    private fun span(event:MotionEvent)=kotlin.math.hypot(event.getX(1)-event.getX(0),event.getY(1)-event.getY(0))
    private fun galleryRowWidth()=grid.width.takeIf{it>0}?:resources.displayMetrics.widthPixels-dp(16)
    private fun galleryRowGap()=dp(if(columns>=10)1 else if(columns>=6)2 else 3).coerceAtLeast(1)
    private fun galleryScrollGeometry():GalleryScrollGeometry{
        val gap=galleryRowGap()
        val photoHeight=GalleryBrowseLayout.tileEdge(galleryRowWidth(),columns,gap)+gap
        val headerHeight=maxOf(1,browseHeader.height,browseHeader.measuredHeight)
        val viewport=(grid.height-grid.listPaddingTop-grid.listPaddingBottom).coerceAtLeast(0)
        val key=listOf(headerHeight,dp(40),photoHeight,viewport)
        val cached=scrollGeometry
        if(cached!=null&&scrollGeometryRows===photoRows&&scrollGeometryKey==key)return cached
        val heights=IntArray(photoRows.size+1){i->if(i==0)headerHeight else if(photoRows[i-1].header)dp(40) else photoHeight}
        return GalleryScrollGeometry(heights,viewport).also{
            scrollGeometry=it;scrollGeometryRows=photoRows;scrollGeometryKey=key
        }
    }
    private fun rebuildRows(){photoRows=GalleryBrowseLayout.groupRows(visible.map{it.date},columns,groupDates&&day==null)}
    private fun anchorIndex()=photoRows.getOrNull(grid.firstVisiblePosition-1)?.start?:0
    private fun changeColumns(next:Int){
        if(next==columns||!::adapter.isInitialized)return
        val first=grid.firstVisiblePosition
        val anchor=anchorIndex()
        val offset=grid.getChildAt(0)?.top?:0
        columns=next;galleryPrefs.edit().putInt("columns",columns).apply()
        rebuildRows();thumbs.queue.clear();adapter.notifyDataSetChanged()
        grid.setSelectionFromTop(if(first==0)0 else GalleryBrowseLayout.rowFor(photoRows,anchor)+1,if(first==0)offset else 0)
    }
    private fun chooseColumns(){
        val levels=GalleryBrowseLayout.DENSITIES
        val options=levels.map{"每行 "+it+" 张"+(if(it==20)" · 超密集总览" else "")}.toTypedArray()
        AlertDialog.Builder(this).setTitle("相册图片密度").setSingleChoiceItems(options,levels.indexOf(columns)){dialog,i->
            changeColumns(levels[i]);dialog.dismiss()
        }.setNegativeButton("取消",null).show()
    }
    private fun dragSelect(event:MotionEvent){
        val position=grid.pointToPosition(event.x.toInt(),event.y.toInt())
        val spec=photoRows.getOrNull(position-1)?:return
        if(spec.header)return
        val row=grid.getChildAt(position-grid.firstVisiblePosition) as? LinearLayout?:return
        val col=(0 until row.childCount).firstOrNull{val child=row.getChildAt(it);event.x>=row.left+child.left&&event.x<row.left+child.right}?:return
        if(col>=spec.count)return
        val item=visible.getOrNull(spec.start+col)?:return
        if(selected.add(item.key)){
            (row.getChildAt(col) as? FrameLayout)?.getChildAt(0)?.alpha=0.45f
            (actions.getChildAt(0) as Button).text="整理 "+selected.size
            mealSelectionButton.isEnabled=true
        }
    }
    private fun bindTile(item:Item,existing:FrameLayout?,edge:Int):FrameLayout{
                val key=item.key;val mark=marks[key]?:GalleryMark()
                val tile=existing?:FrameLayout(this@GalleryActivity).apply{
                    addView(ImageView(this@GalleryActivity).apply{scaleType=ImageView.ScaleType.CENTER_CROP;setBackgroundColor(0xff303238.toInt())},FrameLayout.LayoutParams(-1,-1))
                    addView(TextView(this@GalleryActivity).apply{setTextColor(Color.WHITE);textSize=11f;setBackgroundColor(0x99000000.toInt());maxLines=2;setPadding(dp(4),dp(3),dp(4),dp(3))},FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
                }
                val image=tile.getChildAt(0) as ImageView;val caption=tile.getChildAt(1) as TextView
                val thumbEdge=GalleryBrowseLayout.thumbnailEdge(edge)
                val cacheKey=key+"#"+thumbEdge
                if(image.tag!=cacheKey){image.tag=cacheKey;image.setImageDrawable(null)}
                image.alpha=if(key in selected)0.45f else 1f
                val time=if(item.time>0)Instant.ofEpochMilli(item.time).atZone(ZoneId.systemDefault()).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) else "未知时间"
                val delivery = when(phoneMarks[key]?.pending) { true -> "待发 "; false -> "已发 "; else -> "" }
                val marker=delivery+(if(key in selected)"✓ " else "")+(if(mark.favorite)"★ " else "")+(if(item.video)"▶ " else "")
                val dateText=if(GalleryBrowseLayout.showOverlay(showDateOverlay,columns)){
                    if(day!=null||groupDates)time else if(columns<=3)item.date+" "+time else item.date.takeLast(5)
                }else ""
                caption.text=(marker+dateText).trim()
                caption.visibility=if(caption.text.isNotEmpty()&&columns<=8)View.VISIBLE else View.GONE
                caption.textSize=if(columns<=3)11f else 9f
                caption.maxLines=if(columns<=3)2 else 1
                caption.setPadding(dp(2),dp(1),dp(2),dp(1))
                tile.contentDescription=item.name+" · "+item.date+" "+time+" · "+categoryNames[item.kind.ordinal+1]+(if(key in selected)" · 已选" else "")
                val bmp=cache.get(cacheKey)
                if(bmp!=null)image.setImageBitmap(bmp)else if(!thumbs.isShutdown)thumbs.execute{
                    val loaded=runCatching{
                        diskThumbs.get(cacheKey)?:thumbnail(item,thumbEdge)?.let{raw->
                            val side=maxOf(raw.width,raw.height)
                            val resized=if(side<=thumbEdge)raw else Bitmap.createScaledBitmap(raw,(raw.width.toLong()*thumbEdge/side).toInt().coerceAtLeast(1),(raw.height.toLong()*thumbEdge/side).toInt().coerceAtLeast(1),true).also{if(it!==raw)raw.recycle()}
                            diskThumbs.put(cacheKey,resized);resized
                        }
                    }.getOrNull()
                    if(loaded!=null&&!Thread.currentThread().isInterrupted){cache.put(cacheKey,loaded);runOnUiThread{if(!destroyed&&image.tag==cacheKey)image.setImageBitmap(loaded)}}
                }
                tile.visibility=View.VISIBLE
                tile.isClickable=true;tile.isFocusable=true
                tile.setOnClickListener{if(selectionMode){if(!selected.add(key))selected.remove(key);renderSelection()}else preview(item)}
                tile.setOnLongClickListener{selectionMode=true;selected.add(key);dragSelecting=true;renderSelection();true}

        return tile
    }
    private fun updateBrowseChrome(){
        if(!::topButton.isInitialized||!::grid.isInitialized)return
        val first=grid.firstVisiblePosition
        val headerTop=if(first==0)grid.getChildAt(0)?.top?:0 else 0
        val showTop=GalleryBrowseLayout.showReturn(first,headerTop,dp(64))
        topButton.visibility=if(showTop)View.VISIBLE else View.GONE
        val index=anchorIndex()
        val date=visible.getOrNull(index)?.date
        if(::fastScroll.isInitialized){
            val geometry=galleryScrollGeometry()
            val child=grid.getChildAt(0)
            val offset=geometry.currentOffset(first,grid.listPaddingTop-(child?.top?:grid.listPaddingTop))
            val fraction=when{
                child==null||!grid.canScrollVertically(-1)->0f
                !grid.canScrollVertically(1)->1f
                else->geometry.fraction(offset)
            }
            fastScroll.visibility=if(scope.active&&photoRows.isNotEmpty()&&grid.height>0&&geometry.maxOffset>0)View.VISIBLE else View.GONE
            fastScroll.update(fraction,date.orEmpty()+" · "+(if(visible.isEmpty())0 else index+1)+"/"+visible.size)
        }
    }
    private fun returnToTop(){grid.setSelectionFromTop(0,0);grid.post{updateBrowseChrome()}}
    private fun openDiary(){
        startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT).putExtra("open_diary",true))
    }
    private fun galleryMenu(title:String,vararg entries:Pair<String,()->Unit>){
        AlertDialog.Builder(this).setTitle(title).setItems(entries.map{it.first}.toTypedArray()){_,i->entries[i].second()}
            .setNegativeButton("关闭",null).show()
    }
    private fun showMenu()=galleryMenu("相册工具",
        "找照片" to {galleryMenu("找照片",
            "搜本机照片描述 · 语义预览" to {findByNote()},
            "批量找餐照" to {openGalleryBatch()},
            "那年今日" to {showAnniversary()},
            "在日历选起止日期" to {
                rangePick=true;rangeStart=null;updateCalendarVisibility();returnToTop()
                toast("依次点选起始和结束日期")
            })},
        "手机复核箱" to {reviewInbox()},
        "整理与历史" to {galleryMenu("整理与历史",
            "进入多选" to {
                if(scope.active&&visible.isNotEmpty()){selectionMode=true;renderSelection()}else toast("请先选日期范围")
            },
            "撤销上次整理" to {undo()},
            "查看整理历史" to {history()},
            "整理进度" to {showReviewStats()})},
        "显示选项" to {galleryMenu("显示选项",
            "每行图片数" to {chooseColumns()},
            (if(showDateOverlay)"隐藏拍摄时间" else "显示拍摄时间") to {
                showDateOverlay=!showDateOverlay
                galleryPrefs.edit().putBoolean("date_overlay",showDateOverlay).apply();adapter.notifyDataSetChanged()
            },
            (if(groupDates)"取消按日期分组" else "按日期分组") to {
                val anchor=anchorIndex();groupDates=!groupDates;galleryPrefs.edit().putBoolean("group_dates",groupDates).apply()
                rebuildRows();adapter.notifyDataSetChanged()
                if(photoRows.isNotEmpty())grid.setSelectionFromTop(GalleryBrowseLayout.rowFor(photoRows,anchor)+1,0)
            })},
        "刷新相册" to {refresh();galleryMeals.refreshDay(mealDay())},
        "权限与图库状态" to {galleryMenu("权限与图库状态",
            "重新选择媒体权限" to {requestPermissions(permissions(),7192)},
            "查看当前状态" to {AlertDialog.Builder(this).setTitle("图库状态").setMessage(status.text).setPositiveButton("关闭",null).show()})},
        "打开日记" to {openDiary()}
    )
    override fun onSaveInstanceState(outState:Bundle){
        galleryMeals.saveState(outState)
        super.onSaveInstanceState(outState)
    }
    @Deprecated("Android activity result API")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==GalleryMeals.PICK_PHOTO)galleryMeals.onPicker(if(resultCode==RESULT_OK)data?.data else null)
    }
    override fun onResume(){
        super.onResume()
        ThinkLastTab.save(this,ThinkLastTab.GALLERY)
        galleryForeground=true
        galleryMeals.refreshDay(mealDay(),false)
        val signature=permissions().joinToString(","){granted(it).toString()}
        if(::grid.isInitialized&&!busy&&!waitingLocation&&!advancedRunning&&(mediaDirty||signature!=lastPermissionState))refresh()
        else if (calendarInitialized && !busy) worker.execute {
            val next = runCatching { PhoneReviewDb(this).use { it.marks() } }.getOrNull()
            runOnUiThread {
                if (!destroyed && !busy && next != null && next != phoneMarks) {
                    phoneMarks = next
                    filter()
                }
            }
        }
    }
    override fun onPause(){
        galleryForeground=false
        saveBrowse()
        mediaHandler.removeCallbacks(refreshOnExternalChange)
        super.onPause()
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==7192)refresh()
        if(requestCode==7193){waitingLocation=false;startAdvanced()}
        if(requestCode==7194){val items=pendingRegion;pendingRegion=null;if(items!=null&&granted(Manifest.permission.ACCESS_MEDIA_LOCATION))startIndex(items,true)else toast("未授权原始位置信息") }
    }
    private fun scan():List<Item>{
        if(!canRead())return emptyList()
        val result=ArrayList<Item>()
        for(video in listOf(false,true)){
            if(Build.VERSION.SDK_INT>=33&&!granted(if(video)Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_MEDIA_IMAGES)&&!(Build.VERSION.SDK_INT>=34&&granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)))continue
            val collection=if(Build.VERSION.SDK_INT>=29){
                if(video)MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            }else if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection=mutableListOf("_id","_display_name","bucket_display_name","datetaken","date_added","date_modified","_size")
            if(Build.VERSION.SDK_INT>=29){projection.add("volume_name");projection.add("relative_path")}
            contentResolver.query(collection,projection.toTypedArray(),null,null,null)?.use{c->
                while(c.moveToNext()){
                    val volume=if(Build.VERSION.SDK_INT>=29)c.getString(7)else null
                    val source=if(Build.VERSION.SDK_INT>=29&&!volume.isNullOrBlank()){
                        if(video)MediaStore.Video.Media.getContentUri(volume)else MediaStore.Images.Media.getContentUri(volume)
                    }else collection
                    val uri=ContentUris.withAppendedId(source,c.getLong(0))
                    val taken=c.getLong(3);val added=c.getLong(4)
                    val time=if(taken>0)taken else if(added>0&&added<=Long.MAX_VALUE/1000)added*1000 else 0
                    val date=GalleryTimeline.date(taken,added,ZoneId.systemDefault())
                    val name=c.getString(1)?:"未命名";val album=c.getString(2)?:"未知相册"
                    val relative=if(Build.VERSION.SDK_INT>=29)c.getString(8).orEmpty() else ""
                    val kind=GalleryTimeline.kind(video,album,relative,name,taken)
                    result.add(Item(MediaObservation(uri.toString(),added,c.getLong(5),if(c.isNull(6))-1L else c.getLong(6)),name,album,date,taken<=0,video,kind,time))
                }
            }?:error("MediaStore query failed")
        }
        return result.sortedWith(compareByDescending<Item>{it.time}.thenByDescending{it.observation.addedSeconds}.thenBy{it.key})
    }
    @Suppress("DEPRECATION")
    private fun thumbnail(item:Item,edge:Int):Bitmap?=if(Build.VERSION.SDK_INT>=29)contentResolver.loadThumbnail(item.uri,Size(edge,edge),null)
    else if(item.video)MediaStore.Video.Thumbnails.getThumbnail(contentResolver,ContentUris.parseId(item.uri),MediaStore.Video.Thumbnails.MINI_KIND,null)
    else MediaStore.Images.Thumbnails.getThumbnail(contentResolver,ContentUris.parseId(item.uri),MediaStore.Images.Thumbnails.MINI_KIND,null)
    private fun refresh(){
        if(busy||destroyed)return
        mediaDirty=false;lastPermissionState=permissions().joinToString(","){granted(it).toString()}
        status.visibility=View.VISIBLE
        filterRun++;advancedRunning=false
        busy=true;val serial=++revision;status.text="读取本机媒体…";readingError=""
        val input=browseInput()
        worker.execute{
            val data=runCatching{
                val items=scan()
                val state=journal.marks()
                val reviews = runCatching { PhoneReviewDb(this).use { it.marks() } }.getOrDefault(phoneMarks)
                val meta=runCatching{GalleryMetadataIndex(applicationContext).use{it.load()}}.getOrDefault(emptyMap())
                Triple(items to state,meta,prepareBrowse(items,state,input,reviews)) to reviews
            }
            runOnUiThread{
                if(destroyed||serial!=revision)return@runOnUiThread
                busy=false
                val prepared=data.fold({(snapshot,reviews)->
                    val (source,meta,prepared) = snapshot
                    phoneMarks = reviews
                    all=source.first;marks=source.second
                    if(!indexing)indexedMeta=meta;matchedKeys=null;matchedScope=null
                    prepared
                },{readingError="读取失败，请检查媒体权限";null})
                val selectedBefore=selected.size
                if(data.isSuccess&&selected.isNotEmpty())selected.retainAll(all.asSequence().map{it.key}.toHashSet())
                applyBrowse(prepared?.takeIf{it.input==browseInput()}?:prepareBrowse(all,marks,browseInput()))
                if(selected.size<selectedBefore)toast("有 "+(selectedBefore-selected.size)+" 项已从选区移除：照片或权限有变化")
                if(advancedEnabled&&criteria.active&&!advancedRunning)startAdvanced()
                if(mediaDirty)scheduleExternalRefresh()
                if(data.isSuccess&&visualTag!=null&&scope.active)startVisualScan(false)
            }
        }
    }
    private fun browseInput()=BrowseInput(search.text.toString().trim(),stateFilter.selectedItemPosition,scope,columns,groupDates)
    private fun prepareBrowse(items:List<Item>,state:Map<String,GalleryMark>,input:BrowseInput,reviews:Map<String,PhoneMark> = phoneMarks):PreparedBrowse{
        val tokens=input.query.split(Regex("\\s+")).filter{it.isNotBlank()}
        val localNotes=if(tokens.isEmpty())emptyMap<String,Any?>() else photoNotes.all
        val matching=items.filter{item->
            val mark=state[item.key]?:GalleryMark()
            val pass=when(input.mode){
                0->GalleryActions.active(mark)
                1->mark.state==GalleryState.INBOX&&!mark.hidden
                2->mark.state==GalleryState.REVIEWED&&!mark.hidden
                3->mark.state==GalleryState.ARCHIVE
                4->mark.state==GalleryState.TRASH
                5->mark.favorite&&GalleryActions.active(mark)
                6->mark.hidden&&mark.state!=GalleryState.TRASH
                8->GalleryActions.active(mark) && !item.video && item.key !in reviews
                9,10->GalleryActions.active(mark) && reviews[item.key]?.pending == (input.mode == 9)
                else->true
            }
            pass&&tokens.all{t->item.name.contains(t,true)||item.album.contains(t,true)||item.date.contains(t,true)||mark.tags.any{it.contains(t,true)}||reviews[item.key]?.choice?.describe(PhoneReview.names)?.contains(t,true)==true||(localNotes[item.key] as? String)?.contains(t,true)==true}
        }
        val byDay=matching.groupBy{it.date}
        val days=GalleryTimeline.categorizedDays(matching,{it.date},{it.kind})
        val visible=when{
            !input.scope.active->emptyList()
            input.scope.all->matching
            input.scope.day!=null->byDay[input.scope.day].orEmpty()
            else->matching.filter{input.scope.includes(it.date)}
        }
        return PreparedBrowse(input,matching,byDay,days,visible,
            GalleryBrowseLayout.groupRows(visible.map{it.date},input.columns,input.groupDates&&input.scope.day==null))
    }
    private fun filter(){
        if(!::adapter.isInitialized||busy||!calendarInitialized)return
        val input=browseInput()
        val original=all;val state=marks
        val request=++browseFilterRequest
        worker.execute{
            val data=runCatching{prepareBrowse(original,state,input)}
            runOnUiThread {
                if(destroyed||busy||request!=browseFilterRequest)return@runOnUiThread
                if(input!=browseInput()||original!==all||state!==marks){queueSearch();return@runOnUiThread}
                data.onSuccess{applyBrowse(it)}.onFailure{toast("筛选失败，请重试")}
            }
        }
    }
    private fun applyBrowse(prepared:PreparedBrowse){
        matchingItems=prepared.matching;baseByDay=prepared.byDay
        if(!calendarInitialized||prepared.days!=baseDays){
            baseDays=prepared.days
            if(::calendar.isInitialized)putCalendar(calendar,baseDays,"相册日历")
        }
        if(!calendarInitialized){
            calendarInitialized=true
            // Let the native album shell draw before WebView initialization and asset parsing.
            calendarHost.postOnAnimation{
                calendarHost.postOnAnimation deferred@{
                    if(destroyed||::calendar.isInitialized)return@deferred
                    calendar=FourQuadrantCalendar(this).apply{
                        onDaySelected={key->openDay(if(key=="unknown")GalleryTimeline.UNKNOWN else key)}
                        onCategorySelected={i->toggleCalendarCategory(i+1)}
                    }
                    calendarHost.removeViewAt(0)
                    calendarHost.addView(calendar,0,FrameLayout.LayoutParams(-1,-1))
                    putCalendar(calendar,baseDays,"相册日历")
                    syncCalendar()
                }
            }
        }
        syncCalendar()
        renderDay(prepared)
    }
    private fun chooseVisualTag(){
        startVisualScan(false)
        modelTags.open({if(labels.isInitialized())labels.value.counts() else emptyMap()},
            {if(labels.isInitialized())labels.value.progress else GalleryLabelFilter.Progress()}){selectedTag->
            visualTag=selectedTag
            selectionMode=false;selected.clear()
            lastVisibleTagCount=-1
            visualTagButton.text=selectedTag?.let{modelTags.caption(it)} ?: "标签：全部 ▾"
            filterToggleButton.text=if(selectedTag!=null)"筛选 · 1" else "筛选"
            if(selectedTag!=null&&(!labels.isInitialized()||visualScope!=scope.key()))startVisualScan(false)
            renderDay();returnToTop()
        }
    }
    private fun startVisualScan(force:Boolean){
        if(busy||destroyed){toast("相册还在读取，请稍后");return}
        if(!scope.active)recentScope(30)
        val key=scope.key()
        if(!force&&visualScope==key&&visualSource===all)return
        visualScope=key;visualSource=all;lastVisibleTagCount=-1
        val photos=all.filter{!it.video&&scope.includes(it.date)&&marks[it.key]?.hidden!=true&&marks[it.key]?.state!=GalleryState.TRASH}
        labels.value.start(photos)
    }
    private fun renderVisualProgress(p:GalleryLabelFilter.Progress){
        if(!::visualStatus.isInitialized||destroyed)return
        visualProgress.visibility=if(p.total>0)View.VISIBLE else View.GONE
        visualProgress.max=p.total.coerceAtLeast(1);visualProgress.progress=p.done
        visualProgress.contentDescription="标签扫描 "+p.done+" / "+p.total
        val state=when{
            p.running->"已检查"
            p.total==0->"暂无可扫描照片"
            p.done<p.total->"扫描已暂停"
            p.failed>0->"扫描结束"
            else->"扫描完成"
        }
        labelScanButton.text=when{p.running->"暂停";p.done<p.total&&p.total>0->"继续";p.failed>0->"重试";p.total>0->"检查新增";else->"扫描"}
        visualStatus.text=p.error ?: if(p.total<=0)state
            else state+" "+p.done+"/"+p.total+" · 缓存 "+p.cached+" · 新识别 "+p.scanned+
                (if(p.failed>0)" · 未读 "+p.failed else "")
        modelTags.refresh()
        if(visualTag!=null&&::adapter.isInitialized){
            val count=labels.value.matches(visualTag)?.size ?: 0
            if(count!=lastVisibleTagCount){lastVisibleTagCount=count; renderDay()}
        }
    }
    private fun toggleCalendarCategory(index:Int){
        if(busy||waitingLocation)return
        categories=GalleryBrowseLayout.toggle(categories,index)
        selectionMode=false;selected.clear();thumbs.queue.clear()
        redrawCalendarCategories()
        renderDay()
    }
    private fun redrawCalendarCategories(){
        if(::calendar.isInitialized)putCalendar(calendar,baseDays,"相册日历")
        filteredCalendar?.let{putCalendar(it,filteredDays,"筛选日历")}
    }
    private fun putCalendar(view:FourQuadrantCalendar,days:List<GalleryTimeline.Day>,title:String){
        val categories=JSONArray()
        listOf("照片" to "#4CAF76","截图" to "#42A5F5","视频" to "#B58AF0","其他" to "#B0B6BF").forEach{(name,color)->
            categories.put(JSONObject().put("label",name).put("color",color))
        }
        val counts=JSONArray()
        days.forEach{item->counts.put(JSONObject().put("day",calendarKey(item.key))
            .put("counts",JSONArray(GalleryTimeline.Kind.values().map{item.count(it)})))}
        view.setCalendar(title,categories,counts,intArrayOf(5,20,50),calendarKey(day),focusLatest=false,
            options=JSONObject().put("unit","项").put("filterCategories",true)
                .put("activeCategories",JSONArray(this.categories.map{it.ordinal}.sorted()))
                .put("help","颜色越深，当天该类项目越多。点击图例筛选，点击有记录的日期在下方浏览缩略图。"))
    }
    private fun syncCalendar(){
        val showFiltered=advancedEnabled&&globalFilter&&matchedKeys!=null
        if(showFiltered){
            val keys=matchedKeys.orEmpty()
            if(filteredBase!==matchingItems||filteredKeys!==keys){
                filteredDays=GalleryTimeline.categorizedDays(matchingItems.filter{it.key in keys},{it.date},{it.kind})
                filteredBase=matchingItems;filteredKeys=keys
            }
            val view=filteredCalendar?:FourQuadrantCalendar(this).also{v->
                v.onDaySelected={key->openDay(if(key=="unknown")GalleryTimeline.UNKNOWN else key)}
                v.onCategorySelected={i->toggleCalendarCategory(i+1)}
                calendarHost.addView(v,FrameLayout.LayoutParams(-1,-1));filteredCalendar=v
            }
            if(renderedFilteredDays!=filteredDays){putCalendar(view,filteredDays,"筛选日历");renderedFilteredDays=filteredDays}
            indexedDays=filteredDays
        }else indexedDays=baseDays
        if(::calendar.isInitialized)calendar.visibility=if(showFiltered)View.GONE else View.VISIBLE
        filteredCalendar?.visibility=if(showFiltered)View.VISIBLE else View.GONE
        (if(showFiltered)filteredCalendar else if(::calendar.isInitialized)calendar else null)?.selectDay(calendarKey(day))
        filterToggle.visibility=if(criteria.active&&(calendarOpen||!scope.active||rangePick))View.VISIBLE else View.GONE
        filterToggle.text=if(advancedEnabled)"切回原始" else "恢复筛选"
        filterButton.text=if(advancedEnabled) (if(globalFilter)"全局筛选" else "日期筛选") else "高级筛选"
    }
    private fun toggleAdvanced(){
        if(busy||waitingLocation)return
        if(advancedEnabled){
            filterRun++;advancedRunning=false;advancedEnabled=false
        }else{
            if(!criteria.active)return
            advancedEnabled=true
        }
        selected.clear();selectionMode=false
        syncCalendar();renderDay()
        if(advancedEnabled)ensureAdvanced()
    }
    private fun setScope(next:GalleryDateScope){
        if(busy||destroyed)return
        scope=next;calendarOpen=!next.active;restoreKey=null;categories=emptySet();selectionMode=false;selected.clear();thumbs.queue.clear()
        redrawCalendarCategories()
        if(!globalFilter){filterRun++;advancedRunning=false;matchedKeys=null;matchedScope=null}
        syncCalendar();renderDay();returnToTop()
        galleryPrefs.edit().putBoolean("scope_all",scope.all).putString("scope_day",scope.day).putString("scope_start",scope.start).putString("scope_end",scope.end).remove("anchor").apply()
        if(advancedEnabled)ensureAdvanced()
        if(visualTag!=null&&scope.active)startVisualScan(false)
    }
    private fun recentScope(days:Int){
        val end=java.time.LocalDate.now()
        setScope(GalleryDateScope(start=end.minusDays((days-1).toLong()).toString(),end=end.toString()))
    }
    private fun pickDate(initial:java.time.LocalDate,done:(java.time.LocalDate)->Unit){
        android.app.DatePickerDialog(this,{_,y,m,d->done(java.time.LocalDate.of(y,m+1,d))},initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }
    private fun customScope(){
        val today=java.time.LocalDate.now()
        val first=runCatching{java.time.LocalDate.parse(scope.start?:day)}.getOrDefault(today.minusDays(6))
        val last=runCatching{java.time.LocalDate.parse(scope.end?:day)}.getOrDefault(today)
        pickDate(first){start->pickDate(maxOf(start,last)){end->
            if(end<start)toast("结束日期不能早于开始日期")
            else setScope(GalleryDateScope(start=start.toString(),end=end.toString()))
        }}
    }
    private fun showScopeMenu(){
        AlertDialog.Builder(this).setTitle("浏览范围").setItems(arrayOf("全部日期（包含未知日期）","近 7 天","近 30 天","本月","自定义起止日期","返回日历")){_,i->
            when(i){
                0->setScope(GalleryDateScope(all=true))
                1->recentScope(7)
                2->recentScope(30)
                3->{val now=java.time.LocalDate.now();setScope(GalleryDateScope(start=now.withDayOfMonth(1).toString(),end=now.toString()))}
                4->customScope()
                5->closeDay()
            }
        }.show()
    }
    private fun facetItems()=if(scope.active)matchingItems.filter{scope.includes(it.date)} else matchingItems
    private fun requestRegionIndex(items:List<Item>){
        if(indexing){toast("已有索引任务正在运行");return}
        AlertDialog.Builder(this).setTitle("统计国家与省份")
            .setMessage("读取照片和视频中的 GPS；系统地理编码服务可能联网并接收约 1 公里精度的位置，用于解析国家、省或州。只在本机保存行政区名称，不保存坐标，不上传到 GitHub。边界附近结果可能不准确；未解析的地区保持未知。")
            .setNegativeButton("取消",null).setPositiveButton("允许并统计"){_,_->
                if(Build.VERSION.SDK_INT>=29&&!granted(Manifest.permission.ACCESS_MEDIA_LOCATION)){
                    pendingRegion=items;requestPermissions(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION),7194)
                }else startIndex(items,true)
            }.show()
    }
    private fun startIndex(items:List<Item>,regions:Boolean){
        if(indexing||destroyed)return
        if(regions&&!android.location.Geocoder.isPresent()){toast("本机没有系统地理编码服务");return}
        val snapshot=indexedMeta
        val candidates=items.filter{val old=snapshot[it.key];old==null||old.camera==null||(regions&&(old.country==null||old.province==null||old.country==GalleryMediaMeta.REGION_UNKNOWN||old.province==GalleryMediaMeta.REGION_UNKNOWN))}
        if(candidates.isEmpty()){toast("当前范围已建立索引");return}
        indexing=true;cancelIndex=false;indexProgress="索引 0 / "+candidates.size
        status.text=indexProgress;status.visibility=View.VISIBLE;indexListener?.invoke()
        indexWorker.execute{
            val additions=HashMap<String,GalleryMediaMeta>()
            val regionLookup=if(regions)GalleryRegionLookup(this)else null
            val result=runCatching{
                GalleryMetadataIndex(applicationContext).use{db->
                    val batch=HashMap<String,GalleryMediaMeta>()
                    for((i,item) in candidates.withIndex()){
                        if(destroyed||cancelIndex||Thread.currentThread().isInterrupted)break
                        val value=GalleryMetadataReader.read(this,item.uri,item.video,snapshot[item.key],regionLookup)
                        batch[item.key]=value
                        if(batch.size>=100){db.putAll(batch);additions.putAll(batch);batch.clear()}
                        if((i+1)%100==0){val count=i+1;runOnUiThread{if(!destroyed){indexProgress="索引 "+count+" / "+candidates.size;status.text=indexProgress;indexListener?.invoke()}}}
                    }
                    if(batch.isNotEmpty()){db.putAll(batch);additions.putAll(batch)}
                }
            }
            runOnUiThread{
                if(destroyed)return@runOnUiThread
                indexedMeta=indexedMeta+additions;indexing=false
                indexProgress=if(result.isFailure)"索引失败，已保留 "+additions.size+" 项" else if(cancelIndex)"已停止，保存 "+additions.size+" 项" else "索引完成 · "+additions.size+" 项"
                toast(indexProgress);indexListener?.invoke()
                if(advancedEnabled&&criteria.hasFacets){filterRun++;advancedRunning=false;matchedKeys=null;matchedScope=null;ensureAdvanced()}
                renderDay()
            }
        }
    }
    private fun showAdvancedFilter(){
        if(busy||waitingLocation)return
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8))}
        fun section(title:String){
            panel.addView(label(title).apply{setTypeface(typeface,Typeface.BOLD);textSize=14f;setTextColor(SoulColors.blue);setPadding(0,dp(12),0,dp(4))})
        }
        fun dropdown(parent:LinearLayout,values:List<String>,selected:Int=0):Spinner=Spinner(this).apply{
            adapter=ArrayAdapter(this@GalleryActivity,android.R.layout.simple_spinner_dropdown_item,values)
            setSelection(selected.coerceIn(0,values.lastIndex));parent.addView(this,LinearLayout.LayoutParams(-1,dp(48)))
        }
        section("媒体类型")
        val typeRow=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        panel.addView(typeRow)
        val kinds=GalleryTimeline.Kind.values().mapIndexed{i,kind->CheckBox(this).apply{
            text=categoryNames[i+1];textSize=12f;isChecked=kind in criteria.kinds;setPadding(0,0,0,0)
            typeRow.addView(this,LinearLayout.LayoutParams(0,dp(48),1f))
        }}
        section("文件大小 · MiB")
        val sizeRow=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        panel.addView(sizeRow)
        fun sizeField(hintText:String,value:Long?):EditText=EditText(this).apply{
            inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint=hintText;isSingleLine=true;textSize=14f
            setText(value?.let{java.math.BigDecimal(it).divide(java.math.BigDecimal(1048576)).stripTrailingZeros().toPlainString()}.orEmpty())
            sizeRow.addView(this,LinearLayout.LayoutParams(0,dp(48),1f))
        }
        val min=sizeField("最小（不限）",criteria.minBytes)
        val max=sizeField("最大（不限）",criteria.maxBytes)
        section("位置")
        val location=dropdown(panel,listOf("不限位置","有 GPS","无 GPS","读取未知"),criteria.location.ordinal)
        location.contentDescription="GPS 状态"
        section("统计与筛选 · "+(if(scope.active)scope.label() else "全部匹配媒体"))
        val stats=label("").apply{textSize=12f;setTextColor(SoulColors.muted)}
        panel.addView(stats)
        val indexRow=LinearLayout(this)
        panel.addView(indexRow)
        val cameraIndex=button("统计相机"){if(indexing)cancelIndex=true else startIndex(facetItems(),false)}
        indexRow.addView(cameraIndex,LinearLayout.LayoutParams(0,dp(48),1f))
        val regionIndex=button("统计省份"){requestRegionIndex(facetItems())}
        indexRow.addView(regionIndex,LinearLayout.LayoutParams(0,dp(48),1f))
        val facetNames=listOf("相机型号","国家 / 地区","省 / 州")
        val facetSpinners=facetNames.map{title->
            val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
            panel.addView(row)
            row.addView(label(title).apply{textSize=13f},LinearLayout.LayoutParams(dp(88),dp(48)))
            Spinner(this).apply{contentDescription=title;row.addView(this,LinearLayout.LayoutParams(0,dp(48),1f))}
        }
        var values=List(3){listOf<String?>(null)}
        var initial=true
        fun updateFacets(rebuild:Boolean){
            if(rebuild){
                val items=facetItems()
                val selected=if(initial)listOf(criteria.camera,criteria.country,criteria.province)else facetSpinners.mapIndexed{i,s->values[i].getOrNull(s.selectedItemPosition)}
                val meta=items.mapNotNull{indexedMeta[it.key]}
                val facets=listOf(meta.mapNotNull{it.camera},meta.mapNotNull{it.country},meta.mapNotNull{it.province})
                values=facets.mapIndexed{i,list->
                    val counts=GalleryMediaMeta.counts(list)
                    val keys=counts.map{it.first}.toMutableList()
                    selected[i]?.let{if(it !in keys)keys.add(it)}
                    val labels=listOf("不限 · "+items.size+" 项")+keys.map{it+" · "+(counts.firstOrNull{entry->entry.first==it}?.second?:0)}
                    val keysWithNull=listOf<String?>(null)+keys
                    facetSpinners[i].adapter=ArrayAdapter(this@GalleryActivity,android.R.layout.simple_spinner_dropdown_item,labels)
                    facetSpinners[i].setSelection(keysWithNull.indexOf(selected[i]).coerceAtLeast(0))
                    keysWithNull
                }
                initial=false
                stats.text="相机已索引 "+meta.count{it.camera!=null}+" / "+items.size+" · 地区已索引 "+meta.count{it.country!=null}+" / "+items.size
            }
            if(indexing)stats.text=indexProgress
            cameraIndex.text=if(indexing)"停止索引" else "统计相机"
            regionIndex.isEnabled=!indexing
        }
        updateFacets(true)
        section("筛选范围")
        val global=CheckBox(this).apply{text="全局筛选（同时更新筛选日历）";isChecked=globalFilter||!scope.active;panel.addView(this)}
        panel.addView(label("不勾选时，仅筛选当前日期或区间；索引在本机缓存，未索引不等于无相机或无位置。").apply{textSize=12f;setTextColor(SoulColors.muted)})
        val scroll=ScrollView(this).apply{addView(panel)}
        val dialog=AlertDialog.Builder(this).setTitle("筛选相册").setView(scroll).setNegativeButton("取消",null).setNeutralButton("重置"){_,_->
            filterRun++;advancedRunning=false;criteria=GalleryFilter();advancedEnabled=false;matchedKeys=null;matchedScope=null;syncCalendar();renderDay()
        }.setPositiveButton("应用",null).create()
        indexListener={updateFacets(!indexing)}
        dialog.setOnDismissListener{indexListener=null}
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val facets=facetSpinners.mapIndexed{i,s->values[i].getOrNull(s.selectedItemPosition)}
            val next=runCatching{GalleryFilter(GalleryFilter.bytesFromMiB(min.text.toString()),GalleryFilter.bytesFromMiB(max.text.toString()),LocationFilter.values()[location.selectedItemPosition],GalleryTimeline.Kind.values().filterIndexed{i,_->kinds[i].isChecked}.toSet(),facets[0],facets[1],facets[2])}.getOrElse{min.error="请输入有效大小，且最小值不大于最大值";return@setOnClickListener}
            if(!global.isChecked&&!scope.active){toast("请先选择日期范围，或勾选全局");return@setOnClickListener}
            if(next.kinds.isEmpty()){toast("至少选择一种文件类型");return@setOnClickListener}
            filterRun++;advancedRunning=false;criteria=next;globalFilter=global.isChecked;advancedEnabled=next.active;matchedKeys=null;matchedScope=null;selected.clear();selectionMode=false
            dialog.dismiss();syncCalendar();renderDay()
            if(!advancedEnabled)return@setOnClickListener
            if(criteria.location!=LocationFilter.ANY&&Build.VERSION.SDK_INT>=29&&!granted(Manifest.permission.ACCESS_MEDIA_LOCATION)){
                waitingLocation=true;requestPermissions(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION),7193)
            }else startAdvanced()
        }
    }
    private fun ensureAdvanced(){
        if(!advancedEnabled||advancedRunning||waitingLocation||busy)return
        val scope=if(globalFilter)"*" else this.scope.key()?:return
        if(matchedKeys==null||matchedScope!=scope)startAdvanced()
    }
    @Suppress("DEPRECATION")
    private fun readLocation(item:Item,allowed:Boolean):MediaLocation{
        if(!allowed)return MediaLocation.UNKNOWN
        locationCache[item.key]?.let{return it}
        val state=runCatching{
            if(item.video){
                val reader=android.media.MediaMetadataRetriever()
                try{reader.setDataSource(this,item.uri);if(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_LOCATION).isNullOrBlank())MediaLocation.ABSENT else MediaLocation.PRESENT}
                finally{reader.release()}
            }else{
                val uri=if(Build.VERSION.SDK_INT>=29)MediaStore.setRequireOriginal(item.uri) else item.uri
                contentResolver.openInputStream(uri)?.use{stream->
                    val exif=android.media.ExifInterface(stream)
                    if(exif.getLatLong(FloatArray(2)))MediaLocation.PRESENT else MediaLocation.ABSENT
                }?:MediaLocation.UNKNOWN
            }
        }.getOrDefault(MediaLocation.UNKNOWN)
        if(state!=MediaLocation.UNKNOWN)locationCache[item.key]=state
        return state
    }
    private fun startAdvanced(){
        if(!advancedEnabled||!criteria.active||busy||destroyed||waitingLocation)return
        val scope=if(globalFilter)"*" else this.scope.key()?:return
        val snapshot=criteria
        val candidates=if(globalFilter)all else all.filter{this.scope.includes(it.date)}
        val meta=indexedMeta
        val allowed=Build.VERSION.SDK_INT<29||granted(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val serial=++filterRun
        advancedRunning=true;matchedKeys=null;matchedScope=null
        syncCalendar();renderDay()
        status.visibility=View.VISIBLE;status.text="筛选 0 / "+candidates.size
        worker.execute{
            val keys=HashSet<String>();var unknown=0
            for((i,item) in candidates.withIndex()){
                if(destroyed||serial!=filterRun)return@execute
                if(snapshot.metadataMatches(item.observation.size,item.kind)&&snapshot.facetsMatch(meta[item.key])){
                    val loc=if(snapshot.location==LocationFilter.ANY)MediaLocation.UNKNOWN else readLocation(item,allowed)
                    if(snapshot.location!=LocationFilter.ANY&&loc==MediaLocation.UNKNOWN)unknown++
                    if(snapshot.locationMatches(loc))keys.add(item.key)
                }
                if((i+1)%200==0){val count=i+1;runOnUiThread{if(!destroyed&&serial==filterRun)status.text="筛选 "+count+" / "+candidates.size}}
            }
            runOnUiThread{
                if(destroyed||serial!=filterRun)return@runOnUiThread
                advancedRunning=false;matchedKeys=keys;matchedScope=scope;unknownLocations=unknown
                syncCalendar();renderDay()
            }
        }
    }
    private fun calendarKey(key:String?)=if(key==GalleryTimeline.UNKNOWN)"unknown" else key
    private fun renderDay(prepared:PreparedBrowse?=null){
        val current=scope.key()
        val base=prepared?.visible?:when{!scope.active->emptyList();scope.all->matchingItems;day!=null->day?.let{baseByDay[it]}.orEmpty();else->matchingItems.filter{scope.includes(it.date)}}
        val filtered=if(!advancedEnabled)base else if(matchedKeys!=null&&(globalFilter||matchedScope==current))base.filter{it.key in matchedKeys.orEmpty()} else emptyList()
        val categorized=if(categories.isEmpty())filtered else filtered.filter{it.kind in categories}
        val labelKeys=if(labels.isInitialized())labels.value.matches(visualTag) else null
        visible=if(labelKeys==null)categorized else categorized.filter{it.key in labelKeys}
        if(prepared!=null&&!advancedEnabled&&categories.isEmpty()&&labelKeys==null)photoRows=prepared.rows else rebuildRows()
        if(selected.isNotEmpty())selected.retainAll(visible.mapTo(HashSet()){it.key})
        updateMemory()
        updateMealBadge()
        val short=when{
            scope.all->"全部"
            day!=null->day!!.takeLast(5)
            scope.start!=null->scope.start!!.takeLast(5)+"…"
            else->"范围"
        }
        scopeButton.text=short+" ▾"
        scopeButton.contentDescription="浏览范围："+scope.label()
        updateCalendarVisibility()
        dayBack.visibility=if(current==null)View.GONE else View.VISIBLE
        categoryBar.visibility=if(filtersOpen&&current!=null)View.VISIBLE else View.GONE
        if(current!=null){
            val countsByKind=IntArray(4);filtered.forEach{countsByKind[it.kind.ordinal]++}
            dayBack.text=scope.label()+"   ·   "+(if(visualTag==null)filtered.size else visible.size)+" 项"
            dayBack.contentDescription="清除浏览范围 "+scope.label()+"，共 "+filtered.size+" 项"
            val counts=listOf(filtered.size)+countsByKind.toList()
            categoryButtons.forEachIndexed{i,control->
                val active=if(i==0)categories.isEmpty() else GalleryTimeline.Kind.values()[i-1] in categories
                control.text=categoryNames[i]+" "+counts[i]
                control.contentDescription=categoryNames[i]+" "+counts[i]+" 项"+(if(active)"，已选中" else "")
                control.isSelected=active
                control.setTextColor(if(active)categoryColors[i] else SoulColors.text)
                control.background=GradientDrawable().apply{setColor(if(active)SoulColors.selected else SoulColors.panel);setStroke(dp(1),if(active)categoryColors[i] else SoulColors.line);cornerRadius=dp(6).toFloat()}
            }
        }
        status.text=if(busy)"读取或保存中…" else if(readingError.isNotEmpty())readingError else "本机 "+all.size+" · 当前 "+(if(current==null) (if(advancedEnabled&&globalFilter&&matchedKeys!=null)filteredDays.sumOf{it.total} else matchingItems.size) else visible.size)+(if(!canRead())" · 手机照片未授权" else if(!fullAccess())" · 部分授权" else "")
        if(indexing)status.text=indexProgress
        else if(advancedRunning)status.text="正在筛选媒体…"
        else if(advancedEnabled&&criteria.location!=LocationFilter.ANY&&matchedKeys!=null)status.append(" · 位置未知 "+unknownLocations)
        status.visibility=if(busy||readingError.isNotEmpty()||!canRead()||!fullAccess()||advancedRunning||indexing)View.VISIBLE else View.GONE
        renderSelection()
        updateBrowseChrome()
        if(visible.isNotEmpty())restoreKey?.let{key->
            restoreKey=null
            val index=visible.indexOfFirst{it.key==key}
            if(index>=0)grid.post{grid.setSelectionFromTop(GalleryBrowseLayout.rowFor(photoRows,index)+1,0)}
        }
    }
    private fun openDay(key:String){
        if(busy||destroyed||indexedDays.none{it.key==key&&it.total>0})return
        if(rangePick){
            if(key==GalleryTimeline.UNKNOWN){toast("未知日期不能作为区间端点");return}
            val start=rangeStart
            if(start==null){rangeStart=key;if(::calendar.isInitialized)calendar.selectDay(calendarKey(key));filteredCalendar?.selectDay(calendarKey(key));toast("起点 "+key+"，请选择终点");return}
            rangePick=false;rangeStart=null
            setScope(GalleryDateScope(start=minOf(start,key),end=maxOf(start,key)))
        }else setScope(GalleryDateScope(day=key))
    }
    private fun closeDay(){
        setScope(GalleryDateScope())
    }
    @Deprecated("Deprecated in Android")
    override fun onBackPressed(){if(selectionMode){selectionMode=false;selected.clear();renderSelection()}else if(scope.active)closeDay()else super.onBackPressed()}
    private fun logSelectedMeals(){
        if(!selectionMode||selected.isEmpty())return
        if(galleryMeals.hasBatch()){galleryMeals.offerBatchResume();return}
        val picked=visible.filter{it.key in selected}
        val photos=picked.mapNotNull{item->
            if(item.video||item.fallback||item.time<=0)return@mapNotNull null
            val day=runCatching{LocalDate.parse(item.date)}.getOrNull()?:return@mapNotNull null
            GalleryMealBatch.Photo(item.key,item.uri,day,item.time,item.kind==GalleryTimeline.Kind.SCREENSHOT)
        }
        val skipped=picked.size-photos.size
        if(photos.isEmpty()){toast("只能批量记有拍摄时间的照片；可打开原图手动记餐");return}
        val range=photos.minOf{it.date}.let{first->photos.maxOf{it.date}.let{last->if(first==last)first.toString() else "$first 至 $last"}}
        AlertDialog.Builder(this).setTitle("记录 "+photos.size+" 张餐照")
            .setMessage(range+"。按每张照片的拍摄时间自动归档，只上传已选的压缩图。"+
                if(skipped>0)"\n跳过 "+skipped+" 项视频或没有拍摄时间的照片。" else "")
            .setNegativeButton("取消",null)
            .setPositiveButton("确认上传"){_,_->
                if(galleryMeals.submitBatch(photos)){selectionMode=false;selected.clear();renderSelection()}
            }.show()
    }
    private val photoNotes by lazy { getSharedPreferences("photo_manual_notes_v1",MODE_PRIVATE) }
    private val noteWorker = Executors.newSingleThreadExecutor()

    private fun editNote(key:String) {
        if(busy || destroyed)return
        if(GalleryExternalAccess.check(contentResolver,key)!=GalleryExternalAccess.Outcome.MATCH){
            toast("无法核对照片，请刷新相册");return
        }
        val old=photoNotes.getString(key,null)
        val field=EditText(this).apply {
            hint="记一件照片里看不出来的事"
            minLines=2
            maxLines=5
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(old)
        }
        val dialog=AlertDialog.Builder(this).setTitle("本机描述").setMessage("仅保存在此手机。留空删除，不修改原图。")
            .setView(field).setNegativeButton("取消",null).setPositiveButton("保存",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text=field.text.toString().trim()
            if(text.length>500){field.error="最多 500 字";return@setOnClickListener}
            if(photoNotes.getString(key,null)!=old || GalleryExternalAccess.check(contentResolver,key)!=GalleryExternalAccess.Outcome.MATCH){
                toast("照片或描述已变化，请重新打开");dialog.dismiss();return@setOnClickListener
            }
            if(text.isEmpty()) photoNotes.edit().remove(key).apply() else photoNotes.edit().putString(key,text).apply()
            dialog.dismiss();filter();toast(if(text.isEmpty())"描述已删除" else "已保存本机描述")
        }
    }

    private fun findByNote(){
        val input=EditText(this).apply{
            hint="描述想找的照片"
            setSingleLine()
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        AlertDialog.Builder(this).setTitle("搜本机照片描述").setView(input)
            .setMessage("仅在当前可见的未隐藏、未归档照片中搜索手写描述，不会上传。")
            .setNegativeButton("取消",null).setPositiveButton("语义预览"){_,_->
                val query=input.text.toString().trim()
                if(query.length !in 1..256){toast("请输入 1–256 字");return@setPositiveButton}
                val current=visible
                val state=marks
                val scope=current.filter{!it.video && GalleryActions.active(state[it.key]?:GalleryMark())}
                val dialog=AlertDialog.Builder(this).setMessage("正在手机上查找…").setNegativeButton("取消",null).show()
                val job=noteWorker.submit {
                    val result=runCatching {
                        val saved=photoNotes.all
                        val docs=scope.mapNotNull { photo ->
                            val text=saved[photo.key] as? String?:return@mapNotNull null
                            if(Thread.currentThread().isInterrupted) throw InterruptedException()
                            if(GalleryExternalAccess.check(contentResolver,photo.key)==GalleryExternalAccess.Outcome.MATCH)photo to text else null
                        }
                        val hits=if(docs.isEmpty())emptyList() else {
                            val vocab=assets.open("semantic/vocab.txt").bufferedReader().use{it.readLines()}
                            MeaningEncoder(assets.open("semantic/model.onnx").use{it.readBytes()},vocab).use { encoder ->
                                MeaningIndex().rank(docs,query,{it.second},encoder::embed){}
                            }
                        }
                        docs.size to hits
                    }
                    runOnUiThread{
                        if(!destroyed && !isFinishing && dialog.isShowing){
                            dialog.dismiss()
                            if(current!==visible || state!==marks){toast("范围已变化，请重新搜索");return@runOnUiThread}
                            result.onSuccess{(count,hits)->
                                if(hits.isEmpty())toast(if(count==0)"当前范围暂无描述，请先长按单张照片添加" else "已搜 "+count+" 条描述，无足够相近结果")
                                else AlertDialog.Builder(this).setTitle("语义预览 · 已搜 "+count+" 条描述")
                                    .setItems(hits.map{it.first.date+" · "+it.second.take(60)}.toTypedArray()){_,i->
                                        val (photo,note)=hits[i]
                                        if(current===visible && state===marks && note==photoNotes.getString(photo.key,null) &&
                                            GalleryExternalAccess.check(contentResolver,photo.key)==GalleryExternalAccess.Outcome.MATCH) preview(photo)
                                        else toast("照片或描述已变化，请重新搜索")
                                    }.show()
                            }.onFailure{toast("本机语义搜索未完成")}
                        }
                    }
                }
                dialog.setOnDismissListener{job.cancel(true)}
            }.show()
    }

    private fun renderSelection(){
        actions.visibility=if(selectionMode)View.VISIBLE else View.GONE
        mealSelectionButton.isEnabled=selectionMode&&selected.isNotEmpty()
        mealSelectionButton.contentDescription="记餐，当前选中 "+selected.size+" 项"
        actions.getChildAt(0).isEnabled=selectionMode&&selected.isNotEmpty()
        actions.getChildAt(5).isEnabled = selectionMode && selected.isNotEmpty()
        actions.getChildAt(4).visibility=if(selectionMode && selected.size==1 && visible.any{it.key in selected && !it.video}) View.VISIBLE else View.GONE
        actions.getChildAt(1).isEnabled=visible.isNotEmpty()
        actions.getChildAt(2).isEnabled=visible.isNotEmpty()||selectionMode
        selectionStatus.text=if(advancedRunning)"正在筛选，切回原始可取消" else if(!scope.active)"选择日期、全部或时间范围查看图片" else if(selectionMode)"已选 "+selected.size+" / "+visible.size+" 项" else if(visible.isEmpty())"当前分类没有媒体" else "当前显示 "+visible.size+" 项"
        selectionStatus.visibility=if(!scope.active||visible.isEmpty()||advancedRunning)View.VISIBLE else View.GONE
        if(selectionMode)(actions.getChildAt(0) as Button).text="整理 "+selected.size
        adapter.notifyDataSetChanged()
    }
    private fun saveBrowse(){
        if(!::grid.isInitialized)return
        galleryPrefs.edit().putBoolean("scope_all",scope.all).putString("scope_day",scope.day)
            .putString("scope_start",scope.start).putString("scope_end",scope.end)
            .putString("anchor",visible.getOrNull(anchorIndex())?.key).apply()
    }

    private fun updateMemory(){
        val today=java.time.LocalDate.now()
        if(memoryDays!==indexedDays||memoryDate!=today){
            memoryDays=indexedDays;memoryDate=today
            memories=GalleryMemories.choices(indexedDays,today)
        }
        val allowed=(calendarOpen||!scope.active)&&!busy&&!advancedEnabled&&readingError.isEmpty()&&search.text.isBlank()&&stateFilter.selectedItemPosition==0
        memoryButton.visibility=if(allowed&&(memories.anniversaries.isNotEmpty()||memories.surprises.isNotEmpty()))View.VISIBLE else View.GONE
        memoryButton.text=if(memories.anniversaries.isNotEmpty())"✦  那年今日  ·  "+memories.anniversaries.size+" 个往年日期  ›" else "✦  手气不错  ·  看一天旧照片  ›"
    }
    private fun openMemory(){
        if(memoryButton.visibility!=View.VISIBLE)return
        if(memories.anniversaries.isNotEmpty()){showAnniversary();return}
        GalleryMemories.surprise(memories.surprises,lastMemory)?.let{date->lastMemory=date;setScope(GalleryDateScope(day=date))}
    }
    private fun showAnniversary(){
        val dates=GalleryMemories.choices(indexedDays,java.time.LocalDate.now()).anniversaries
        val dialog=AlertDialog.Builder(this).setTitle("那年今日").setNegativeButton("关闭",null)
        if(dates.isEmpty())dialog.setMessage("暂无往年同一天的照片")
        else dialog.setItems(dates.toTypedArray()){_,i->dates.getOrNull(i)?.let{setScope(GalleryDateScope(day=it))}}
        dialog.show()
    }
    private fun showReviewStats(){
        val items=if(scope.active)visible else matchingItems
        val reviewed=items.count{marks[it.key]?.state==GalleryState.REVIEWED}
        val pending=items.count{(marks[it.key]?.state?:GalleryState.INBOX)==GalleryState.INBOX}
        AlertDialog.Builder(this).setTitle("当前范围整理进度").setMessage("共 "+items.size+" 项\n已整理 "+reviewed+" 项\n待整理 "+pending+" 项\n其他状态 "+(items.size-reviewed-pending)+" 项").setPositiveButton("关闭",null).show()
    }
    private fun preview(item:Item){
        val dialog=GalleryViewerDialog(this)
        val panel=dialog.panel
        val toolbar=dialog.toolbar
        toolbar.addView(button("‹"){dialog.dismiss()}.apply{contentDescription="返回相册"},LinearLayout.LayoutParams(dp(48),dp(48)))
        toolbar.addView(label(item.name).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END},LinearLayout.LayoutParams(0,dp(48),1f))
        val media=dialog.media
        val info=label("").apply{textSize=12f;setTextColor(SoulColors.text);setBackgroundColor(SoulColors.bg)}
        var detail=if(item.video)"原视频" else "正在读取原图…"
        fun updateInfo(){
            val mark=marks[item.key]?:GalleryMark()
            info.text=item.album+" · "+item.date+(if(item.fallback)"（入库时间）" else "")+" · "+detail+"\n"+mark.state.name+(if(mark.favorite)" · 收藏" else "")+(if(mark.hidden)" · 隐藏" else "")+(if(mark.tags.isEmpty())"" else " · "+mark.tags.sorted().joinToString("、")) +
                phoneMarks[item.key]?.let { "\n手机复核 · " + it.choice.describe(PhoneReview.names) + if (it.pending) " · 待发" else " · 已发" }.orEmpty()
        }
        val video=if(item.video)VideoView(this) else null
        toolbar.addView(button("整理"){
            if(video?.isPlaying==true)video.pause()
            chooseAction(listOf(item.key)){if(dialog.isShowing)updateInfo()}
        },LinearLayout.LayoutParams(dp(64),dp(48)))
        if(!item.video)toolbar.addView(button("记餐"){
            val date=runCatching { LocalDate.parse(item.date) }.getOrElse { mealDay() }
            galleryMeals.add(date,item.uri,if(item.fallback)0 else item.time,item.key)
        },LinearLayout.LayoutParams(dp(58),dp(48)))
        toolbar.addView(button("⋯"){
            AlertDialog.Builder(this).setItems(arrayOf("使用其他应用打开原件","撤销最近整理")){_,i->
                if(i==0)runCatching{
                    if(video?.isPlaying==true)video.pause()
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(item.uri,if(item.video)"video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure{toast("无法打开原件")}
                else undo{if(dialog.isShowing)updateInfo()}
            }.show()
        }.apply{contentDescription="原件更多操作"},LinearLayout.LayoutParams(dp(48),dp(48)))
        panel.addView(info,LinearLayout.LayoutParams(-1,-2))
        val nextRow=LinearLayout(this)
        listOf(-1 to "上一张",1 to "下一张").forEach{(direction,name)->
            nextRow.addView(button(name){
                val index=visible.indexOfFirst{it.key==item.key}
                if(index>=0)visible.getOrNull(index+direction)?.let{next->dialog.dismiss();preview(next)}
            },LinearLayout.LayoutParams(0,dp(48),1f))
        }
        panel.addView(nextRow)
        updateInfo()
        var load:java.util.concurrent.Future<*>?=null
        if(video!=null){
            media.addView(video,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
            val controller=MediaController(this)
            video.setMediaController(controller)
            controller.setAnchorView(video)
            video.setOnPreparedListener{video.start()}
            video.setOnErrorListener{_,_,_->detail="视频播放失败，可使用其他应用打开";updateInfo();true}
            video.setVideoURI(item.uri)
        }else{
            val image=GalleryZoomImage(this).apply{
                contentDescription=item.name
                onNavigate={direction->
                    val index=visible.indexOfFirst{it.key==item.key}
                    if(index>=0)visible.getOrNull(index+direction)?.let{next->dialog.dismiss();preview(next)}
                }
            }
            media.addView(image,FrameLayout.LayoutParams(-1,-1))
            val loading=label("正在读取原图…").apply{gravity=Gravity.CENTER}
            media.addView(loading,FrameLayout.LayoutParams(-1,-1))
            load=previewWorker.submit{
                val decoded=runCatching{GalleryOriginalImage.decode(contentResolver,item.uri)}.getOrNull()
                runOnUiThread{
                    if(!destroyed&&dialog.isShowing){
                        if(decoded==null){loading.text="原图读取失败，可使用其他应用打开";detail="读取失败"}
                        else{
                            image.setImageBitmap(decoded.bitmap);loading.visibility=View.GONE
                            detail=decoded.width.toString()+" × "+decoded.height+(if(decoded.sampled)" · 高清预览" else " · 原图")
                        }
                        updateInfo()
                    }
                }
            }
        }
        dialog.setOnDismissListener{load?.cancel(true);video?.stopPlayback()}
        dialog.show()
    }
    private fun reviewInbox() {
        val count = phoneMarks.values.filter { it.pending }.distinctBy { it.photo.id }.size
        val options = arrayOf("待复核的手机照片", "手机待发 · $count 项", "已发到电脑", "打开电脑相册 → 文件互传")
        showSecureReviewDialog(AlertDialog.Builder(this).setTitle("手机复核箱")
            .setItems(options) { _, index ->
                if (index == 3) startActivity(Intent(this, ComputerAlbumActivity::class.java))
                else {
                    stateFilter.setSelection(index + 8)
                    filtersOpen = true
                    filterPanel.visibility = View.VISIBLE
                    filterToggleButton.setTextColor(SoulColors.blue)
                    setScope(GalleryDateScope(all = true))
                    filter()
                }
            }.setNegativeButton("关闭", null))
    }

    private fun reviewSelected(keys: List<String>, changed: () -> Unit = {}) {
        if (busy || keys.isEmpty()) return
        val wanted = keys.toHashSet()
        val photos = visible.filter { it.key in wanted && !it.video && GalleryActions.active(marks[it.key] ?: GalleryMark()) }
        if (photos.isEmpty()) { toast("请选日常图库里的照片，视频不参与复核"); return }
        if (photos.size != wanted.size) {
            showSecureReviewDialog(AlertDialog.Builder(this).setTitle("只复核 ${photos.size} 张照片？")
                .setMessage("跳过视频、隐藏、归档或不可见的 ${wanted.size - photos.size} 项。")
                .setNegativeButton("取消", null)
                .setPositiveButton("继续") { _, _ -> reviewSelected(photos.map { it.key }, changed) })
            return
        }
        busy = true
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val dialog = showSecureReviewDialog(AlertDialog.Builder(this).setTitle("手机复核 · ${photos.size} 张")
            .setMessage("正在手机上核对原图，不会上传照片…")
            .setNegativeButton("取消") { _, _ -> stop.set(true) }
            .setOnCancelListener { stop.set(true) })
        worker.execute {
            val result = runCatching {
                verifyMedia(keys)
                val ids = LinkedHashMap<String, PhonePhoto>()
                for ((index, photo) in photos.withIndex()) {
                    if (index % 10 == 0) runOnUiThread {
                        if (!destroyed && dialog.isShowing) dialog.setMessage("正在本机核对 ${index + 1} / ${photos.size}，不上传原图")
                    }
                    ids[photo.key] = reviewFingerprint(photo.observation) { check(!stop.get() && !destroyed) }
                }
                verifyMedia(keys)
                val before = PhoneReviewDb(this).use { it.marks().values.associateBy { mark -> mark.photo.id } }
                ids to before
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                dialog.dismiss()
                busy = false
                if (!stop.get()) result.onSuccess { (ids, before) ->
                    phoneReviewForm(ids, before) { change ->
                        editReviews(keys, changed) { it.save(ids, before, change) }
                    }
                }.onFailure { toast("无法核对原图。请检查权限、文件是否变动或超过 256 MiB，本批未保存") }
                if (mediaDirty) scheduleExternalRefresh()
            }
        }
    }

    private fun editReviews(keys: List<String>, changed: () -> Unit, edit: (PhoneReviewDb) -> Unit) {
        if (busy || destroyed) { toast("相册正在刷新，请重试"); return }
        busy = true
        worker.execute {
            val result = runCatching {
                verifyMedia(keys)
                PhoneReviewDb(this).use { db -> edit(db); db.marks() }
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                busy = false
                result.onSuccess { saved ->
                    phoneMarks = saved
                    selected.clear()
                    selectionMode = false
                    changed()
                    val count = saved.values.filter { it.pending }.distinctBy { it.photo.id }.size
                    toast("手机复核箱已更新 · 待发 $count 项")
                    renderSelection()
                    filter()
                }.onFailure { toast("无法更新复核箱，请刷新相册后检查权限或复核记录") }
                if (mediaDirty) scheduleExternalRefresh()
            }
        }
    }

    private fun withdrawReviews(keys: List<String>, changed: () -> Unit) {
        val rows = keys.mapNotNull { phoneMarks[it] }.distinctBy { it.photo.id }
        if (rows.isEmpty()) { toast("所选照片没有手机复核记录"); return }
        showSecureReviewDialog(AlertDialog.Builder(this).setTitle("撤下 ${rows.size} 项手机复核？")
            .setMessage("同内容副本的手机复核记录也会移除，不改原图、普通标签或已传到电脑的记录。")
            .setNegativeButton("取消", null)
            .setPositiveButton("仅从手机撤下") { _, _ -> editReviews(keys, changed) { it.withdraw(rows) } })
    }

    private fun chooseAction(keys:List<String>,onChanged:()->Unit={}){
        if(busy||keys.isEmpty()){toast(if(busy)"请等待当前操作完成" else "请先选择媒体");return}
        val names=arrayOf("设为待整理","标记已整理","归档（退出整理集合）","移入回收区（仅暂存意图）","收藏","取消收藏","隐藏","取消隐藏","添加标签","移除标签","手机复核","撤下手机复核")
        val commands=arrayOf("inbox","reviewed","archive","trash","favorite","favorite","hidden","hidden","tag_add","tag_remove")
        AlertDialog.Builder(this).setTitle("整理 "+keys.size+" 项 · 尚未同步").setItems(names){_,i->
            when(i){
                3->AlertDialog.Builder(this).setTitle("移入本地回收区？").setMessage("仅记录可撤销的整理意图，不会删除系统相册文件。不会改动电脑相册。").setNegativeButton("取消",null).setPositiveButton("暂存"){_,_->apply(keys,commands[i],"",onChanged)}.show()
                10 -> reviewSelected(keys,onChanged)
                11 -> withdrawReviews(keys,onChanged)
                8,9->{val input=EditText(this).apply{hint="标签";isSingleLine=true}
                    AlertDialog.Builder(this).setTitle(names[i]).setView(input).setNegativeButton("取消",null).setPositiveButton("确定"){_,_->apply(keys,commands[i],input.text.toString(),onChanged)}.show()}
                else->apply(keys,commands[i],if(i==4||i==6)"true" else if(i==5||i==7)"false" else "",onChanged)
            }
        }.show()
    }
    private fun verifyMedia(keys:List<String>){
        if(keys.size<=32){GalleryExternalAccess.requireMatch(contentResolver,keys);return}
        val report=runCatching{
            val current=scan().associate{it.uri.toString() to it.key}
            GalleryExternalAccess.inspect(keys){key->GalleryExternalAccess.compare(key,current[key.substringBefore('|')])}
        }.getOrElse{GalleryExternalAccess.Report(unverified=keys.size)}
        if(report.blocked>0)throw GalleryExternalAccess.Blocked(report)
    }
    private fun apply(keys:List<String>,action:String,value:String,onChanged:()->Unit={})=write(onChanged){
        verifyMedia(keys)
        journal.apply(keys,action,value)
    }
    private fun undo(after:()->Unit={})=write(after,isUndo=true){journal.undo(::verifyMedia)}
    private fun write(onChanged:()->Unit={},isUndo:Boolean=false,op:()->Int){
        if(busy||destroyed)return
        busy=true;status.visibility=View.VISIBLE;status.text=if(isUndo)"正在核对原照片和撤销记录…" else "正在核对照片并保存…"
        worker.execute{
            val result=runCatching{op() to journal.marks()}
            runOnUiThread{if(!destroyed){
                busy=false
                result.onSuccess{(count,state)->
                    marks=state
                    if(count>0){selected.clear();selectionMode=false}
                    toast(if(isUndo)if(count==0)"没有可撤销的整理" else "已撤销 "+count+" 项本机整理"
                        else if(count==0)"没有需要修改的项目" else "已整理 "+count+" 项 · 仅本机")
                    onChanged()
                }.onFailure{error->
                    when(error){
                        is GalleryExternalAccess.Blocked,is GalleryJournal.UndoConflict->{
                            val detail=error.message.orEmpty()
                            AlertDialog.Builder(this).setTitle(if(isUndo)"已阻止撤销" else "已阻止整理")
                                .setMessage(detail+"。这一批没有改动，请刷新后再检查。原文件和历史不会被删除。")
                                .setNegativeButton("关闭",null).setNeutralButton("看历史"){_,_->history()}
                                .setPositiveButton("刷新相册"){_,_->refresh()}.show()
                        }
                        else->toast(if(isUndo)"撤销未完成，历史未改动" else "保存失败，没有修改")
                    }
                }
                filter()
                if(mediaDirty)scheduleExternalRefresh()
            }}
        }
    }
    private fun history(){
        if(busy||destroyed)return
        val snapshot=all
        val stale=mediaDirty
        worker.execute{
            val result=runCatching{journal.history(snapshot.asSequence().map{it.key}.toHashSet())}
            runOnUiThread{if(!destroyed){
                val entries=result.getOrNull()
                val labels=mapOf("inbox" to "待整理","reviewed" to "已整理","archive" to "归档","trash" to "本机回收标记","favorite" to "收藏状态","hidden" to "隐藏状态","tag_add" to "添加标签","tag_remove" to "移除标签","undo" to "撤销")
                val lines=entries?.map{entry->
                    val stamp=Instant.ofEpochMilli(entry.time).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().replace('T',' ').take(16)
                    stamp+" · "+(labels[entry.action]?:entry.action)+" · "+entry.count+" 项\n"+
                        entry.state+(if(entry.unavailable>0)" · ⚠ "+entry.unavailable+" 项与当前相册对不上" else "")
                }
                val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(15),dp(5),dp(15),dp(5))}
                panel.addView(label("只记录本机标记，不能撤销其他相册 App 的删改。"+if(stale)"相册有变动，撤销前会重新核对。" else ""))
                val list=ListView(this)
                list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,lines?.ifEmpty{listOf("暂无操作")}?:listOf("读取失败"))
                panel.addView(list,LinearLayout.LayoutParams(-1,(resources.displayMetrics.heightPixels*0.54).toInt()))
                AlertDialog.Builder(this).setTitle("整理历史").setView(panel)
                    .setNegativeButton("关闭",null).setPositiveButton("撤销上次"){_,_->undo()}.show()
            }}
        }
    }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    override fun onDestroy(){
        mediaHandler.removeCallbacks(refreshOnExternalChange)
        mediaHandler.removeCallbacks(searchDebounce)
        noteWorker.shutdownNow()
        destroyed=true;revision++;filterRun++;cancelIndex=true;indexWorker.shutdownNow();thumbs.shutdownNow();previewWorker.shutdownNow();cache.evictAll()
        runCatching{contentResolver.unregisterContentObserver(mediaObserver)}
        filteredCalendar?.let{it.onDaySelected=null;(it.parent as? ViewGroup)?.removeView(it);it.destroy()}
        if(::calendar.isInitialized){calendar.onDaySelected=null;(calendar.parent as? ViewGroup)?.removeView(calendar);calendar.destroy()}
        if(galleryMealBatch.isInitialized())galleryMealBatch.value.close()
        if(labels.isInitialized())labels.value.close()
        galleryMeals.close();worker.execute{journal.close()};worker.shutdown();super.onDestroy()
    }
}

