package com.z2846852.mysoul

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.SystemClock
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Visible, local preview only. The upload worker never waits for or receives the thumbnail. */
internal class AlbumIngestPreview(
    private val context: Context, private val main: Handler, private val current: () -> IngestPreviewItem?
) {
    private val loader = Executors.newSingleThreadExecutor()
    private val gate = AlbumPreviewGate<IngestPreviewItem>()
    private var resumed = false
    private var destroyed = false
    private var signal: CancellationSignal? = null
    private val folder = caption(14f, SoulColors.text, TextUtils.TruncateAt.START)
    private val file = caption(13f, SoulColors.muted, TextUtils.TruncateAt.END)
    private val placeholder = caption(11f, SoulColors.muted, TextUtils.TruncateAt.END).apply {
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val thumbnail = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val tile = FrameLayout(context).apply {
        setBackgroundColor(SoulColors.bg)
        addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        addView(thumbnail, FrameLayout.LayoutParams(-1, -1))
    }
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setBackgroundColor(SoulColors.panel)
        addView(tile, LinearLayout.LayoutParams(dp(64), dp(64)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(caption(12f, SoulColors.muted, TextUtils.TruncateAt.END).apply { text = "正在处理" })
            addView(folder)
            addView(file)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        visibility = View.GONE
    }
    private val poll: Runnable = object : Runnable {
        override fun run() {
            refresh()
            if (resumed) main.postDelayed(this, 400L)
        }
    }

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
    private fun caption(sp: Float, color: Int, where: TextUtils.TruncateAt) = TextView(context).apply {
        textSize = sp
        setTextColor(color)
        setSingleLine(true)
        ellipsize = where
    }

    fun start() {
        if (destroyed || resumed) return
        resumed = true
        poll.run()
    }

    fun stop() {
        resumed = false
        main.removeCallbacks(poll)
        render(null)
    }

    fun close() {
        stop()
        destroyed = true
        loader.shutdownNow()
    }

    fun refresh() {
        if (destroyed) return
        val item = if (resumed) current() else null
        render(item)
        if (item == null || Build.VERSION.SDK_INT < 29) return
        val uri = Uri.parse(item.uri)
        if (!localThumbnailProvider(uri)) return
        val request = gate.begin(SystemClock.elapsedRealtime()) ?: return
        val cancel = CancellationSignal()
        signal = cancel
        val edge = dp(64).coerceIn(64, 160)
        loader.execute {
            var accessDenied = false
            val bitmap = try {
                context.contentResolver.loadThumbnail(uri, Size(edge, edge), cancel)
            } catch (_: SecurityException) {
                accessDenied = true
                null
            } catch (_: Exception) {
                null // Unavailable or cancelled: keep placeholder; never decode the original.
            }
            main.post { complete(request, cancel, bitmap, accessDenied) }
        }
    }

    private fun render(item: IngestPreviewItem?) {
        if (!gate.show(item, SystemClock.elapsedRealtime())) return
        signal?.cancel()
        thumbnail.setImageDrawable(null)
        if (item == null) {
            folder.text = ""; file.text = ""; placeholder.text = ""
            view.visibility = View.GONE
        } else {
            folder.text = "文件夹 · " + item.folder
            file.text = item.name
            placeholder.text = if (item.image) "照片" else "视频"
            view.visibility = View.VISIBLE
        }
    }

    private fun complete(request: AlbumPreviewGate.Request<IngestPreviewItem>, cancel: CancellationSignal,
                         bitmap: Bitmap?, accessDenied: Boolean) {
        if (signal === cancel) signal = null
        if (!gate.finish(request) || destroyed || !resumed || current() !== request.item || cancel.isCanceled) return
        if (accessDenied) {
            thumbnail.setImageDrawable(null)
            folder.text = ""; file.text = ""; placeholder.text = ""
            view.visibility = View.GONE
        } else if (bitmap != null) thumbnail.setImageBitmap(bitmap)
    }

    private fun localThumbnailProvider(uri: Uri) = uri.scheme == "content" && uri.authority in setOf(
        MediaStore.AUTHORITY, "com.android.providers.media.documents",
        "com.android.externalstorage.documents", "com.android.providers.downloads.documents"
    )
}
