package com.z2846852.mysoul

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import com.z2846852.mykit.UpdateManager
import kotlin.math.abs

/** One set of app-level controls: diary and album pages use the same implementation. */
internal object ThinkTabChrome {
    const val MAIN_EXTRA = "think_main_tab"
    const val SETTINGS_EXTRA = "think_settings_from_tab"
    data class Tab(val entry: String, val title: String, val symbol: String)
    val tabs = listOf(
        Tab(ThinkLastTab.main(0), "时间线", "◉"),
        Tab(ThinkLastTab.main(2), "日记", "▤"),
        Tab(ThinkLastTab.GALLERY, "相册", "▧"),
        Tab(ThinkLastTab.main(3), "认知", "◇"),
        Tab(ThinkLastTab.main(5), "财务", "¥")
    )
    fun selected(entry: String) = if (entry == ThinkLastTab.COMPUTER) ThinkLastTab.GALLERY else entry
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
    fun home(a: Activity, action: () -> Unit = { toHome(a) }) =
        tap(a, "首页", "返回 My Think 首页（时间线）", action)
    fun header(a: Activity, title: String, settings: () -> Unit, update: () -> Unit,
               openHome: () -> Unit = { toHome(a) }) =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(a, title, 22f, SoulColors.text, true).apply { gravity = Gravity.CENTER_VERTICAL },
                LinearLayout.LayoutParams(0, dp(a, 48), 1f))
            addView(home(a, openHome), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            addView(tap(a, "设置", "设置", settings), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
            addView(tap(a, "更新", "检查并更新 My Think", update), LinearLayout.LayoutParams(dp(a, 52), dp(a, 48)))
        }
    fun version(a: Activity, updater: UpdateManager) = text(a,
        updater.versionSummary().replace("（尚无本机记录）", "").replace("版本：", " "),
        11f, SoulColors.muted).apply {
        setPadding(dp(a, 6), dp(a, 1), dp(a, 6), dp(a, 6)); maxLines = 2
    }
    fun navigation(a: Activity, active: String, open: (String) -> Unit) = LinearLayout(a).apply {
        background = shape(a, SoulColors.panel, 22, SoulColors.line)
        setPadding(dp(a, 4), dp(a, 5), dp(a, 4), dp(a, 5))
        val selected = selected(active)
        val pending = runCatching { MonthlyReviewStore(a).pending().isNotEmpty() }.getOrDefault(false)
        for (tab in tabs) {
            val overdue = tab.entry == ThinkLastTab.main(3) && pending
            val activeTab = tab.entry == selected
            val caption = tab.title + if (overdue) " ●" else ""
            val item = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(a, 6), 0, dp(a, 6))
                isFocusable = true; isClickable = true; minimumHeight = dp(a, 48)
                contentDescription = if (tab.entry == ThinkLastTab.main(0)) "首页（时间线）" else caption
                isSelected = activeTab
                if (activeTab) background = shape(a, SoulColors.selected, 16)
                setOnClickListener { open(tab.entry) }
            }
            item.addView(text(a, tab.symbol, 20f,
                if (overdue) Color.rgb(215, 65, 65) else if (activeTab) SoulColors.purple else SoulColors.muted)
                .apply { gravity = Gravity.CENTER })
            item.addView(text(a, caption, 11f, if (activeTab) SoulColors.text else SoulColors.muted).apply {
                gravity = Gravity.CENTER; maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(9, 11, 1, TypedValue.COMPLEX_UNIT_SP)
            })
            addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }
    /** Home leaves the nested task; Back still unwinds the current page. */
    fun toHome(a: Activity) {
        val entry = ThinkLastTab.main(0)
        ThinkLastTab.save(a, entry)
        a.startActivity(Intent(a, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(MAIN_EXTRA, entry))
    }

    /** Existing native activities retain their permission and viewer lifecycles. */
    fun open(a: Activity, entry: String) {
        if (!ThinkLastTab.valid(entry) || ThinkLastTab.restoredEntry(entry) != entry) return
        if (entry == ThinkLastTab.main(0)) { toHome(a); return }
        val target = when (entry) {
            ThinkLastTab.GALLERY -> GalleryActivity::class.java
            ThinkLastTab.COMPUTER -> ComputerAlbumActivity::class.java
            else -> MainActivity::class.java
        }
        val intent = Intent(a, target).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (target == MainActivity::class.java) intent.putExtra(MAIN_EXTRA, entry)
        ThinkLastTab.save(a, entry)
        a.startActivity(intent)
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
    updater: UpdateManager, content: View, private val localTools: View? = null
) {
    private fun dp(n: Int) = ThinkTabChrome.dp(activity, n)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(SoulColors.bg)
        setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side = dp(if (immersive) 0 else 16)
                val vertical = dp(if (immersive) 0 else 8)
                v.setPadding(side + b.left, vertical + b.top, side + b.right, vertical + b.bottom)
            } else {
                val side = dp(if (immersive) 0 else 16)
                val vertical = dp(if (immersive) 0 else 8)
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
        addView(ThinkTabChrome.version(activity, updater), LinearLayout.LayoutParams(-1, -2))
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
        root.addView(top)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nav)
    }
    fun showBars() = setImmersive(false)
    private fun setImmersive(value: Boolean) {
        if (immersive == value) return
        immersive = value
        val visibility = if (value) View.GONE else View.VISIBLE
        top.visibility = visibility
        nav.visibility = visibility
        localTools?.visibility = visibility
        root.requestApplyInsets()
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
                    if (target != null) root.post { setImmersive(target) }
                }
                tracking = false
            }
        }
    }
}
