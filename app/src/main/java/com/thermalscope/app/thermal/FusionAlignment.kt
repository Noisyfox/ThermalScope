package com.thermalscope.app.thermal

enum class FusionDistance { FAR, NEAR }

/** 可见光中心相对于热图中心的偏移，以热图的宽、高为单位。 */
data class FusionAlignment(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scale: Float = 1f
) {
    fun visibleBounds(visibleAspect: Float, thermalAspect: Float): FusionBounds {
        val width = maxOf(1f, visibleAspect / thermalAspect) * scale
        val height = maxOf(1f, thermalAspect / visibleAspect) * scale
        val centerX = 0.5f + offsetX
        val centerY = 0.5f + offsetY
        return FusionBounds(
            left = centerX - width / 2f,
            top = centerY - height / 2f,
            right = centerX + width / 2f,
            bottom = centerY + height / 2f
        )
    }

    fun thermalCalibrationBounds(): FusionBounds {
        val halfSize = 0.5f / scale
        val centerX = 0.5f - offsetX / scale
        val centerY = 0.5f - offsetY / scale
        return FusionBounds(centerX - halfSize, centerY - halfSize, centerX + halfSize, centerY + halfSize)
    }

    /** 校准界面拖动热图，保存其逆变换，以便后续渲染继续使用热图坐标。 */
    fun moveThermal(
        anchorX: Float,
        anchorY: Float,
        panX: Float,
        panY: Float,
        zoom: Float
    ): FusionAlignment {
        val nextScale = (scale / zoom).coerceIn(0.2f, 5f)
        return FusionAlignment(
            offsetX = offsetX + (scale - nextScale) * (anchorX - 0.5f) - nextScale * panX,
            offsetY = offsetY + (scale - nextScale) * (anchorY - 0.5f) - nextScale * panY,
            scale = nextScale
        )
    }
}

/** 矩形坐标采用热图的宽、高归一化，可超出热图边界。 */
data class FusionBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlap(): FusionBounds? {
        val intersection = FusionBounds(
            left = maxOf(0f, left),
            top = maxOf(0f, top),
            right = minOf(1f, right),
            bottom = minOf(1f, bottom)
        )
        return intersection.takeIf { it.left < it.right && it.top < it.bottom }
    }
}
