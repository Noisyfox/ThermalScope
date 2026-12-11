package com.thermalscope.app.thermal

import android.graphics.Bitmap
import kotlin.math.max

/**
 * 高速伪彩色热成像渲染引擎
 * 支持自动增益、手动锁温、等温线高亮、任意 90° 旋转与水平/垂直镜像
 */
object ThermalRenderer {

    fun render(
        rawTempsC: FloatArray,
        srcWidth: Int,
        srcHeight: Int,
        palette: ThermalPalette,
        enhancement: EnhancementConfig,
        transform: ImageTransform,
        fpaTempC: Float,
        shutterTempC: Float,
        frameIndex: Int
    ): RenderedThermalFrame {
        // 1. 应用几何变换 (旋转 + 镜像) 得到显示方向一致的温度矩阵
        val (outW, outH, temps) = applyTransform(rawTempsC, srcWidth, srcHeight, transform)
        val count = outW * outH

        // 2. 单次遍历统计全图 Min / Max / Avg / Center
        var minT = Float.POSITIVE_INFINITY
        var maxT = Float.NEGATIVE_INFINITY
        var minIdx = 0
        var maxIdx = 0
        var sumT = 0.0

        for (i in 0 until count) {
            val t = temps[i]
            sumT += t
            if (t < minT) {
                minT = t
                minIdx = i
            }
            if (t > maxT) {
                maxT = t
                maxIdx = i
            }
        }

        val centerIdx = (outH / 2) * outW + (outW / 2)
        val stats = ThermalFrameStats(
            minTempC = minT,
            maxTempC = maxT,
            avgTempC = (sumT / count).toFloat(),
            centerTempC = temps[centerIdx],
            maxNx = (maxIdx % outW).toFloat() / max(1, outW - 1),
            maxNy = (maxIdx / outW).toFloat() / max(1, outH - 1),
            minNx = (minIdx % outW).toFloat() / max(1, outW - 1),
            minNy = (minIdx / outW).toFloat() / max(1, outH - 1)
        )

        // 3. 确定映射温宽 (Auto vs Manual)
        val dispMin: Float
        val dispMax: Float
        if (enhancement.type == EnhancementType.MANUAL_SPAN) {
            dispMin = enhancement.manualMinC
            dispMax = max(enhancement.manualMaxC, enhancement.manualMinC + 0.5f)
        } else {
            dispMin = minT
            dispMax = max(maxT, minT + 0.5f)
        }
        val invSpan = 255.0f / (dispMax - dispMin)
        val lut = palette.lut
        val pixels = IntArray(count)

        val useIsotherm = enhancement.type == EnhancementType.ISOTHERM
        val isoLow = minOf(enhancement.isothermLowC, enhancement.isothermHighC)
        val isoHigh = maxOf(enhancement.isothermLowC, enhancement.isothermHighC)
        val isoColor = enhancement.isothermColor

        for (i in 0 until count) {
            val t = temps[i]
            if (useIsotherm && t in isoLow..isoHigh) {
                pixels[i] = isoColor
            } else {
                val idx = ((t - dispMin) * invSpan).toInt().coerceIn(0, 255)
                pixels[i] = lut[idx]
            }
        }

        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, outW, 0, 0, outW, outH)

        return RenderedThermalFrame(
            bitmap = bitmap,
            width = outW,
            height = outH,
            temperaturesC = temps,
            stats = stats,
            displayMinC = dispMin,
            displayMaxC = dispMax,
            fpaTempC = fpaTempC,
            shutterTempC = shutterTempC,
            frameIndex = frameIndex
        )
    }

    private fun applyTransform(
        src: FloatArray,
        w: Int,
        h: Int,
        t: ImageTransform
    ): Triple<Int, Int, FloatArray> {
        val rot = ((t.rotationDegrees % 360) + 360) % 360
        if (rot == 0 && !t.flipHorizontal && !t.flipVertical) {
            return Triple(w, h, src)
        }
        val swap = rot == 90 || rot == 270
        val outW = if (swap) h else w
        val outH = if (swap) w else h
        val dst = FloatArray(outW * outH)

        for (sy in 0 until h) {
            for (sx in 0 until w) {
                var x = if (t.flipHorizontal) (w - 1 - sx) else sx
                var y = if (t.flipVertical) (h - 1 - sy) else sy
                val dx: Int
                val dy: Int
                when (rot) {
                    90 -> {
                        dx = h - 1 - y
                        dy = x
                    }
                    180 -> {
                        dx = w - 1 - x
                        dy = h - 1 - y
                    }
                    270 -> {
                        dx = y
                        dy = w - 1 - x
                    }
                    else -> {
                        dx = x
                        dy = y
                    }
                }
                dst[dy * outW + dx] = src[sy * w + sx]
            }
        }
        return Triple(outW, outH, dst)
    }
}
