package com.thermalscope.app.thermal

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ROI 测温计算引擎：支持点 (Spot)、线段 (Bresenham Line) 与矩形区域 (Rect)
 */
object RoiCalculator {

    fun measureAll(
        shapes: List<RoiShape>,
        temps: FloatArray,
        width: Int,
        height: Int
    ): List<RoiMeasurement> {
        if (shapes.isEmpty() || temps.size < width * height) return emptyList()
        return shapes.map { measureOne(it, temps, width, height) }
    }

    fun measureOne(
        shape: RoiShape,
        temps: FloatArray,
        width: Int,
        height: Int
    ): RoiMeasurement {
        return when (shape) {
            is RoiShape.Spot -> measureSpot(shape, temps, width, height)
            is RoiShape.Line -> measureLine(shape, temps, width, height)
            is RoiShape.Rect -> measureRect(shape, temps, width, height)
        }
    }

    private fun measureSpot(
        spot: RoiShape.Spot,
        temps: FloatArray,
        width: Int,
        height: Int
    ): RoiMeasurement {
        val px = (spot.nx * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val py = (spot.ny * (height - 1)).roundToInt().coerceIn(0, height - 1)
        val t = temps[py * width + px]
        return RoiMeasurement(
            shape = spot,
            maxTempC = t,
            minTempC = t,
            avgTempC = t,
            maxNx = spot.nx,
            maxNy = spot.ny,
            minNx = spot.nx,
            minNy = spot.ny
        )
    }

    private fun measureLine(
        line: RoiShape.Line,
        temps: FloatArray,
        width: Int,
        height: Int
    ): RoiMeasurement {
        var x0 = (line.nx1 * (width - 1)).roundToInt().coerceIn(0, width - 1)
        var y0 = (line.ny1 * (height - 1)).roundToInt().coerceIn(0, height - 1)
        val x1 = (line.nx2 * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val y1 = (line.ny2 * (height - 1)).roundToInt().coerceIn(0, height - 1)

        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy

        var minT = Float.POSITIVE_INFINITY
        var maxT = Float.NEGATIVE_INFINITY
        var minX = x0; var minY = y0
        var maxX = x0; var maxY = y0
        var sum = 0.0
        var count = 0

        while (true) {
            val t = temps[y0 * width + x0]
            sum += t
            count++
            if (t < minT) { minT = t; minX = x0; minY = y0 }
            if (t > maxT) { maxT = t; maxX = x0; maxY = y0 }
            if (x0 == x1 && y0 == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x0 += sx }
            if (e2 <= dx) { err += dx; y0 += sy }
        }

        return RoiMeasurement(
            shape = line,
            maxTempC = maxT,
            minTempC = minT,
            avgTempC = (sum / max(1, count)).toFloat(),
            maxNx = maxX.toFloat() / max(1, width - 1),
            maxNy = maxY.toFloat() / max(1, height - 1),
            minNx = minX.toFloat() / max(1, width - 1),
            minNy = minY.toFloat() / max(1, height - 1)
        )
    }

    private fun measureRect(
        rect: RoiShape.Rect,
        temps: FloatArray,
        width: Int,
        height: Int
    ): RoiMeasurement {
        val xStart = (min(rect.left, rect.right) * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val xEnd = (max(rect.left, rect.right) * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val yStart = (min(rect.top, rect.bottom) * (height - 1)).roundToInt().coerceIn(0, height - 1)
        val yEnd = (max(rect.top, rect.bottom) * (height - 1)).roundToInt().coerceIn(0, height - 1)

        var minT = Float.POSITIVE_INFINITY
        var maxT = Float.NEGATIVE_INFINITY
        var minX = xStart; var minY = yStart
        var maxX = xStart; var maxY = yStart
        var sum = 0.0
        var count = 0

        for (y in yStart..yEnd) {
            val row = y * width
            for (x in xStart..xEnd) {
                val t = temps[row + x]
                sum += t
                count++
                if (t < minT) { minT = t; minX = x; minY = y }
                if (t > maxT) { maxT = t; maxX = x; maxY = y }
            }
        }

        return RoiMeasurement(
            shape = rect,
            maxTempC = maxT,
            minTempC = minT,
            avgTempC = (sum / max(1, count)).toFloat(),
            maxNx = maxX.toFloat() / max(1, width - 1),
            maxNy = maxY.toFloat() / max(1, height - 1),
            minNx = minX.toFloat() / max(1, width - 1),
            minNy = minY.toFloat() / max(1, height - 1)
        )
    }
}
