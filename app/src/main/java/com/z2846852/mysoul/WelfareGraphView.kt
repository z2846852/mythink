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
    private val onNodeClick: (Int) -> Unit
) : View(context) {
    data class Node(val id: Int, val title: String, val category: String, val selected: Boolean, val hasNote: Boolean, val keyword: String)
    private data class Star(val id: Int, val position: PointF, val color: Int, val group: Int)
    private data class Cluster(val name: String, val center: PointF, val color: Int, val members: List<Star>, val glow: RadialGradient)
    private data class Spark(val x: Float, val y: Float, val radius: Float, val alpha: Int)

    private val density = resources.displayMetrics.density
    private val worldWidth = 1000f
    private val worldHeight = 1360f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titleFace = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val normalFace = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val palette = listOf("#7AEBD4", "#72B8FF", "#AEA0FF", "#EA96EF", "#FF9CB5", "#FDB78A", "#F9DA7F", "#AFF0A0", "#77E1FF", "#98A8FF").map { Color.parseColor(it) }
    private var dataById = nodes.associateBy { it.id }
    private val clusters = place(catalog)
    private val starsById = clusters.flatMap { it.members }.associateBy { it.id }
    private var visibleStars = starsById.values.filter { it.id in dataById }
    private var visibleClusters = clusters.filter { cluster -> cluster.members.any { it.id in dataById } }
    private var localEdges = visibleClusters.flatMap { group -> spanningEdges(group.members.filter { it.id in dataById }) }
    private var scale = 1f
    private var baseScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var hadMultiplePointers = false
    private var focusNode: Int? = null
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
        contentDescription = "福利星图，双指缩放，拖动平移。需要使用读屏逐项勾选时，请切到列表。"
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
            localEdges = visibleClusters.flatMap { group -> spanningEdges(group.members.filter { it.id in next }) }
            if (focusNode?.let { it !in next } == true) focusNode = null
        }
        invalidate()
    }

    private fun place(nodes: List<Node>): List<Cluster> {
        return nodes.sortedBy { it.id }.groupBy { it.category }.entries.mapIndexed { index, (category, items) ->
            // Label-first layout: five columns in each constellation, with room for every keyword.
            val column = index % 2
            val row = index / 2
            val x = 250f + column * 500f
            val y = 143f + row * 267f
            val center = PointF(x, y)
            val color = palette[index % palette.size]
            val members = items.mapIndexed { i, node ->
                val lane = i / 5
                val slot = i % 5
                val dx = (slot - 2) * 94f + if (lane == 0) -6f else 6f
                val dy = (lane - .5f) * 92f + ((slot + index) % 3 - 1) * 6f
                Star(node.id, PointF(center.x + dx, center.y + dy), color, index)
            }
            val glow = RadialGradient(x, y, 175f, intArrayOf(
                alpha(color, 44), alpha(color, 20), alpha(color, 0)
            ), null, Shader.TileMode.CLAMP)
            Cluster(category, center, color, members, glow)
        }
    }

    // Keep each group connected without turning all 100 stars into a hairball.
    private fun spanningEdges(members: List<Star>): List<Pair<Star, Star>> {
        if (members.isEmpty()) return emptyList()
        val rest = members.drop(1).toMutableList()
        val connected = mutableListOf(members.first())
        val edges = mutableListOf<Pair<Star, Star>>()
        while (rest.isNotEmpty()) {
            var bestDistance = Float.MAX_VALUE
            var bestIndex = 0
            var bestFrom = connected.first()
            connected.forEach { from ->
                rest.forEachIndexed { index, to ->
                    val dx = from.position.x - to.position.x
                    val dy = from.position.y - to.position.y
                    val squared = dx * dx + dy * dy
                    if (squared < bestDistance) {
                        bestDistance = squared
                        bestIndex = index
                        bestFrom = from
                    }
                }
            }
            val target = rest.removeAt(bestIndex)
            edges.add(bestFrom to target)
            connected.add(target)
        }
        return edges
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
        bridges.forEach { (a, b) ->
            if (a !in dataById || b !in dataById) return@forEach
            val from = starsById[a] ?: return@forEach
            val to = starsById[b] ?: return@forEach
            line(canvas, from, to, shared = true)
        }
        localEdges.forEach { (from, to) -> line(canvas, from, to, shared = false) }
        visibleStars.forEach { star ->
            val node = dataById[star.id] ?: return@forEach
            val p = star.position
            val highlighted = node.selected || star.id == focusNode
            val r = if (highlighted) 11.5f else 7.5f + (star.id % 3)
            if (highlighted) {
                circle(canvas, p.x, p.y, r + 13f, alpha(star.color, 32))
                circle(canvas, p.x, p.y, r + 6f, alpha(star.color, 172), 2f)
            }
            circle(canvas, p.x, p.y, r, alpha(star.color, if (highlighted) 255 else 222))
            circle(canvas, p.x - 2f, p.y - 2f, r * 0.32f, alpha(Color.WHITE, 194))
            if (node.hasNote) {
                circle(canvas, p.x + r + 6f, p.y - r - 5f, 4.2f, Color.rgb(255, 215, 141))
            }
        }
        val zoom = scale / baseScale
        visibleClusters.forEach { cluster ->
            caption(canvas, cluster.name, cluster.center.x, cluster.center.y - 91f, 28f, cluster.color, true)
        }
        val labelSize = if (zoom < 1.5f) 25f else (14f * density / scale).coerceIn(14f, 27f)
        visibleStars.forEach { star ->
            val node = dataById[star.id] ?: return@forEach
            val active = node.selected || star.id == focusNode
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

    private fun labelRows(title: String, fallback: String, size: Float): List<String> {
        paint.typeface = normalFace
        paint.textSize = size
        val maxWidth = 87f
        if (paint.measureText(title) <= maxWidth) return listOf(title)
        val split = paint.breakText(title, true, maxWidth, null)
        if (split !in 1 until title.length) return listOf(fallback)
        val last = title.substring(split)
        return if (paint.measureText(last) <= maxWidth) listOf(title.substring(0, split), last)
            else listOf(fallback)
    }

    private fun line(canvas: Canvas, from: Star, to: Star, shared: Boolean) {
        val active = focusNode == from.id || focusNode == to.id
        paint.color = alpha(from.color, if (active) 205 else if (shared) 24 else 78)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (active) 3.5f else if (shared) 1.8f else 2.5f
        canvas.drawLine(from.position.x, from.position.y, to.position.x, to.position.y, paint)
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
            val nearest = visibleStars.minByOrNull { star ->
                hypot(star.position.x * scale + offsetX - e.x, star.position.y * scale + offsetY - e.y)
            } ?: return false
            val distance = hypot(nearest.position.x * scale + offsetX - e.x, nearest.position.y * scale + offsetY - e.y)
            if (distance > maxOf(19f * density, 14f * scale)) return false
            focusNode = nearest.id
            invalidate()
            performClick()
            onNodeClick(nearest.id)
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale >= baseScale * 8f) fit() else zoomAt(e.x, e.y, 1.85f)
            return true
        }
    })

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
