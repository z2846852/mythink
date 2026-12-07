package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.random.Random

/** Deterministic, offline visual map. Gesture coordinates are in viewport pixels. */
internal class WelfareGraphView(
    context: Context,
    nodes: List<Node>,
    catalog: List<Node>,
    private val explicitRelations: List<Pair<Int, Int>>? = null,
    private val onToggle: ((Int) -> Unit)? = null,
    private val persistentSelection: Boolean = onToggle != null,
    private val centerSparse: Boolean = false,
    private val quietOverview: Boolean = false,
    private val onFocusChanged: (Int?) -> Unit
) : View(context) {
    data class Node(val id: Int, val title: String, val category: String, val selected: Boolean, val hasNote: Boolean, val keyword: String)
    private data class Star(val id: Int, val position: PointF, val color: Int, val group: Int)
    private data class Cluster(val name: String, val center: PointF, val color: Int, val members: List<Star>, val glow: RadialGradient)
    private data class Spark(val x: Float, val y: Float, val radius: Float, val alpha: Int)

    private val density = resources.displayMetrics.density
    private val worldWidth = 1000f
    private val worldHeight = maxOf(if(explicitRelations==null)1360f else 390f, ((catalog.map { it.category }.distinct().size + 1) / 2) * 267f + 25f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titleFace = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val normalFace = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val palette = listOf("#7AEBD4", "#72B8FF", "#AEA0FF", "#EA96EF", "#FF9CB5", "#FDB78A", "#F9DA7F", "#AFF0A0", "#77E1FF", "#98A8FF").map { Color.parseColor(it) }
    private var dataById = nodes.associateBy { it.id }
    private val sparse = centerSparse && catalog.map { it.category }.distinct().size == 1 && catalog.size <= 5
    private val clusters = place(catalog)
    private val starsById = clusters.flatMap { it.members }.associateBy { it.id }
    private var visibleStars = starsById.values.filter { it.id in dataById }
    private var visibleClusters = clusters.filter { cluster -> cluster.members.any { it.id in dataById } }
    private var activeRelations = emptyList<Pair<Star, Boolean>>()
    private var litRelations = emptyList<WelfareGraphLayout.Edge>()
    private var doubleTapId: Int? = null
    private var scale = 1f
    private var baseScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var hadMultiplePointers = false
    var focusedId: Int? = null
        private set
    private var sky: LinearGradient? = null

    // Connect concrete pairs with shared activities; same-category lines are drawn separately.
    private val bridges = listOf(
        1 to 56, 5 to 13, 10 to 95, 12 to 51, 14 to 88, 16 to 98, 20 to 59,
        23 to 61, 24 to 65, 27 to 36, 28 to 87, 33 to 49, 34 to 54, 35 to 92,
        36 to 62, 38 to 67, 47 to 89, 50 to 97, 53 to 80, 58 to 69, 60 to 93,
        68 to 83, 72 to 95, 76 to 86, 77 to 90, 81 to 82, 85 to 86, 93 to 99
    )

    private val sparks = Random(2048).let { random ->
        List(130) {
            Spark(random.nextFloat() * worldWidth, random.nextFloat() * worldHeight,
                0.7f + random.nextFloat() * 1.6f, 24 + random.nextInt(70))
        }
    }

    init {
        contentDescription = if (onToggle != null) "福利星图，单击查看关联，双击星星点亮或熄灭，双指缩放，拖动平移。读屏操作请切到列表。" else "星图，双指缩放，拖动平移；点一颗星显示关联。"
        updateLitRelations()
        isClickable = true
    }

    /** Update preferences without resetting zoom or re-laying the constellation. */
    fun updateNodes(nodes: List<Node>) {
        val next = nodes.associateBy { it.id }
        val filterChanged = next.keys != dataById.keys
        dataById = next
        if (filterChanged) {
            visibleStars = starsById.values.filter { it.id in next }
            visibleClusters = clusters.filter { cluster -> cluster.members.any { it.id in next } }
            if (focusedId?.let { it !in next } == true) focus(null)
            else updateRelations()
        }
        updateLitRelations()
        invalidate()
    }

    private fun updateLitRelations() {
        if (!persistentSelection) return
        val all = starsById.values.map { WelfareGraphLayout.Star(it.id, it.group, WelfareGraphLayout.Point(it.position.x, it.position.y)) }
        litRelations = if(explicitRelations!=null)emptyList() else WelfareGraphLayout.litRelations(all, dataById.keys, dataById.values.filter { it.selected }.mapTo(hashSetOf()) { it.id }, bridges)
    }

    private fun place(nodes: List<Node>): List<Cluster> {
        return nodes.sortedBy { it.id }.groupBy { it.category }.entries.mapIndexed { index, (category, items) ->
            // Freeze the positions from the complete catalog, never from a filter or a selection.
            val (x, y) = if(sparse) WelfareGraphLayout.Point(500f,195f) else WelfareGraphLayout.center(index)
            val center = PointF(x, y)
            val color = palette[index % palette.size]
            val members = items.mapIndexed { i, node ->
                val (px, py) = if(sparse) WelfareGraphLayout.Point(x+(i-(items.size-1)/2f)*158f,
                    y+if(i%2==0)24f else -18f) else WelfareGraphLayout.position(index, i, items.size)
                Star(node.id, PointF(px, py), color, index)
            }
            val glow = RadialGradient(x, y, 175f, intArrayOf(
                alpha(color, 44), alpha(color, 20), alpha(color, 0)
            ), null, Shader.TileMode.CLAMP)
            Cluster(category, center, color, members, glow)
        }
    }

    private fun focus(id: Int?) {
        if (focusedId == id) return
        focusedId = id
        updateRelations()
        invalidate()
        onFocusChanged(id)
    }

    fun selectNode(id:Int?) { if (id == null || id in dataById) focus(id) }

    fun relationCount(): Int = activeRelations.size

    private fun updateRelations() {
        val visible = visibleStars.map {
            WelfareGraphLayout.Star(it.id, it.group, WelfareGraphLayout.Point(it.position.x, it.position.y))
        }
        if (explicitRelations != null) {
            val picked = focusedId
            val visibleIds = dataById.keys
            activeRelations = explicitRelations.mapNotNull { (from, to) ->
                val next = when (picked) { from -> to; to -> from; else -> null }
                if (next == null || next !in visibleIds) null else starsById[next]?.let { it to true }
            }.distinctBy { it.first.id }
            return
        }
        activeRelations = WelfareGraphLayout.relations(focusedId, visible, bridges).mapNotNull { relation ->
            starsById[relation.id]?.let { it to relation.crossCategory }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            sky = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.rgb(10, 18, 38), Color.rgb(16, 16, 38), Color.rgb(8, 12, 25)),
                null, Shader.TileMode.CLAMP)
            fit()
        }
    }

    /** Fits all 100 stars; the selected star remains selected. */
    fun fit() {
        if (width <= 0 || height <= 0) return
        val inset = 12 * density
        baseScale = minOf((width - inset * 2) / worldWidth, (height - inset * 2) / worldHeight).coerceAtLeast(0.01f)
        scale = baseScale
        offsetX = (width - worldWidth * scale) / 2f
        offsetY = (height - worldHeight * scale) / 2f
        invalidate()
    }

    private fun alpha(color: Int, amount: Int): Int = (color and 0xFFFFFF) or (amount.coerceIn(0, 255) shl 24)
    private fun circle(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, outline: Float = 0f) {
        paint.color = color
        paint.style = if (outline > 0) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = outline
        canvas.drawCircle(x, y, radius, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.style = Paint.Style.FILL
        paint.shader = sky
        paint.color = Color.WHITE
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)
        sparks.forEach { circle(canvas, it.x, it.y, it.radius, alpha(0xAFC8FF, it.alpha)) }
        visibleClusters.forEach { cluster ->
            val (x, y) = cluster.center.let { it.x to it.y }
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.shader = cluster.glow
            canvas.drawCircle(x, y, 175f, paint)
            paint.shader = null
        }
        litRelations.forEach { edge ->
            val from = starsById.getValue(edge.from)
            val to = starsById.getValue(edge.to)
            line(canvas, from, to, edge.crossCategory, if (dataById[from.id]?.selected == true && dataById[to.id]?.selected == true) 1f else .62f)
        }
        val focused = focusedId?.let(starsById::get)
        if (focused != null) activeRelations.forEach { (neighbor, shared) -> line(canvas, focused, neighbor, shared) }
        visibleStars.forEach { star ->
            val node = dataById[star.id] ?: return@forEach
            val p = star.position
            val highlighted = node.selected || (!persistentSelection && star.id == focusedId)
            val r = if (highlighted) 11.5f else 7.5f + (star.id % 3)
            if (highlighted) {
                circle(canvas, p.x, p.y, r + 13f, alpha(star.color, 32))
                circle(canvas, p.x, p.y, r + 6f, alpha(star.color, 172), 2f)
            }
            if (persistentSelection && star.id == focusedId) circle(canvas, p.x, p.y, r + 10f, alpha(Color.WHITE, 210), 1.5f)
            circle(canvas, p.x, p.y, r, alpha(star.color, if (highlighted) 255 else if (persistentSelection) 118 else 222))
            circle(canvas, p.x - 2f, p.y - 2f, r * 0.32f, alpha(Color.WHITE, if (highlighted || !persistentSelection) 194 else 85))
            if (node.hasNote) {
                circle(canvas, p.x + r + 6f, p.y - r - 5f, 4.2f, Color.rgb(255, 215, 141))
            }
        }
        val zoom = scale / baseScale
        visibleClusters.forEach { cluster ->
            caption(canvas, cluster.name, cluster.center.x, cluster.center.y - 103f, 28f, cluster.color, true)
        }
        val labelSize = labelSize(zoom)
        visibleStars.forEach { star ->
            val node = dataById[star.id] ?: return@forEach
            val active = node.selected || star.id == focusedId
            if (node.keyword.isBlank() || (quietOverview && zoom<1.65f && star.id!=focusedId)) return@forEach
            val tint = if (active) star.color else soften(star.color)
            val showDetail = zoom >= 2.35f
            val rows = if (showDetail) labelRows(node.title, node.keyword, labelSize) else listOf(node.keyword)
            rows.forEachIndexed { index, title ->
                caption(canvas, title, star.position.x, star.position.y + 15f + labelSize * (index + 1),
                    labelSize, tint, active)
            }
        }
        canvas.restore()
    }

    private fun soften(color: Int): Int {
        fun lift(channel: Int) = channel + (255 - channel) * 21 / 100
        return Color.rgb(lift(Color.red(color)), lift(Color.green(color)), lift(Color.blue(color)))
    }

    private fun labelSize(zoom: Float) =
        if (zoom < 1.5f) 26f else (14f * density / scale).coerceIn(12f, 26f)

    private fun labelRows(title: String, fallback: String, size: Float): List<String> {
        paint.typeface = titleFace
        paint.textSize = size
        var remaining = title
        val lines = mutableListOf<String>()
        val maxWidth = 85f
        repeat(3) { line ->
            if (remaining.isEmpty()) return lines
            if (paint.measureText(remaining) <= maxWidth) return lines + remaining
            val suffix = if (line == 2) "…" else ""
            var take = paint.breakText(remaining, true, maxWidth - paint.measureText(suffix), null)
            if (take in 1 until remaining.length && remaining[take - 1].isHighSurrogate()) take--
            if (take <= 0) return if (lines.isEmpty()) listOf(fallback) else lines
            lines.add(remaining.take(take) + suffix)
            remaining = remaining.drop(take).trimStart()
        }
        return lines
    }

    private fun line(canvas: Canvas, from: Star, to: Star, shared: Boolean, strength: Float = 1f) {
        paint.shader = LinearGradient(from.position.x, from.position.y, to.position.x, to.position.y,
            alpha(from.color, ((if (shared) 224 else 176) * strength).toInt()), alpha(to.color, ((if (shared) 196 else 140) * strength).toInt()),
            Shader.TileMode.CLAMP)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (shared) 3.6f else 2.6f
        paint.alpha = 255
        canvas.drawLine(from.position.x, from.position.y, to.position.x, to.position.y, paint)
        paint.shader = null
    }

    private fun caption(canvas: Canvas, title: String, x: Float, baseline: Float, size: Float, color: Int, bold: Boolean) {
        paint.typeface = if (bold) titleFace else normalFace
        paint.textSize = size
        paint.textAlign = Paint.Align.CENTER
        paint.color = alpha(0x090F21, 232)
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 4f
        canvas.drawText(title, x, baseline, paint)
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawText(title, x, baseline, paint)
    }

    private fun clampViewport() {
        val pad = 34f * density
        val gridWidth = worldWidth * scale
        val gridHeight = worldHeight * scale
        offsetX = if (gridWidth <= width) (width - gridWidth) / 2f
            else offsetX.coerceIn(width - gridWidth - pad, pad)
        offsetY = if (gridHeight <= height) (height - gridHeight) / 2f
            else offsetY.coerceIn(height - gridHeight - pad, pad)
    }

    private fun zoomAt(px: Float, py: Float, factor: Float) {
        val next = (scale * factor).coerceIn(baseScale, baseScale * 10f)
        val ratio = next / scale
        offsetX = px - (px - offsetX) * ratio
        offsetY = py - (py - offsetY) * ratio
        scale = next
        clampViewport()
        invalidate()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (hadMultiplePointers || pinch.isInProgress) return false
            offsetX -= distanceX
            offsetY -= distanceY
            clampViewport()
            invalidate()
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hadMultiplePointers) return false
            focus(hitStar(e)?.takeUnless { it == focusedId })
            performClick()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (hadMultiplePointers) return false
            doubleTapId = if (onToggle != null) hitStar(e) else null
            if (doubleTapId == null) {
                if (scale >= baseScale * 8f) fit() else zoomAt(e.x, e.y, 1.85f)
            }
            return true
        }
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val id = doubleTapId
                doubleTapId = null
                if (!hadMultiplePointers && id != null && id == hitStar(e)) {
                    focus(id)
                    onToggle?.invoke(id)
                    performClick()
                }
            } else if (e.actionMasked == MotionEvent.ACTION_CANCEL) doubleTapId = null
            return true
        }
    })

    private fun hitStar(e: MotionEvent): Int? {
            val worldX = (e.x - offsetX) / scale
            val worldY = (e.y - offsetY) / scale
            val hitRadius = maxOf(17f * density / scale, 16f)
            val zoom = scale / baseScale
            val font = labelSize(zoom)
            val nearest = visibleStars.asSequence().mapNotNull { star ->
                val x = worldX - star.position.x
                val y = worldY - star.position.y
                val dot = hypot(x, y)
                val node = dataById.getValue(star.id)
                val labelLines = if (zoom >= 2.35f) labelRows(node.title, node.keyword, font) else listOf(node.keyword)
                paint.typeface = titleFace
                paint.textSize = font
                val halfWidth = labelLines.maxOf { paint.measureText(it) } / 2f + 8f
                val labelHit = node.keyword.isNotBlank() && (!quietOverview || zoom>=1.65f || star.id==focusedId) && kotlin.math.abs(x) <= halfWidth && y in 14f..(20f + font * labelLines.size)
                val score = when {
                    dot <= 15f -> dot
                    labelHit -> 16f + kotlin.math.abs(x) * .1f
                    dot <= hitRadius -> 26f + dot
                    else -> return@mapNotNull null
                }
                star to score
            }.minByOrNull { it.second }?.first
            return nearest?.id
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            hadMultiplePointers = false
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.pointerCount > 1) hadMultiplePointers = true
        pinch.onTouchEvent(event)
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
