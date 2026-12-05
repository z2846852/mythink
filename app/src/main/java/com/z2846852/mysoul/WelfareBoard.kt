package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

internal class WelfareBoard(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val onClose: () -> Unit
) {
    private enum class Mode(val title: String) { STARS("星图"), GRID("相册"), LIST("列表") }
    private val selectionKey = "cognition_welfare_selection_v1"
    private val notesKey = "cognition_welfare_notes_v1"
    private val selected = WelfareCatalog.decode(prefs.getStringSet(selectionKey, emptySet()).orEmpty()).toMutableSet()
    private val notes = runCatching { JSONObject(prefs.getString(notesKey, "{}").orEmpty()) }.getOrElse { JSONObject() }
    private var mode = Mode.values().firstOrNull { it.name == prefs.getString("welfare_mode", null) } ?: Mode.STARS
    private var columns = prefs.getInt("welfare_columns", 3).coerceIn(2, 6)
    private var selectedOnly = false
    private var category: String? = null
    private val bg = Color.rgb(13, 17, 31)
    private val panel = Color.rgb(29, 34, 56)
    private val line = Color.rgb(62, 70, 107)
    private val ink = Color.rgb(240, 241, 255)
    private val muted = Color.rgb(186, 195, 225)
    private val lavender = Color.rgb(192, 175, 255)
    private lateinit var dialog: Dialog
    private lateinit var host: LinearLayout
    private lateinit var status: TextView
    private lateinit var actions: LinearLayout
    private var graph: WelfareGraphView? = null
    private var scroll: ScrollView? = null
    private var listContent: LinearLayout? = null

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
    private fun round(color: Int, border: Int = line) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(13).toFloat(); setStroke(dp(1), border)
    }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float, tone: Int = ink) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(tone)
    }
    private fun button(value: String, active: Boolean = false, onClick: () -> Unit) =
        text(value, 14f, if (active) ink else muted).apply {
            minHeight = dp(44); gravity = Gravity.CENTER; setPadding(dp(6), 0, dp(6), 0)
            background = round(if (active) Color.rgb(65, 51, 111) else panel)
            isSelected = active
            setOnClickListener { onClick() }
        }
    private fun addButton(row: LinearLayout, button: View) =
        row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })

    fun open() {
        dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val outer = column().apply { setBackgroundColor(bg) }
        val header = column().apply { setPadding(dp(12), dp(8), dp(12), dp(6)) }
        outer.addView(header)
        val headline = row()
        header.addView(headline)
        headline.addView(button("返回") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(63), -2))
        headline.addView(text("我的福利星球", 22f).apply {
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        status = text("", 13f, lavender)
        headline.addView(status)
        actions = column()
        header.addView(actions)
        host = column()
        outer.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(outer)
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        redraw()
    }

    private fun updateStatus() { status.text = "已选 ${selected.size}/100" }
    private fun options() = WelfareCatalog.visible(category, selectedOnly, selected)
    private fun note(id: Int) = notes.optString(id.toString(), "")
    private fun stars() = options().map {
        WelfareGraphView.Node(it.id, it.title, it.category, it.id in selected, note(it.id).isNotBlank())
    }

    private fun controls() {
        updateStatus()
        actions.removeAllViews()
        val modes = row()
        actions.addView(modes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        for (option in Mode.values()) addButton(modes, button(option.title, option == mode) {
            if (mode != option) {
                mode = option
                prefs.edit().putString("welfare_mode", mode.name).apply()
                redraw()
            }
        })
        val filters = row()
        actions.addView(filters, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        addButton(filters, button((category ?: "全部分类") + " ▾") { chooseCategory() })
        addButton(filters, button(if (selectedOnly) "✓ 只看已选" else "只看已选", selectedOnly) {
            selectedOnly = !selectedOnly
            refreshContent()
            graph?.fit()
        })
        if (mode == Mode.STARS) {
            addButton(filters, button("回到全图") { graph?.fit() })
        } else if (mode == Mode.GRID) {
            addButton(filters, button("小图", columns == 6) { resize(6) })
            addButton(filters, button("大图", columns == 2) { resize(2) })
        }
        actions.addView(text(when (mode) {
            Mode.STARS -> "拖动、双指缩放或点星。亮环＝已选，金点＝有备注；连线表示主题相近。"
            Mode.GRID -> "双指缩放切换 2–6 列，点卡片写一句备注。"
            Mode.LIST -> "勾选只是「我喜欢」；备注可以写做了什么、花了多少。"
        }, 12f, muted).apply { setPadding(dp(3), dp(7), dp(3), dp(3)) })
    }

    private fun chooseCategory() {
        val groups = listOf("全部分类") + WelfareCatalog.categories
        AlertDialog.Builder(activity).setTitle("福利分类").setSingleChoiceItems(
            groups.toTypedArray(), groups.indexOf(category ?: "全部分类")
        ) { picker, index ->
            category = groups[index].takeIf { index != 0 }
            picker.dismiss()
            refreshContent()
            graph?.fit()
        }.setNegativeButton("取消", null).show()
    }

    private fun redraw() {
        controls()
        host.removeAllViews()
        graph = null; scroll = null; listContent = null
        if (mode == Mode.STARS) {
            if (options().isEmpty()) {
                host.addView(text("这里还没有符合条件的已选项。", 15f, muted).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(-1, 0, 1f))
            } else {
                graph = WelfareGraphView(activity, stars()) { id -> edit(id) }
                host.addView(graph!!, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            return
        }
        val surface = ZoomScroll()
        val content = column().apply { setPadding(dp(10), dp(2), dp(10), dp(16)) }
        surface.addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
        host.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll = surface; listContent = content
        renderRows()
    }

    private fun refreshContent() {
        if (mode == Mode.STARS) {
            val current = graph
            if (current == null || options().isEmpty()) redraw()
            else { controls(); current.updateNodes(stars()) }
        } else {
            controls()
            renderRows()
        }
    }

    private fun resize(value: Int) {
        val newValue = value.coerceIn(2, 6)
        if (newValue == columns) return
        val surface = scroll
        val content = listContent
        val oldRange = if (surface == null || content == null) 0 else (content.height - surface.height).coerceAtLeast(0)
        val position = if (oldRange > 0 && surface != null) surface.scrollY.toFloat() / oldRange else 0f
        columns = newValue
        prefs.edit().putInt("welfare_columns", columns).apply()
        controls()
        renderRows()
        if (surface != null && content != null) surface.post {
            surface.scrollTo(0, ((content.height - surface.height).coerceAtLeast(0) * position).toInt())
        }
    }

    private inner class ZoomScroll : ScrollView(activity) {
        private var pinching = false
        private var factor = 1f
        private var desired = columns
        private var startingColumns = columns
        private val gestures = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { factor = 1f; startingColumns = columns; desired = columns; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                factor *= detector.scaleFactor
                desired = when {
                    factor >= 1.7f -> startingColumns - 2
                    factor >= 1.16f -> startingColumns - 1
                    factor <= .59f -> startingColumns + 2
                    factor <= .86f -> startingColumns + 1
                    else -> startingColumns
                }
                resize(desired)
                return true
            }
        }).apply { isQuickScaleEnabled = false }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (mode != Mode.GRID) return super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !pinching) {
                pinching = true
                desired = columns
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            gestures.onTouchEvent(event)
            if (pinching) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    pinching = false
                    if (event.actionMasked == MotionEvent.ACTION_UP) resize(desired)
                }
                return true
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private fun renderRows() {
        val root = listContent ?: return
        root.removeAllViews()
        val rows = options()
        if (rows.isEmpty()) {
            root.addView(text("这里还没有符合条件的已选项。", 15f, muted).apply { setPadding(dp(5), dp(14), 0, 0) })
            return
        }
        rows.groupBy { it.category }.forEach { (name, entries) ->
            root.addView(text(name, 15f, lavender).apply { setPadding(dp(4), dp(11), 0, dp(4)) })
            val count = if (mode == Mode.LIST) 1 else columns
            entries.chunked(count).forEach { section ->
                val lane = row().apply { gravity = Gravity.TOP }
                root.addView(lane, LinearLayout.LayoutParams(-1, -2))
                for (entry in section) lane.addView(tile(entry), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(3))
                })
                repeat(count - section.size) { lane.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }) }
            }
        }
    }

    private fun tile(option: WelfareCatalog.Option): View {
        val id = option.id
        val chosen = id in selected
        val compact = mode == Mode.GRID && columns >= 4
        val box = column().apply {
            setPadding(dp(if (compact) 5 else 9), dp(5), dp(if (compact) 5 else 9), dp(5))
            background = round(if (chosen) Color.rgb(48, 40, 82) else panel, if (chosen) lavender else line)
            minimumHeight = dp(if (mode == Mode.LIST) 55 else if (compact) 70 else 98)
            setOnClickListener { edit(id) }
        }
        val top = row()
        box.addView(top)
        if (!compact) {
            val mark = CheckBox(activity).apply {
                contentDescription = "选中" + option.title
                buttonTintList = ColorStateList.valueOf(lavender)
                isChecked = chosen
            }
            top.addView(mark, LinearLayout.LayoutParams(dp(46), dp(48)))
            mark.setOnCheckedChangeListener { _, checked ->
                setSelected(id, checked)
                if (selectedOnly) refreshContent()
                else { updateStatus(); box.background = round(if (checked) Color.rgb(48, 40, 82) else panel, if (checked) lavender else line) }
            }
        }
        val heading = if (compact && chosen) "✓ ${option.title}" else option.title
        top.addView(text(heading, if (compact) 11f else 15f).apply {
            maxLines = if (compact) 3 else 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val saved = note(id)
        if (saved.isNotBlank() || !compact) box.addView(text(
            if (saved.isNotBlank()) { if (compact) "有备注" else saved } else "＋ 备注",
            if (compact) 10f else 12f, muted
        ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        return box
    }

    private fun setSelected(id: Int, checked: Boolean) {
        if (checked) selected.add(id) else selected.remove(id)
        prefs.edit().putStringSet(selectionKey, selected.map(Int::toString).toSet()).apply()
    }

    private fun edit(id: Int) {
        val option = WelfareCatalog.options.firstOrNull { it.id == id } ?: return
        val form = column().apply { setPadding(dp(20), dp(5), dp(20), dp(8)) }
        val check = CheckBox(activity).apply { text = "我想要"; isChecked = id in selected }
        form.addView(check)
        val entry = EditText(activity).apply {
            hint = "一句话记下做了什么、花了多少"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 5
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
            setText(note(id))
        }
        form.addView(entry)
        AlertDialog.Builder(activity).setTitle(option.title).setView(form)
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                val value = entry.text.toString().trim()
                if (value.isBlank()) notes.remove(id.toString()) else notes.put(id.toString(), value)
                if (check.isChecked) selected.add(id) else selected.remove(id)
                prefs.edit().putString(notesKey, notes.toString())
                    .putStringSet(selectionKey, selected.map(Int::toString).toSet()).apply()
                refreshContent()
            }.show()
    }
}
