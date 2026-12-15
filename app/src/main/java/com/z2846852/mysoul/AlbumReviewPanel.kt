package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.util.LruCache
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor

internal enum class ReviewExit { EXPIRED, UNSUPPORTED, BROWSE }

/** Only constructed after the existing pairing flow. Nothing here goes to the
 * phone gallery, SharedPreferences, savedInstanceState, clipboard or disk. */
internal class AlbumReviewPanel(
    private val host: Activity, private val client: AlbumClient, private val pair: AlbumPair,
    private val control: ExecutorService, private val images: ThreadPoolExecutor,
    private val decode: (ByteArray, Int) -> Bitmap,
    private val automatic: Boolean,
    private val transfer: () -> Unit,
    private val leave: (ReviewExit) -> Unit
) : LinearLayout(host) {
    private val colors = SoulColors
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(host).apply { orientation = VERTICAL }
    private fun text(label: String, color: Int = colors.text, size: Float = 14f) = TextView(host).apply {
        text = label
        textSize = size
        setTextColor(color)
        setPadding(dp(5), dp(5), dp(5), dp(5))
    }
    private fun Button.highlight(active: Boolean) {
        isSelected = active
        setTextColor(if (active) colors.bg else colors.text)
        background = GradientDrawable().apply {
            setColor(if (active) SoulColors.green else SoulColors.panel)
            cornerRadius = dp(12).toFloat()
        }
    }
    private fun button(title: String, tap: () -> Unit) = Button(host).apply {
        text = title
        textSize = 14f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(3), dp(4), dp(3), dp(4))
        setMinHeight(dp(46))
        highlight(false)
        setOnClickListener { tap() }
    }
    private fun LinearLayout.cell(v: View, weight: Float = 1f) {
        addView(v, LayoutParams(0, -2, weight).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
    }

    private var group: ReviewBucket? = null
    private var index: ReviewIndex? = null
    private var firstLoad = true
    private var editor: ReviewEdit? = null
    private var selection: ReviewItem? = null
    private var pending: Future<*>? = null
    private var saving = false
    private var blocked = false
    private var scopeLost = false
    private var active = false
    @Volatile private var generation = 0
    private val heading = text("电脑相册", colors.text, 17f).apply {
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
    }
    private val back = button("‹ 相册") { goBack() }
    private val refresh = button("刷新") { if (!saving) reload() }
    private val status = text("", colors.muted).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val history = button("查看记录 ›") { showGroup(ReviewBucket.DONE) }.apply {
        visibility = GONE
        textSize = 13f
        setTextColor(colors.blue)
        setBackgroundColor(colors.bg)
    }
    private val body = column()
    private val scroll = ScrollView(host).apply { addView(body) }
    private val actions = row()
    private val tabs = row()
    private val grid = AlbumPhotoGrid(host)
    private var rows: List<ReviewItem> = emptyList()
    private var anchorId: String? = null
    private var anchorPosition = 0
    private val thumbnails = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val ticker = Runnable { if (active && !saving && pending == null) reload(true) }
    private var errorDialog: AlertDialog? = null
    private var preview: AlbumPhotoViewer? = null
    private var photo: Bitmap? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(colors.bg)
        addView(row().apply {
            addView(back, LayoutParams(dp(72), dp(46)))
            cell(heading)
            addView(refresh, LayoutParams(dp(72), dp(46)))
        })
        addView(row().apply {
            cell(status)
            addView(history, LayoutParams(dp(82), dp(46)))
            addView(button("文件互传", transfer), LayoutParams(dp(90), dp(46)))
        })
        addView(tabs)
        addView(scroll, LayoutParams(-1, 0, 1f))
        grid.adapter = ReviewTiles()
        grid.hint = { rows.getOrNull(it)?.number.orEmpty() }
        grid.setOnItemClickListener { _, _, position, _ -> showPreview(position) }
        grid.setOnItemLongClickListener { _, _, position, _ ->
            rows.getOrNull(position)?.let { open(it) }
            true
        }
        addView(grid.viewport, LayoutParams(-1, 0, 1f))
        grid.viewport.visibility = GONE
        addView(actions)
    }

    fun resumeReview() {
        if (active) {
            if (!saving && pending == null) reload(true)
            return
        }
        active = true
        reload()
    }

    fun pauseReview() {
        active = false
        invalidateRequests()
        if (saving) editor?.uncertain = true
        saving = false
        errorDialog?.dismiss()
        clearPreviews()
        photo = null
        body.removeAllViews()
        actions.removeAllViews()
        status.text = ""
        history.visibility = GONE
    }

    private fun clearPreviews() {
        preview?.dismiss()
        preview = null
        thumbnails.evictAll()
        rows = emptyList()
        grid.adapter = ReviewTiles() // drop recycled views too, not just the bitmap cache
        showGrid(false)
    }

    private fun showGrid(show: Boolean) {
        if (!show) tabs.removeAllViews()
        grid.viewport.visibility = if (show) VISIBLE else GONE
        scroll.visibility = if (show) GONE else VISIBLE
    }

    private fun invalidateRequests() {
        generation++
        removeCallbacks(ticker)
        pending?.cancel(true)
        pending = null
        images.queue.clear()
    }

    private var quickPolls = 0
    private fun schedule() {
        removeCallbacks(ticker)
        if (active && !saving && !blocked) postDelayed(ticker, if (quickPolls in 1..6) 2500L else 15_000L)
    }

    private fun <T> request(read: () -> T, result: (T) -> Unit, fail: (Throwable) -> Unit) {
        removeCallbacks(ticker)
        blocked = false
        val run = generation
        pending = control.submit {
            val value = runCatching(read)
            host.runOnUiThread {
                if (run != generation || !active) return@runOnUiThread
                pending = null
                value.fold(result, fail)
                if (pending == null) schedule()
            }
        }
    }

    private fun failure(e: Throwable) {
        history.visibility = GONE
        if (e is AlbumHttpError && e.status == 401) {
            leave(ReviewExit.EXPIRED)
            return
        }
        if (e is AlbumHttpError && (e.status == 403 || e.status == 404)) {
            invalidateRequests()
            clearPreviews()
            photo = null
            body.removeAllViews()
            actions.removeAllViews()
            if (automatic && firstLoad && selection == null) {
                leave(ReviewExit.UNSUPPORTED)
                return
            }
            if (selection == null) index = null
            scopeLost = true
            errorDialog?.dismiss()
            blocked = true
            // Do not poll unsupported older desktops, or display a revoked scope.
        }
        if (e is AlbumHttpError && e.status == 503) quickPolls++ else quickPolls = 0
        status.text = if (editor?.uncertain == true) "暂时无法核实是否已保存，请刷新。" + reviewFailure(e) else reviewFailure(e)
        if (selection == null || body.childCount == 0) {
            actions.removeAllViews()
            actions.cell(button(if (selection == null) "浏览照片" else "返回列表") {
                if (selection == null) leave(ReviewExit.BROWSE) else goBack()
            })
            actions.cell(button("重试") { reload() })
        }
    }

    private fun discard(message: String, yes: () -> Unit) {
        if (errorDialog?.isShowing == true) return
        errorDialog = AlertDialog.Builder(host).setTitle("放弃本次修改？").setMessage(message)
            .setNegativeButton("继续编辑", null).setPositiveButton("放弃") { _, _ -> yes() }
            .create().apply {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                show()
            }
    }

    fun goBack() {
        if (saving) return
        when {
            selection != null && editor?.dirty == true -> discard("这张照片的修改尚未确认写回电脑。") { returnToPage() }
            selection != null -> returnToPage()
            group != null && index != null -> showGroup(null)
            else -> host.finish()
        }
    }

    private fun returnToPage() {
        selection = null
        editor = null
        photo = null
        if (scopeLost) {
            invalidateRequests()
            index = null
            group = null
            reload()
            return
        }
        index?.let { renderPage(it) }
        reload(quiet = true)
    }

    private fun reload(quiet: Boolean = false) {
        if (!active || saving) return
        val target = selection
        if (target != null) {
            loadItem(target, quiet)
            return
        }
        if (!quiet) {
            invalidateRequests()
            actions.removeAllViews()
            body.removeAllViews()
            showGrid(false)
            history.visibility = GONE
            status.text = "正在整理分类…"
            actions.cell(button("浏览照片") { leave(ReviewExit.BROWSE) })
        }
        request({ client.reviewIndex(pair) }, { data ->
            val previous = index
            firstLoad = false
            scopeLost = false
            quickPolls = 0
            index = data
            if (!quiet || previous != data || (body.childCount == 0 && grid.viewport.visibility != VISIBLE)) {
                if (quiet && grid.viewport.visibility == VISIBLE) remember(grid.firstVisiblePosition)
                renderPage(data)
            } else updateHeader(data)
        }, { failure(it) })
    }

    private fun updateHeader(data: ReviewIndex) {
        val current = group
        val items = current?.let { data.rows(it) }
        history.visibility = if (current == null) VISIBLE else GONE
        back.text = if (current == null) "‹ 相册" else "‹ 分类"
        heading.text = if (items == null) "电脑相册" else current.title + " · " + items.size
        status.text = when {
            current == null -> "人工" + data.summary
            current == ReviewBucket.UNKNOWN -> "AI 暂无明确初标，请逐张判断。"
            current in ReviewBucket.groups && items != null -> {
                val done = items.count { it.done }
                "AI 初标 " + (items.size - done) + " · 人工确认 " + done
            }
            else -> data.summary
        }
    }

    private fun remember(position: Int) {
        anchorPosition = position.coerceAtLeast(0)
        anchorId = rows.getOrNull(position)?.id
    }

    private fun showGroup(target: ReviewBucket?) {
        if (!active || saving || selection != null) return
        val data = index ?: return
        group = target
        anchorId = null
        anchorPosition = 0
        renderPage(data)
        schedule()
    }

    private fun renderPage(data: ReviewIndex) {
        invalidateRequests()
        preview?.dismiss()
        preview = null
        body.removeAllViews()
        actions.removeAllViews()
        tabs.removeAllViews()
        updateHeader(data)
        val current = group
        rows = current?.let(data::rows).orEmpty()
        (grid.adapter as BaseAdapter).notifyDataSetChanged()
        showGrid(current != null && rows.isNotEmpty())
        if (current == null) {
            body.addView(ReviewOverview(host, data) { showGroup(it) })
            actions.cell(button("浏览照片") { leave(ReviewExit.BROWSE) })
            scroll.scrollTo(0, 0)
            return
        }
        if (current !in ReviewBucket.groups) {
            listOf(ReviewBucket.PENDING, ReviewBucket.DONE, ReviewBucket.ALL).forEach { target ->
                tabs.cell(button(target.title + " " + data.rows(target).size) { showGroup(target) }.apply {
                    highlight(current == target)
                })
            }
        }
        if (rows.isEmpty()) {
            val message = when {
                data.items.isEmpty() -> "当前共享范围内暂无可用照片。"
                current == ReviewBucket.PENDING && data.unavailable > 0 -> "可用部分已确认，另有 " + data.unavailable + " 张不可用。"
                current == ReviewBucket.PENDING -> "全部确认完成。"
                else -> "这一组暂无照片。"
            }
            body.addView(text(message, colors.green, 16f))
            return
        }
        val position = rows.indexOfFirst { it.id == anchorId }.takeIf { it >= 0 }
            ?: anchorPosition.coerceIn(rows.indices)
        grid.setSelection(position)
    }

    private inner class ReviewTile : FrameLayout(host) {
        val image = ImageView(host).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val caption = text("", colors.text, 11f).apply {
            setBackgroundColor(0xb0000000.toInt())
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        init {
            setBackgroundColor(colors.panel)
            addView(image, FrameLayout.LayoutParams(-1, -1))
            addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
    }

    private inner class ReviewTiles : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val tile = recycled as? ReviewTile ?: ReviewTile()
            val item = rows[position]
            tile.layoutParams = AbsListView.LayoutParams(-1, grid.columnWidth.coerceAtLeast(1))
            tile.caption.text = item.number + if (grid.numColumns <= 3) " · " + item.badge else ""
            tile.caption.setTextColor(if (item.done) colors.green else colors.amber)
            tile.contentDescription = item.number + " · " + item.badge +
                if (item.numbers.size > 1) " · 相同照片 " + item.numbers.size + " 张" else ""
            thumbnail(item, tile.image)
            return tile
        }
    }

    private fun showPreview(position: Int) {
        if (!active || saving || preview != null || position !in rows.indices) return
        val run = generation
        val snapshot = rows
        preview = AlbumPhotoViewer(
            host, control, position, count = { snapshot.size },
            at = { i -> snapshot.getOrNull(i)?.let { AlbumSlide(it.id, it.number + " · " + it.badge) } },
            read = { decode(client.reviewThumb(pair, it), 2048) },
            onDenied = { if (active && run == generation) failure(it) },
            onExit = { last ->
                if (active && run == generation) {
                    preview = null
                    if (selection == null) {
                        remember(last)
                        grid.reveal(last)
                    }
                }
            },
            review = { i ->
                val item = snapshot[i]
                if (active && run == generation && !saving && selection?.id != item.id) {
                    if (editor?.dirty == true) discard("这张照片的修改尚未确认写回电脑。") { open(item) }
                    else open(item)
                }
            }
        ).also { it.show() }
    }

    private fun thumbnail(item: ReviewItem, target: ImageView) {
        val run = generation
        val key = item.id
        target.tag = key
        val cached = thumbnails.get(key)
        target.setImageBitmap(cached)
        if (cached != null) return
        images.execute {
            if (generation != run) return@execute
            val bitmap = runCatching { thumbnails.get(key) ?: decode(client.reviewThumb(pair, key), 240) }
            host.runOnUiThread {
                if (generation != run || !active) return@runOnUiThread
                bitmap.fold({
                    thumbnails.put(key, it)
                    if (target.tag == key) target.setImageBitmap(it)
                }, {
                    if (it is AlbumHttpError && it.status in listOf(401, 403)) failure(it)
                    else if (target.tag == key) target.setImageResource(android.R.drawable.ic_menu_rotate)
                })
            }
        }
    }

    private fun open(item: ReviewItem) {
        preview?.dismiss()
        preview = null
        remember(rows.indexOfFirst { it.id == item.id })
        showGrid(false)
        selection = item
        editor = null
        photo = null
        history.visibility = GONE
        back.text = "‹ 列表"
        heading.text = item.number
        body.removeAllViews()
        actions.removeAllViews()
        loadItem(item, false)
    }

    private fun loadItem(target: ReviewItem, quiet: Boolean) {
        val data = checkNotNull(index)
        val needsPhoto = photo == null
        if (!quiet) {
            invalidateRequests()
            status.text = "正在核对电脑记录…"
        }
        request({
            val fresh = client.reviewDetail(pair, target.id, data.names)
            val image = if (needsPhoto) decode(client.reviewThumb(pair, target.id), 768) else null
            fresh to image
        }, { (fresh, image) ->
            scopeLost = false
            if (rows.isEmpty()) rows = group?.let(data::rows).orEmpty()
            if (image != null) photo = image
            val prior = editor
            val unchanged = prior?.item == fresh && prior.conflict == null && !prior.uncertain
            val edit = prior ?: ReviewEdit(fresh).also { editor = it }
            if (edit.uncertain && fresh.revision > edit.item.revision && fresh.human == edit.selected) {
                saved(fresh)
                return@request
            }
            val uncertain = edit.uncertain
            edit.update(fresh)
            selection = fresh
            status.text = when {
                edit.conflict != null -> "电脑上的确认已变化。你的选择还在，暂未写入。"
                uncertain -> "未保存，已保留你的修改。请检查后再次确认。"
                else -> data.summary
            }
            if (!quiet || !unchanged || image != null || body.childCount == 0) renderItem(edit, data, prior == null)
        }, { failure(it) })
    }

    private fun renderItem(edit: ReviewEdit, data: ReviewIndex, first: Boolean) {
        body.removeAllViews()
        actions.removeAllViews()
        val original = edit.item
        val image = checkNotNull(photo)
        val large = ImageView(host).apply {
            setImageBitmap(image)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(colors.panel)
            contentDescription = "查看大图 · " + original.number
            setOnClickListener { showPreview(rows.indexOfFirst { it.id == original.id }) }
        }
        body.addView(large, LayoutParams(-1, dp(240)))
        if (original.numbers.size > 1) {
            body.addView(text("相同照片共用结果：" + original.numbers.take(12).joinToString("、") +
                if (original.numbers.size > 12) " 等 " + original.numbers.size + " 张" else "", colors.muted, 12f))
        }
        val fresh = edit.conflict ?: original
        if (edit.conflict != null) {
            body.addView(text("电脑最新：" + fresh.human.describe(data.names), colors.red))
            body.addView(text("我的选择：" + edit.selected.describe(data.names), colors.blue))
            body.addView(row().apply {
                cell(button("载入电脑结果") {
                    if (!saving) discard("将重新载入电脑的分类和标签。") {
                        edit.loadLatest()
                        status.text = data.summary
                        renderItem(edit, data, false)
                    }
                })
                cell(button("保留我的选择") {
                    if (!saving && edit.conflict === fresh) {
                        edit.loadLatest(keepMine = true)
                        status.text = if (edit.dirty) "已保留，请检查并重新确认。" else data.summary
                        renderItem(edit, data, false)
                    }
                })
            })
        } else if (original.done) {
            body.addView(text("已确认：" + original.human.describe(data.names), colors.green))
        }
        val choices = mutableListOf<Button>()
        val groupButtons = linkedMapOf<ReviewGroup, Button>()
        val labelButtons = linkedMapOf<String, Button>()
        val submit = button(if (group == ReviewBucket.PENDING) "确认并下一张" else "确认写回电脑") { submit(edit, data) }
        val skip = button("下一张") { nextItem(original) }
        fun mark() {
            groupButtons.forEach { (key, v) -> v.highlight(edit.selected.group == key) }
            labelButtons.forEach { (key, v) -> v.highlight(key in edit.selected.labels) }
            choices.forEach { it.isEnabled = !saving && edit.conflict == null && !edit.uncertain }
            submit.isEnabled = edit.canConfirm && !saving
            submit.highlight(submit.isEnabled)
            submit.alpha = if (submit.isEnabled) 1f else .5f
            skip.isEnabled = !saving && !edit.dirty
            skip.alpha = if (skip.isEnabled) 1f else .45f
        }
        if (fresh.hasDraft) {
            body.addView(row().apply {
                cell(text("AI 草稿：" + fresh.draft.describe(data.names), colors.amber))
                val use = button("采用草稿") {
                    if (!saving) { edit.selected = fresh.draft; mark() }
                }
                choices.add(use)
                addView(use, LayoutParams(dp(80), -2))
            })
        } else body.addView(text("暂无 AI 草稿，请手动选择。", colors.muted))
        body.addView(text("分类 · 单选", colors.text, 15f))
        body.addView(row().apply {
            ReviewGroup.entries.forEach { group ->
                val option = button(group.title) {
                    if (!saving) { edit.selected = edit.selected.copy(group = group); mark() }
                }
                choices.add(option)
                groupButtons[group] = option
                cell(option)
            }
        })
        body.addView(row().apply {
            cell(text("细标签 · 可多选", colors.text, 15f))
            val clear = button("清空标签") {
                if (!saving) { edit.selected = edit.selected.copy(labels = emptySet()); mark() }
            }
            choices.add(clear)
            addView(clear, LayoutParams(dp(80), -2))
        })
        data.names.entries.chunked(2).forEach { fields ->
            body.addView(row().apply {
                fields.forEach { (key, name) ->
                    val option = button(name) {
                        if (!saving) { edit.selected = edit.selected.toggle(key); mark() }
                    }
                    choices.add(option)
                    labelButtons[key] = option
                    cell(option)
                }
                if (fields.size < 2) cell(View(host))
            })
        }
        actions.cell(skip)
        actions.cell(submit, 2f)
        mark()
        if (first) scroll.scrollTo(0, 0)
    }

    private fun nextItem(item: ReviewItem) {
        if (editor?.dirty == true || saving) return
        val rows = checkNotNull(index).rows(checkNotNull(group))
        val position = rows.indexOfFirst { it.id == item.id }
        val next = rows.getOrNull(position + 1)
        if (position >= 0 && next != null) {
            open(next)
        } else returnToPage()
    }

    private fun submit(edit: ReviewEdit, data: ReviewIndex) {
        if (!active || saving || edit !== editor || !edit.canConfirm) return
        val item = edit.item
        val choice = edit.selected
        val payload = edit.request(data.names)
        invalidateRequests()
        saving = true
        status.text = "正在写回电脑…"
        renderItem(edit, data, false)
        request({
            val result = client.confirmReview(pair, item.id, data.names, payload)
            if (result.human != choice || result.revision <= item.revision) throw AlbumProtocolError()
            result
        }, { saved(it) }, { error ->
            saving = false
            if (error is AlbumHttpError && error.status in listOf(401, 403, 404)) {
                failure(error)
            } else {
                // The write may have landed. Read back first; never replay a POST on a timer.
                edit.uncertain = true
                status.text = "正在核对保存结果…"
                renderItem(edit, data, false)
                loadItem(item, true)
            }
        })
    }

    private fun saved(result: ReviewItem) {
        saving = false
        Toast.makeText(host, "已写回电脑", Toast.LENGTH_SHORT).show()
        val previous = checkNotNull(index)
        val fresh = previous.update(result)
        index = fresh
        if (group == ReviewBucket.PENDING) {
            val before = previous.rows(ReviewBucket.PENDING)
            val after = fresh.rows(ReviewBucket.PENDING)
            val pos = before.indexOfFirst { it.id == result.id }
            if (after.isNotEmpty()) {
                val next = pos.coerceAtLeast(0) % after.size
                rows = after
                open(after[next])
                return
            }
        }
        returnToPage()
    }
}
