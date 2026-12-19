package dev.lackluster.mihelper.app.screen.systemui.icon.detail.component

import android.graphics.Canvas
import dev.lackluster.mihelper.data.Constants
import kotlin.math.roundToInt

/** Pixel geometry for the preview, including the transparent padding of the SystemUI bitmap. */
internal class SignalPreviewLayout(
    contentWidth: Float,
    widthDp: Float,
    paddingStart: Float,
    paddingEnd: Float,
    private val density: Float,
    isRtl: Boolean,
    private val standalone: Boolean = false,
) {
    private val fixed = widthDp > 0f
    private val slot = if (fixed) {
        (widthDp.coerceAtMost(Constants.MAX_SIGNAL_WIDTH_DP) * density).roundToInt().coerceAtLeast(1).toFloat()
    } else contentWidth

    private fun paddingPx(dp: Float): Float {
        val px = dp * density
        return if (standalone && !fixed) px else px.roundToInt().toFloat()
    }

    private val left = paddingPx(if (isRtl) paddingEnd else paddingStart)
    private val right = paddingPx(if (isRtl) paddingStart else paddingEnd)
    val width = (slot + left + right).toInt()
    val contentX = left + (slot - contentWidth) / 2f

    val clipLeft = if (fixed) left else 0f
    val clipRight = if (fixed) left + slot else width.toFloat()

    fun clip(canvas: Canvas, height: Float) {
        canvas.clipRect(clipLeft, 0f, clipRight, height)
    }
}
