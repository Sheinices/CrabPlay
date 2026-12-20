package org.crabplay.diagnostics

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import org.crabplay.api.PlaybackCache

/** A separate stripe leaves Media3's playhead, focus and scrub gestures intact. */
internal class CacheStrip(private val bar: View) : Drawable() {
    private val density = bar.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff45e4c4.toInt() }
    private var cache: PlaybackCache? = null

    init {
        bar.overlay.add(this)
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            setBounds(0, 0, bar.width, bar.height)
        }
    }

    fun show(value: PlaybackCache?) {
        cache = value
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val data = cache ?: return
        if (data.fileLength <= 0 || data.ranges.isEmpty()) return
        // DefaultTimeBar reserves half its 16dp dragged scrubber at each end.
        val inset = 8f * density
        val left = bounds.left + bar.paddingLeft + inset
        val right = bounds.right - bar.paddingRight - inset
        if (right <= left) return
        val scale = (right - left) / data.fileLength
        val top = bounds.exactCenterY() + 4f * density
        for (range in data.ranges) {
            val x = left + range.start * scale
            val end = left + range.end * scale
            val width = maxOf(end - x, 2 * density)
            val start = minOf(x, right - width)
            canvas.drawRect(start, top, start + width, top + 2.5f * density, paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
