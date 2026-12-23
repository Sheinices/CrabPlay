package org.crabplay.player

import android.content.Context
import android.view.SurfaceView
import android.view.ViewGroup
import kotlin.math.roundToInt

internal data class VideoBounds(
    val width: Int,
    val height: Int,
)

/**
 * Computes exact centered SurfaceView dimensions for every [VideoScaleMode], including
 * overscan crop/zoom dimensions larger than the viewport so SurfaceFlinger removes both
 * native anamorphic/2.39:1 bars and hardcoded black bars baked into 16:9 Blu-ray frames.
 */
internal fun computeVideoBounds(
    parentWidth: Int,
    parentHeight: Int,
    videoAspectRatio: Float,
    mode: VideoScaleMode,
): VideoBounds {
    if (parentWidth <= 0 || parentHeight <= 0) return VideoBounds(0, 0)
    val safeVideoRatio = if (videoAspectRatio.isFinite() && videoAspectRatio > 0.1f) {
        videoAspectRatio
    } else {
        16f / 9f
    }
    val parentRatio = parentWidth.toFloat() / parentHeight.toFloat()

    fun fitRatio(ratio: Float): VideoBounds {
        return if (ratio > parentRatio) {
            VideoBounds(parentWidth, (parentWidth / ratio).roundToInt().coerceAtLeast(1))
        } else {
            VideoBounds((parentHeight * ratio).roundToInt().coerceAtLeast(1), parentHeight)
        }
    }

    return when (mode) {
        VideoScaleMode.FIT -> fitRatio(safeVideoRatio)
        VideoScaleMode.FILL -> {
            if (safeVideoRatio > parentRatio) {
                VideoBounds((parentHeight * safeVideoRatio).roundToInt().coerceAtLeast(parentWidth), parentHeight)
            } else {
                VideoBounds(parentWidth, (parentWidth / safeVideoRatio).roundToInt().coerceAtLeast(parentHeight))
            }
        }
        VideoScaleMode.ZOOM_21_9 -> {
            // 2.39 / 1.78 ≈ 1.34× uniform zoom removes hardcoded 2.35:1/2.39:1 Blu-ray letterbox bars on 16:9 TVs.
            val base = fitRatio(safeVideoRatio)
            val zoom = if (safeVideoRatio > parentRatio * 1.05f) {
                // Already non-16:9 wide stream: scale to fill height.
                parentHeight.toFloat() / base.height.toFloat()
            } else {
                1.335f
            }
            VideoBounds(
                (base.width * zoom).roundToInt().coerceAtLeast(parentWidth),
                (base.height * zoom).roundToInt().coerceAtLeast(parentHeight),
            )
        }
        VideoScaleMode.ZOOM_115 -> {
            val base = fitRatio(safeVideoRatio)
            VideoBounds(
                (base.width * 1.15f).roundToInt().coerceAtLeast(1),
                (base.height * 1.15f).roundToInt().coerceAtLeast(1),
            )
        }
        VideoScaleMode.STRETCH -> VideoBounds(parentWidth, parentHeight)
        VideoScaleMode.RATIO_16_9 -> fitRatio(16f / 9f)
        VideoScaleMode.RATIO_4_3 -> fitRatio(4f / 3f)
    }
}

/**
 * Custom full-screen container that explicitly measures and lays out its [SurfaceView]
 * at exact (possibly larger-than-screen) centered dimensions so hardware HWC/SurfaceFlinger
 * performs crisp scaling and letterbox cropping without FrameLayout clamping.
 */
internal class VideoSurfaceContainer(context: Context) : ViewGroup(context) {
    val surfaceView = SurfaceView(context)

    private var videoAspectRatio = 16f / 9f
    private var scaleMode = VideoScaleMode.FIT

    init {
        clipChildren = true
        clipToPadding = false
        setBackgroundColor(android.graphics.Color.BLACK)
        addView(surfaceView)
    }

    fun setVideoAspectRatio(ratio: Float) {
        if (!ratio.isFinite() || ratio <= 0.1f) return
        if (kotlin.math.abs(videoAspectRatio - ratio) > 0.002f) {
            videoAspectRatio = ratio
            requestLayout()
        }
    }

    fun setScaleMode(mode: VideoScaleMode) {
        if (scaleMode != mode) {
            scaleMode = mode
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val bounds = computeVideoBounds(w, h, videoAspectRatio, scaleMode)
        surfaceView.measure(
            MeasureSpec.makeMeasureSpec(bounds.width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(bounds.height, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val bounds = computeVideoBounds(w, h, videoAspectRatio, scaleMode)
        val left = (w - bounds.width) / 2
        val top = (h - bounds.height) / 2
        surfaceView.layout(left, top, left + bounds.width, top + bounds.height)
    }
}
