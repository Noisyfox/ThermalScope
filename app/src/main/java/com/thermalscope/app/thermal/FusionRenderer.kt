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
        thermalOpacity: Float
    ) {
        val full = RectF(0f, 0f, width, height)
        val visibleBounds = alignment.visibleBounds(
            visible.width.toFloat() / visible.height,
            thermal.width.toFloat() / thermal.height
        )
        val overlap = visibleBounds.overlap()
        paint.alpha = 255
        canvas.drawBitmap(thermal, null, full, paint)
        if (overlap != null && thermalOpacity < 1f) {
            val saved = canvas.save()
            canvas.clipRect(overlap.left * width, overlap.top * height, overlap.right * width, overlap.bottom * height)
            val visibleRect = RectF(
                visibleBounds.left * width, visibleBounds.top * height,
                visibleBounds.right * width, visibleBounds.bottom * height
            )
            canvas.drawBitmap(visible, null, visibleRect, paint)
            paint.alpha = (thermalOpacity * 255).roundToInt()
            canvas.drawBitmap(thermal, null, full, paint)
            canvas.restoreToCount(saved)
        }
    }
}
