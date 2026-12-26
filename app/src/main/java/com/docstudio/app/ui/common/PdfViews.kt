package com.docstudio.app.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.graphics.withTranslation
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** A list that can be zoomed with two fingers or a double tap and then dragged in every direction. */
class ZoomRecyclerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : RecyclerView(context, attrs) {
    var zoom = 1f
        private set
    private var offsetX = 0f
    private var offsetY = 0f

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomTo(if (zoom > 1f) 1f else DOUBLE_TAP_ZOOM, e.x, e.y)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (zoom > 1f && !pinch.isInProgress) pan(distanceX, distanceY)
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (zoom > 1f) fling(0, (-velocityY / zoom).roundToInt())
            return true
        }
    })

    private fun zoomTo(target: Float, focusX: Float, focusY: Float) {
        val next = target.coerceIn(1f, MAX_ZOOM)
        offsetX = focusX - (focusX - offsetX) * next / zoom
        offsetY = focusY - (focusY - offsetY) * next / zoom
        zoom = next
        limitOffsets()
        invalidate()
    }

    private fun pan(distanceX: Float, distanceY: Float) {
        offsetX -= distanceX
        val wanted = offsetY - distanceY
        offsetY = wanted
        limitOffsets()
        // Past the edge of the zoomed screen the list itself moves.
        val rest = (offsetY - wanted) / zoom
        if (rest != 0f) scrollBy(0, rest.roundToInt())
        invalidate()
    }

    private fun limitOffsets() {
        offsetX = offsetX.coerceIn(width * (1 - zoom), 0f)
        offsetY = offsetY.coerceIn(height * (1 - zoom), 0f)
    }

    override fun dispatchDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(zoom, zoom)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = zoom > 1f || e.pointerCount > 1 || super.onInterceptTouchEvent(e)

    @SuppressLint("ClickableViewAccessibility") // Pages are not clickable; TalkBack scrolls the list itself.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val zoomed = zoom > 1f
        pinch.onTouchEvent(e)
        gestures.onTouchEvent(e)
        if (zoomed || pinch.isInProgress) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) stopScroll()
            return true
        }
        return super.onTouchEvent(e)
    }

    private companion object {
        const val MAX_ZOOM = 5f
        const val DOUBLE_TAP_ZOOM = 2.5f
    }
}

/** A white area to draw a signature on with a finger or pen. */
class SignaturePadView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val path = Path()
    private var lastX = 0f
    private var lastY = 0f
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(16, 24, 64)
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    val isBlank: Boolean get() = path.isEmpty

    fun clear() {
        path.reset()
        invalidate()
    }

    /** The drawing without the empty space around it, on a transparent background. */
    fun toBitmap(): Bitmap? {
        if (isBlank) return null
        val bounds = RectF()
        @Suppress("DEPRECATION")
        path.computeBounds(bounds, true)
        bounds.inset(-ink.strokeWidth, -ink.strokeWidth)
        val bitmap = Bitmap.createBitmap(
            bounds.width().roundToInt().coerceAtLeast(1), bounds.height().roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
        )
        Canvas(bitmap).withTranslation(-bounds.left, -bounds.top) { drawPath(path, ink) }
        return bitmap
    }

    override fun onDraw(canvas: Canvas) = canvas.drawPath(path, ink)

    @SuppressLint("ClickableViewAccessibility") // Drawing has no click equivalent.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                path.moveTo(event.x, event.y)
                path.lineTo(event.x + 0.1f, event.y) // so a dot is visible
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.historySize) curveTo(event.getHistoricalX(i), event.getHistoricalY(i))
                curveTo(event.x, event.y)
            }
            MotionEvent.ACTION_UP -> path.lineTo(event.x, event.y)
            else -> return true
        }
        lastX = event.x
        lastY = event.y
        invalidate()
        return true
    }

    private fun curveTo(x: Float, y: Float) {
        path.quadTo(lastX, lastY, (lastX + x) / 2, (lastY + y) / 2)
        lastX = x
        lastY = y
    }
}

/** Shows a page with a signature on it that can be dragged and resized. */
class SignaturePlacementView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.BLUE)
        strokeWidth = 1.5f * density
    }
    private var page: Bitmap? = null
    private var signature: Bitmap? = null
    private val area = RectF()
    private var resizing = false
    private var dragging = false
    private var lastX = 0f
    private var lastY = 0f

    /** Called with the signature's place in fractions of the page. */
    var onAreaChanged: (RectF) -> Unit = {}

    fun show(page: Bitmap?, signature: Bitmap?, area: RectF) {
        this.page = page
        this.signature = signature
        this.area.set(area)
        invalidate()
    }

    private fun pageRect(): RectF {
        val bitmap = page ?: return RectF()
        val space = 12 * density
        val scale = min((width - 2 * space) / bitmap.width, (height - 2 * space) / bitmap.height).coerceAtLeast(0.01f)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun signatureRect(on: RectF) = RectF(
        on.left + area.left * on.width(), on.top + area.top * on.height(),
        on.left + area.right * on.width(), on.top + area.bottom * on.height()
    )

    override fun onDraw(canvas: Canvas) {
        val bitmap = page ?: return
        val on = pageRect()
        canvas.drawBitmap(bitmap, null, on, picture)
        val sign = signature ?: return
        val rect = signatureRect(on)
        canvas.drawBitmap(sign, null, rect, picture)
        accent.style = Paint.Style.STROKE
        canvas.drawRect(rect, accent)
        accent.style = Paint.Style.FILL
        canvas.drawCircle(rect.right, rect.bottom, 9 * density, accent)
    }

    @SuppressLint("ClickableViewAccessibility") // Dragging has no click equivalent.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val sign = signature ?: return false
        val on = pageRect()
        val rect = signatureRect(on)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resizing = hypot(event.x - rect.right, event.y - rect.bottom) < 32 * density
                val touch = 16 * density
                dragging = !resizing && event.x in rect.left - touch..rect.right + touch && event.y in rect.top - touch..rect.bottom + touch
                if (!resizing && !dragging) return false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.x - lastX) / on.width()
                val dy = (event.y - lastY) / on.height()
                if (resizing) {
                    // Height follows width, so the signature is never stretched.
                    val ratio = sign.height.toFloat() / sign.width * on.width() / on.height()
                    val widest = min(1 - area.left, (1 - area.top) / ratio)
                    val newWidth = (area.width() + dx).coerceIn(min(MIN_WIDTH, widest), widest)
                    area.right = area.left + newWidth
                    area.bottom = area.top + newWidth * ratio
                } else if (dragging) {
                    area.offsetTo(
                        (area.left + dx).coerceIn(0f, (1 - area.width()).coerceAtLeast(0f)),
                        (area.top + dy).coerceIn(0f, (1 - area.height()).coerceAtLeast(0f))
                    )
                }
                onAreaChanged(RectF(area))
                invalidate()
            }
        }
        lastX = event.x
        lastY = event.y
        return true
    }

    private companion object {
        const val MIN_WIDTH = 0.08f
    }
}
