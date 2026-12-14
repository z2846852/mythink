package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A separate read-only surface: no local MediaStore, meal, journal or upload actions. */
class ComputerAlbumActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("computer_album_v1", MODE_PRIVATE) }
    private val control = Executors.newFixedThreadPool(2)
    private val images = ThreadPoolExecutor(3, 3, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(80), ThreadPoolExecutor.DiscardOldestPolicy())
    private val cache = object : LruCache<String, Bitmap>(18 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val photos = mutableListOf<PcPhoto>()
    private val ids = hashSetOf<String>()
    private var client: AlbumClient? = null
    private var pair: AlbumPair? = null
    private var next: String? = null
    private var busy = false
    private var retryNeeded = false
    @Volatile private var epoch = 0
    private var pending: Future<*>? = null
    private lateinit var state: TextView
    private lateinit var action: Button
    private lateinit var forget: Button
    private lateinit var spinner: ProgressBar
    private lateinit var grid: GridView

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    private fun chip(label: String, onTap: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        setSingleLine()
        setTextColor(SoulColors.text)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(6), 0, dp(6), 0)
        background = GradientDrawable().apply {
            setColor(SoulColors.panel)
            cornerRadius = dp(12).toFloat()
        }
        setOnClickListener { onTap() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SoulColors.bg)
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left + dp(8), b.top + dp(6), b.right + dp(8), b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(dp(8) + insets.systemWindowInsetLeft, insets.systemWindowInsetTop + dp(6),
                        dp(8) + insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(chip("‹ 手机相册") { finish() }, LinearLayout.LayoutParams(dp(94), dp(46)))
        bar.addView(TextView(this).apply {
            text = "电脑相册"
            gravity = Gravity.CENTER
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(SoulColors.text)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        forget = chip("⋯") { confirmForget() }.apply { contentDescription = "解除配对" }
        bar.addView(forget, LinearLayout.LayoutParams(dp(44), dp(46)))
        bar.addView(chip("刷新") { startSearch() }, LinearLayout.LayoutParams(dp(54), dp(46)).apply {
            marginStart = dp(4)
        })
        root.addView(bar)
        val info = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(8), dp(5), dp(8))
        }
        spinner = ProgressBar(this)
        info.addView(spinner, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        state = TextView(this).apply {
            textSize = 14f
            setTextColor(SoulColors.muted)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        info.addView(state, LinearLayout.LayoutParams(0, -2, 1f))
        action = chip("") {}
        info.addView(action, LinearLayout.LayoutParams(-2, dp(46)).apply { marginStart = dp(6) })
        root.addView(info)
        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = dp(3)
            verticalSpacing = dp(3)
            adapter = tiles
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
                override fun onScroll(view: AbsListView?, first: Int, count: Int, total: Int) {
                    if (total > 0 && first + count >= total - 12 && !busy && !retryNeeded) {
                        next?.let { loadPage(it) }
                    }
                }
            })
            setOnItemClickListener { _, tile, position, _ ->
                val photo = photos[position]
                val bitmap = cache.get(photo.id)
                if (bitmap == null) bind(tile as ImageView, photo)
                else AlertDialog.Builder(this@ComputerAlbumActivity)
                    .setTitle(photo.date.ifEmpty { "电脑相册" })
                    .setView(ImageView(this@ComputerAlbumActivity).apply {
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(bitmap)
                    }).show()
            }
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestApplyInsets()
    }

    override fun onStart() {
        super.onStart()
        startSearch()
    }

    override fun onStop() {
        reset()
        super.onStop()
    }

    override fun onDestroy() {
        control.shutdownNow()
        images.shutdownNow()
        super.onDestroy()
    }

    private fun reset() {
        epoch++
        pending?.cancel(true)
        pending = null
        images.queue.clear()
        client = null
        next = null
        pair = null
        busy = false
        retryNeeded = false
        cache.evictAll()
        photos.clear()
        ids.clear()
        tiles.notifyDataSetChanged()
    }

    private fun confirmForget() {
        AlertDialog.Builder(this).setTitle("解除配对？")
            .setMessage("只清除手机上的连接凭据。下次连接需要在电脑上重新允许。")
            .setNegativeButton("取消", null)
            .setPositiveButton("解除配对") { _, _ ->
                preferences.edit().remove("pair").apply()
                startSearch()
            }.show()
    }

    private fun status(message: String, button: String? = null, tap: () -> Unit = {}) {
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        state.text = message
        action.visibility = if (button == null) View.GONE else View.VISIBLE
        action.text = button.orEmpty()
        action.setOnClickListener { tap() }
        forget.visibility = if (pair == null) View.GONE else View.VISIBLE
    }

    private fun <T> work(message: String, run: () -> T, ok: (T) -> Unit, fail: (Throwable) -> Unit) {
        val generation = epoch
        busy = true
        status(message)
        pending = control.submit {
            val result = runCatching(run)
            runOnUiThread {
                if (generation == epoch) {
                    busy = false
                    result.fold(ok, fail)
                }
            }
        }
    }

    private fun startSearch() {
        reset()
        val saved = AlbumPair.decode(preferences.getString("pair", null))
        pair = saved
        work("正在查找电脑…请在同一网络打开 Windows 相册。", {
            AlbumDiscovery(applicationContext).find(saved)
        }, { found ->
            client = found
            if (saved != null) loadPage(null)
            else status("已发现电脑，首次连接需要在电脑上确认。", "开始配对") { requestPair(found) }
        }, ::showError)
    }

    private fun requestPair(found: AlbumClient) {
        val nonce = AlbumPair.nonce()
        val code = found.code(nonce)
        work("核对码  " + code + "\n请在电脑上核对，一致才点允许。", { found.pair(nonce) }, { token ->
            preferences.edit().putString("pair", token.encode()).apply()
            pair = token
            loadPage(null)
        }, ::showError)
    }

    private fun showError(error: Throwable) {
        val message = when (error) {
            is AlbumNoWifi -> "请让手机和电脑连接同一个家庭网络。"
            is SecurityException -> "无法访问局域网，请检查网络权限。"
            is AlbumPinError -> "这台电脑的身份已改变，未连接。确认是自己的电脑后，可在 ⋯ 解除配对。"
            is AlbumNotFound -> "未找到电脑。请打开电脑相册，确认连接同一个家庭网络。"
            is AlbumHttpError -> when (error.status) {
                401 -> "配对已失效，请重新配对。"
                403 -> "电脑未允许本次连接。"
                408 -> "配对超时，请在电脑旁重试。"
                409 -> "电脑正忙或相册有变化，请刷新。"
                429 -> "刚完成一次配对请求，请稍后重试。"
                else -> "电脑相册暂不可用。"
            }
            else -> "连接中断，请确认电脑相册已打开。"
        }
        retryNeeded = true
        if (error is AlbumHttpError && error.status == 401) {
            reset()
            preferences.edit().remove("pair").apply()
            status(message, "重新连接", ::startSearch)
        } else status(message, "重试", ::startSearch)
    }

    private fun loadPage(cursor: String?) {
        val current = client ?: return
        val credential = pair ?: return
        if (busy) return
        work("正在读取缩略图…", { current.page(credential, cursor) }, { page ->
            next = page.next
            val fresh = page.items.filter { ids.add(it.id) }
            if (fresh.isEmpty() && next != null) {
                showError(AlbumHttpError(409))
            } else {
                photos.addAll(fresh)
                status(if (photos.isEmpty()) "电脑相册里还没有照片。"
                    else "只读 · 已加载 " + photos.size + " / " + page.total + " 张")
                tiles.notifyDataSetChanged()
            }
        }, { failure ->
            if (cursor != null && failure is AlbumHttpError && failure.status == 409) startSearch()
            else showError(failure)
        })
    }

    private val tiles = object : BaseAdapter() {
        override fun getCount() = photos.size
        override fun getItem(position: Int) = photos[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled as? ImageView ?: ImageView(this@ComputerAlbumActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(SoulColors.panel)
            }
            view.layoutParams = AbsListView.LayoutParams(-1, grid.columnWidth.coerceAtLeast(dp(72)))
            bind(view, photos[position])
            return view
        }
    }

    private fun bind(view: ImageView, photo: PcPhoto) {
        val current = client ?: return
        val credential = pair ?: return
        val generation = epoch
        val key = photo.id
        val cached = cache.get(key)
        view.contentDescription = photo.date + " 缩略图"
        view.tag = key
        view.setImageBitmap(cached)
        if (cached != null) return
        images.execute {
            if (epoch != generation) return@execute
            val result = runCatching {
                cache.get(key) ?: decode(current.thumbnail(credential, key))
            }
            runOnUiThread {
                if (generation != epoch) return@runOnUiThread
                result.onSuccess {
                    cache.put(key, it)
                    if (view.tag == key) view.setImageBitmap(it)
                }.onFailure {
                    if (it is AlbumHttpError && it.status == 401) showError(it)
                    else if (view.tag == key) {
                        view.contentDescription = "缩略图不可用，点击重试"
                        view.setImageResource(android.R.drawable.ic_menu_rotate)
                        if (it !is AlbumHttpError && !busy) showError(it)
                    }
                }
            }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth in 1..2048 && options.outHeight in 1..2048)
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 600) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    }
}
