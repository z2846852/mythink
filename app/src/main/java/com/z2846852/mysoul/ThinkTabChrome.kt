package com.z2846852.mysoul

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.view.ViewGroup
import android.widget.TextView
import com.z2846852.mykit.UpdateManager
import kotlin.math.abs

/** One set of app-level controls: diary and album pages use the same implementation. */
internal object ThinkTabChrome {
    const val MAIN_EXTRA = "think_main_tab"
    const val GALLERY_DAY_EXTRA = "think_gallery_day"
    const val SETTINGS_EXTRA = "think_settings_from_tab"
    data class Tab(val entry: String, val title: String)
    val tabs = listOf(
        Tab(ThinkLastTab.OVERVIEW, "概况"),
        Tab(ThinkLastTab.DIARY, "日记"),
        Tab(ThinkLastTab.GRAPH, "图谱"),
        Tab(ThinkLastTab.GALLERY, "相册")
    )
    fun selected(entry: String) = ThinkLastTab.parent(entry)
    fun dp(a: Activity, value: Int) = (a.resources.displayMetrics.density * value + .5f).toInt()
    private fun shape(a: Activity, fill: Int, radius: Int, stroke: Int? = null) =
        GradientDrawable().apply {
            setColor(fill); cornerRadius = dp(a, radius).toFloat()
            if (stroke != null) setStroke(dp(a, 1), stroke)
        }
    fun text(a: Activity, value: String, size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    fun tap(a: Activity, value: String, description: String, action: () -> Unit) =
        text(a, value, 14f, SoulColors.blue).apply {
            gravity = Gravity.CENTER; minHeight = dp(a, 44); contentDescription = description
            isClickable = true; isFocusable = true
            val v = TypedValue()
            if (a.theme.resolveAttribute(android.R.attr.selectableItemBackground, v, true) && v.resourceId != 0)
                setBackgroundResource(v.resourceId)
            setOnClickListener { action() }
        }
    fun header(a: Activity, title: String, settings: () -> Unit, update: () -> Unit) =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(a, title, 20f, SoulColors.text, true).apply { gravity = Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(0, dp(a, 48), 1f))
            addView(tap(a, "设置", "设置", settings), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            addView(tap(a, "更新", "检查并更新 My Think", update), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
        }
    fun version(a: Activity, updater: UpdateManager) = text(a,
        updater.versionSummary().replace("（尚无本机记录）", "").replace("版本：", " "),
        11f, SoulColors.muted).apply {
        setPadding(dp(a, 6), dp(a, 1), dp(a, 6), dp(a, 6)); maxLines = 2
    }
    fun navigation(a: Activity, active: String, open: (String) -> Unit) = LinearLayout(a).apply {
        background = shape(a, SoulColors.panel, 14)
        setPadding(dp(a, 4), dp(a, 5), dp(a, 4), dp(a, 5))
        val selected = selected(active)
        for (tab in tabs) {
            val activeTab = tab.entry == selected
            val item = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                minimumHeight = dp(a, 48); isFocusable = true; isClickable = true
                contentDescription = tab.title; isSelected = activeTab
                if (activeTab) background = shape(a, SoulColors.selected, 10)
                setOnClickListener { open(tab.entry) }
            }
            val tone = if (activeTab) SoulColors.text else SoulColors.muted
            item.addView(NavGlyph(a, tab.entry, if (activeTab) SoulColors.purple else tone),
                LinearLayout.LayoutParams(dp(a, 21), dp(a, 21)).apply { marginEnd = dp(a, 4) })
            item.addView(text(a, tab.title, 14f, tone, activeTab).apply {
                gravity = Gravity.CENTER; maxLines = 1
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }
    /** Draw at a stable 24-unit viewport instead of depending on individual OEM emoji fonts. */
    private class NavGlyph(activity: Activity, private val entry: String, ink: Int): View(activity) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=ink; style=Paint.Style.STROKE; strokeWidth=1.7f
            strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND
        }
        private val zig = Path().apply {
            moveTo(4f,16.5f); lineTo(9f,11f); lineTo(13f,15f); lineTo(16f,12f); lineTo(20f,16f)
        }
        init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(c: Canvas) {
            super.onDraw(c); c.save(); c.scale(width/24f,height/24f)
            when(entry){
                ThinkLastTab.OVERVIEW->{
                    for(x in listOf(3f,14f))for(y in listOf(3f,14f))c.drawRoundRect(x,y,x+7f,y+7f,1.5f,1.5f,pen)
                }
                ThinkLastTab.DIARY->{
                    c.drawRoundRect(4f,3f,20f,21f,2.5f,2.5f,pen)
                    c.drawLine(8f,4f,8f,20f,pen);c.drawLine(11f,9f,16.5f,9f,pen)
                    c.drawLine(11f,13f,15f,13f,pen)
                }
                ThinkLastTab.GRAPH->{
                    c.drawLine(6f,14.5f,11f,6.5f,pen);c.drawLine(13f,7f,18f,15f,pen)
                    c.drawLine(8f,16.5f,16f,17f,pen)
                    c.drawCircle(5.5f,16.5f,2.3f,pen);c.drawCircle(12f,5f,2.4f,pen);c.drawCircle(18.5f,17f,2.3f,pen)
                }
                else->{
                    c.drawRoundRect(3f,4f,21f,20f,2.5f,2.5f,pen);c.drawCircle(15.8f,8.5f,1.3f,pen);c.drawPath(zig,pen)
                }
            }
            c.restore()
        }
    }
    /** Existing native activities retain their permission, viewer and transfer lifecycles. */
    fun open(a: Activity, entry: String) {
        if (!ThinkLastTab.valid(entry)) return
        val destination = ThinkLastTab.canonical(entry) ?: return
        val target = when (destination) {
            ThinkLastTab.GALLERY -> GalleryActivity::class.java
            ThinkLastTab.COMPUTER -> ComputerAlbumActivity::class.java
            else -> MainActivity::class.java
        }
        val intent = Intent(a, target).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (target == MainActivity::class.java) intent.putExtra(MAIN_EXTRA, destination)
        ThinkLastTab.save(a, destination)
        a.startActivity(intent)
    }
    fun openGalleryDay(a:Activity, day:String) {
        ThinkLastTab.save(a,ThinkLastTab.GALLERY)
        a.startActivity(Intent(a,GalleryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(GALLERY_DAY_EXTRA,day))
    }
    fun settings(a: Activity, from: String) {
        a.startActivity(Intent(a, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(SETTINGS_EXTRA, from))
    }
}

/** Finger up enters immersive mode; finger down restores the controls. */
internal object ThinkImmersiveGesture {
    fun target(dx: Float, dy: Float, threshold: Float): Boolean? =
        if (abs(dy) < threshold || abs(dy) <= abs(dx) * 1.3f) null else dy < 0
}

/** A shared fixed header/version and bottom nav around the existing activity content. */
internal class ThinkAlbumChrome(
    private val activity: Activity, private val entry: String, title: String,
    updater: UpdateManager, content: View, private val localTools: View, private val photos: ViewGroup
) {
    private fun dp(n: Int) = ThinkTabChrome.dp(activity, n)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(SoulColors.bg)
        setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side = dp(4)
                val vertical = dp(4)
                v.setPadding(side + b.left, vertical + b.top, side + b.right, vertical + b.bottom)
            } else {
                val side = dp(4)
                val vertical = dp(4)
                @Suppress("DEPRECATION")
                v.setPadding(side + insets.systemWindowInsetLeft, vertical + insets.systemWindowInsetTop,
                    side + insets.systemWindowInsetRight, vertical + insets.systemWindowInsetBottom)
            }
            insets
        }
    }
    private val top = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        updater.recordInstalledVersion()
        addView(ThinkTabChrome.header(activity, title, { ThinkTabChrome.settings(activity, entry) },
            { updater.checkAndUpdate() }))
        setBackgroundColor(SoulColors.bg)
        setPadding(dp(6),0,dp(6),dp(4))
        (localTools.parent as? ViewGroup)?.removeView(localTools)
        addView(localTools,LinearLayout.LayoutParams(-1,-2))
    }
    private val nav = ThinkTabChrome.navigation(activity, entry) { next ->
        if (next != ThinkTabChrome.selected(entry)) ThinkTabChrome.open(activity, next)
        else if (entry == ThinkLastTab.COMPUTER) ThinkTabChrome.open(activity, ThinkLastTab.GALLERY)
    }
    var immersive = false
        private set
    private var tracking = false
    private var startX = 0f
    private var startY = 0f
    init {
        val stack=FrameLayout(activity)
        root.addView(stack,LinearLayout.LayoutParams(-1,-1))
        stack.addView(content,FrameLayout.LayoutParams(-1,-1))
        stack.addView(top,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        stack.addView(nav,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        photos.clipToPadding=false
        fun reserve(){
            if(photos.paddingTop!=top.height||photos.paddingBottom!=nav.height)
                photos.setPadding(0,top.height,0,nav.height)
            if(immersive){
                top.translationY=-top.height.toFloat()
                nav.translationY=nav.height.toFloat()
            }
        }
        top.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->reserve()}
        nav.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->reserve()}
    }
    fun showBars() = setImmersive(false)
    private fun setImmersive(value: Boolean) {
        if (immersive == value) return
        immersive = value
        for(bar in listOf(top,nav)){
            val delta=if(!value)0f else if(bar===top)-bar.height.toFloat() else bar.height.toFloat()
            bar.importantForAccessibility=if(value)View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            bar.animate().translationY(delta).setDuration(180).start()
        }
    }
    fun observe(event: MotionEvent, scrolling: View?, enabled: Boolean = true) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pos = IntArray(2)
                scrolling?.getLocationOnScreen(pos)
                tracking = enabled && scrolling != null && scrolling.isShown &&
                    event.rawX >= pos[0] && event.rawX < pos[0] + scrolling.width &&
                    event.rawY >= pos[1] && event.rawY < pos[1] + scrolling.height
                startX = event.rawX; startY = event.rawY
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
            MotionEvent.ACTION_UP -> {
                if (tracking && enabled) {
                    val target = ThinkImmersiveGesture.target(event.rawX - startX, event.rawY - startY, dp(44).toFloat())
                    if (target != null) root.post { setImmersive(target && photos.canScrollVertically(-1)) }
                }
                tracking = false
            }
        }
    }
}
