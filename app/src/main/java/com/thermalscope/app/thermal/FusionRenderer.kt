package com.thermalscope.app.thermal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/** 用热图画幅合成可见光和热图，只有两路重叠的区域参与混合。 */
internal class FusionRenderer {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        thermal: Bitmap,
        visible: Bitmap,
        alignment: FusionAlignment,
        thermalOpacity: Float,
        calibrating: Boolean = false
    ) {
        val full = RectF(0f, 0f, width, height)
        val visibleAspect = visible.width.toFloat() / visible.height
        val thermalAspect = thermal.width.toFloat() / thermal.height
        paint.alpha = 255
        if (calibrating) {
            val saved = canvas.save()
            canvas.clipRect(full)
            val reference = FusionAlignment().visibleBounds(visibleAspect, thermalAspect)
            canvas.drawBitmap(visible, null, reference.toRect(width, height), paint)
            paint.alpha = (thermalOpacity * 255).roundToInt()
            canvas.drawBitmap(thermal, null, alignment.thermalCalibrationBounds().toRect(width, height), paint)
            canvas.restoreToCount(saved)
            return
        }
        val visibleBounds = alignment.visibleBounds(visibleAspect, thermalAspect)
        val overlap = visibleBounds.overlap()
        canvas.drawBitmap(thermal, null, full, paint)
        if (overlap != null && thermalOpacity < 1f) {
            val saved = canvas.save()
            canvas.clipRect(overlap.left * width, overlap.top * height, overlap.right * width, overlap.bottom * height)
            canvas.drawBitmap(visible, null, visibleBounds.toRect(width, height), paint)
            paint.alpha = (thermalOpacity * 255).roundToInt()
            canvas.drawBitmap(thermal, null, full, paint)
            canvas.restoreToCount(saved)
        }
    }

    private fun FusionBounds.toRect(width: Float, height: Float) =
        RectF(left * width, top * height, right * width, bottom * height)
}
