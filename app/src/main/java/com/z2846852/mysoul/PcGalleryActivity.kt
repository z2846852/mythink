package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Separate, read-only view of Window. Never sends Android MediaStore writes. */
class PcGalleryActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val control = Executors.newSingleThreadExecutor()
    private val originals = Executors.newSingleThreadExecutor()
    private val thumbnails = ThreadPoolExecutor(3, 3, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(80), ThreadPoolExecutor.AbortPolicy())
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private var started = false
    private var busy = false
    private var waitingForPair = false
    private var generation = 0
    private var client: PcGalleryClient? = null
    private var page: PcGalleryClient.Page? = null
    private var cursors = listOf<String?>(null)
    private var preview: Dialog? = null
    private lateinit var status: TextView
    private lateinit var grid: GridView
    private lateinit var previous: Button
    private lateinit var next: Button
    private lateinit var pair: Button
    private lateinit var adapter: BaseAdapter

    private val poller = object : Runnable {
        override fun run() {
            val connection = client
            val old = page
            if (!started || connection == null) return
            if (!busy) {
                if (old == null) loadPage(listOf(null)) else {
                    val epoch = generation
                    busy = true
                    control.execute {
                        val outcome = runCatching { connection.revision() }
                        ui.post {
                            if (epoch != generation || !started) return@post
                            busy = false
                            outcome.fold({ revision ->
                                if (old.revision != revision) {
                                    preview?.dismiss()
                                    invalidatePage()
                                    loadPage(listOf(null))
                                } else showPageStatus()
                            }, { status.text = explain(it) + " · 显示上次已读取结果" })
                        }
                    }
                }
            }
            schedulePoll()
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun label(s: String, size: Float = 14f) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(SoulColors.text)
    }
    private fun button(s: String, action: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        setOnClickListener { action() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Best-effort cleanup after a prior process termination during a read-only preview.
        cacheDir.listFiles()?.filter { it.name.startsWith("pc_gallery_") && it.name.endsWith(".part") &&
            System.currentTimeMillis() - it.lastModified() > 60L * 60 * 1000 }?.forEach { it.delete() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(b.left + dp(8), b.top + dp(4), b.right + dp(8), b.bottom + dp(4))
            }
            insets
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(button("‹") { finish() }.apply { contentDescription = "返回手机相册" },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label("电脑图库", 19f), LinearLayout.LayoutParams(0, -2, 1f))
        pair = button("连接") { showPairing() }
        header.addView(pair, LinearLayout.LayoutParams(dp(78), dp(48)))
        header.addView(button("刷新") { if (client == null) showPairing() else loadPage() },
            LinearLayout.LayoutParams(dp(62), dp(48)))
        root.addView(header)
        status = label("在电脑开启 Window 局域网图库，再在这里连接。", 13f).apply {
            setPadding(dp(5), dp(8), dp(5), dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status)
        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = dp(3)
            verticalSpacing = dp(3)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            contentDescription = "电脑照片，点按查看原图，不导入手机相册"
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        adapter = object : BaseAdapter() {
            override fun getCount() = page?.items?.size ?: 0
            override fun getItem(position: Int) = page!!.items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val image = (convertView as? ImageView) ?: ImageView(this@PcGalleryActivity).apply {
                    layoutParams = android.widget.AbsListView.LayoutParams(-1, dp(112))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(SoulColors.panel)
                }
                val photo = getItem(position)
                image.tag = photo.id
                image.contentDescription = photo.name
                image.setImageBitmap(cache.get(photo.id))
                if (image.drawable == null) loadThumbnail(photo, image)
                return image
            }
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, index, _ ->
            page?.items?.getOrNull(index)?.let(::openPhoto)
        }
        val footer = LinearLayout(this)
        previous = button("上一页") { if (cursors.size > 1) loadPage(cursors.dropLast(1)) }
        next = button("下一页") {
            page?.nextCursor?.let { nextCursor ->
                if (nextCursor !in cursors) loadPage(cursors + nextCursor)
            }
        }
        footer.addView(previous, LinearLayout.LayoutParams(0, dp(48), 1f))
        footer.addView(next, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(footer)
        setContentView(root)
        updatePageButtons()
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (client == null && !waitingForPair) showPairing()
        else if (client != null) loadPage()
        schedulePoll()
    }

    override fun onStop() {
        super.onStop()
        started = false
        generation++
        busy = false
        ui.removeCallbacks(poller)
        thumbnails.queue.clear()
        preview?.dismiss()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        thumbnails.shutdownNow()
        control.shutdownNow()
        originals.shutdownNow()
        cache.evictAll()
        client = null
    }

    private fun schedulePoll() {
        ui.removeCallbacks(poller)
        if (started && client != null) ui.postDelayed(poller, 3500L)
    }

    private fun showPairing() {
        if (waitingForPair) return
        waitingForPair = true
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(8))
        }
        content.addView(label("只在自己的局域网连接。输入电脑 Window 显示的地址、配对码和证书指纹。退出页面后配对信息不会保存。", 13f))
        fun field(hintText: String, kind: Int) = EditText(this).apply {
            hint = hintText
            inputType = kind
            isSingleLine = true
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            content.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val endpoint = field("地址：https://192.168.1.10:8765", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val token = field("配对码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val pin = field("证书指纹（64 位）", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val view = ScrollView(this).apply { addView(content) }
        val dialog = AlertDialog.Builder(this).setTitle("连接电脑图库").setView(view)
            .setNegativeButton("取消", null).setPositiveButton("连接", null).create()
        dialog.setOnDismissListener {
            waitingForPair = false
            token.text.clear()
            pin.text.clear()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val connection = runCatching {
                PcGalleryClient.pair(endpoint.text.toString(), token.text.toString(), pin.text.toString())
            }.getOrElse {
                pin.error = "请核对局域网 HTTPS 地址、配对码和 64 位证书指纹"
                return@setOnClickListener
            }
            generation++
            busy = false
            client = connection
            pair.text = "重连"
            dialog.dismiss()
            invalidatePage()
            loadPage(listOf(null))
            schedulePoll()
        }
    }

    private fun loadPage(target: List<String?> = cursors) {
        val connection = client ?: return
        if (!started || busy) return
        val epoch = generation
        busy = true
        updatePageButtons()
        status.text = "读取电脑图库…"
        control.execute {
            val attempt = runCatching { connection.page(target.last()) }
            ui.post {
                if (epoch != generation || !started) return@post
                busy = false
                attempt.fold({ result ->
                    val before = page
                    if (target.last() != null && before != null && before.revision != result.revision) {
                        preview?.dismiss()
                        invalidatePage()
                        loadPage(listOf(null))
                        return@fold
                    }
                    val changed = before?.revision != result.revision || cursors != target
                    if (changed) {
                        thumbnails.queue.clear()
                        cache.evictAll()
                    }
                    page = result
                    cursors = target
                    if (changed || before?.items != result.items) {
                        adapter.notifyDataSetChanged()
                        grid.setSelection(0)
                    }
                    showPageStatus()
                }, {
                    if ((it as? PcGalleryClient.RequestFailure)?.statusCode == 409 && target.last() != null) {
                        preview?.dismiss()
                        invalidatePage()
                        loadPage(listOf(null))
                    } else status.text = explain(it) + if (page != null) " · 显示上次已读取结果" else ""
                })
                updatePageButtons()
            }
        }
    }

    private fun invalidatePage() {
        page = null
        cursors = listOf(null)
        thumbnails.queue.clear()
        cache.evictAll()
        adapter.notifyDataSetChanged()
        updatePageButtons()
    }

    private fun showPageStatus() {
        val current = page ?: return
        val message = if (current.items.isEmpty()) "电脑图库暂无可浏览照片" else
            "只读 · 第 ${cursors.size} 页 · ${current.items.size} 张 · 已连接"
        if (status.text != message) status.text = message
    }

    private fun updatePageButtons() {
        previous.isEnabled = !busy && cursors.size > 1 && page != null
        next.isEnabled = !busy && page?.nextCursor?.let { it !in cursors } == true
    }

    private fun loadThumbnail(photo: PcGalleryClient.Photo, image: ImageView) {
        val connection = client ?: return
        val revision = page?.revision ?: return
        val epoch = generation
        try {
            thumbnails.execute {
                val result = runCatching {
                    connection.photo(photo, false) { stream, length ->
                        require(length <= THUMB_LIMIT)
                        val bytes = ByteArrayOutputStream()
                        PcGalleryClient.boundedCopy(stream, bytes, THUMB_LIMIT)
                        val data = bytes.toByteArray()
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                        BitmapFactory.decodeByteArray(data, 0, data.size, sample(bounds, 480))
                    }
                }.getOrNull() ?: return@execute
                ui.post {
                    if (epoch != generation || !started || page?.revision != revision) return@post
                    cache.put(photo.id, result)
                    if (image.tag == photo.id) image.setImageBitmap(result)
                }
            }
        } catch (_: RejectedExecutionException) { /* A later bind can request it again. */ }
    }

    private fun openPhoto(photo: PcGalleryClient.Photo) {
        val connection = client ?: return
        preview?.dismiss()
        val zoom = GalleryZoomImage(this)
        val note = label("正在从电脑读取原图…", 13f)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
            addView(note, LinearLayout.LayoutParams(-1, dp(40)))
            addView(zoom, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val dialog = AlertDialog.Builder(this).setTitle(photo.name).setView(layout)
            .setPositiveButton("关闭", null).create()
        preview = dialog
        dialog.setOnDismissListener { if (preview == dialog) preview = null }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val epoch = generation
        originals.execute {
            val result = runCatching {
                val file = File.createTempFile("pc_gallery_", ".part", cacheDir)
                try {
                    RandomAccessFile(file, "rw").use { scratch ->
                        // Keep only the open descriptor. Unlink before any photo bytes arrive so
                        // not even process death can leave a recoverable preview file in cache.
                        if (!file.delete()) throw java.io.IOException("Cannot create anonymous preview scratch")
                        connection.photo(photo, true) { stream, length ->
                            require(length <= ORIGINAL_LIMIT)
                            val sink = object : OutputStream() {
                                override fun write(value: Int) { scratch.write(value) }
                                override fun write(bytes: ByteArray, off: Int, len: Int) { scratch.write(bytes, off, len) }
                            }
                            PcGalleryClient.boundedCopy(stream, sink, ORIGINAL_LIMIT)
                        }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        scratch.seek(0)
                        BitmapFactory.decodeFileDescriptor(scratch.fd, null, bounds)
                        scratch.seek(0)
                        val bitmap = BitmapFactory.decodeFileDescriptor(scratch.fd, null, sample(bounds, 2560))
                            ?: throw java.io.IOException("Unsupported original format")
                        bitmap to "${bounds.outWidth} × ${bounds.outHeight}"
                    }
                } finally {
                    file.delete()
                }
            }
            ui.post {
                if (epoch != generation || !started || !dialog.isShowing || preview != dialog) return@post
                result.fold({
                    zoom.setImageBitmap(it.first)
                    note.text = "${it.second} · 双指缩放"
                }, { error -> note.text = explain(error, true) })
            }
        }
    }

    private fun sample(bounds: BitmapFactory.Options, maxEdge: Int): BitmapFactory.Options {
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        var value = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / value > maxEdge) value *= 2
        return BitmapFactory.Options().apply { inSampleSize = value }
    }

    private fun explain(error: Throwable, original: Boolean = false) = when (error) {
        is SSLException -> "证书指纹不匹配或证书已失效，请重新核对配对信息"
        is PcGalleryClient.RequestFailure -> when (error.statusCode) {
            401, 403 -> "配对码已失效，请重新连接"
            404 -> "这张照片已不在电脑图库，返回刷新"
            409 -> "电脑图库刚有更新，请刷新"
            else -> "电脑暂时无法提供图库"
        }
        else -> if (original) "原图读取失败、格式不支持或文件过大" else
            "暂时无法连接电脑，请检查同一 Wi-Fi 和 Window 服务"
    }

    private companion object {
        const val THUMB_LIMIT = 1024 * 1024
        const val ORIGINAL_LIMIT = 48 * 1024 * 1024
    }
}
