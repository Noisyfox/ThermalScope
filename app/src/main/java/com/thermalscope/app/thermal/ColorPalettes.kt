package com.thermalscope.app.thermal

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * 完整还原巨哥 MAG-Mx 原 App 的全部 13 种专业伪彩色板 (MagDevice.ColorPalette 0..12)
 */
enum class ThermalPalette(val id: Int, val displayName: String, private val stops: List<Pair<Float, Int>>) {
    GRAY_WHITE_HOT(
        0, "白热",
        listOf(0f to 0xFF000000.toInt(), 1f to 0xFFFFFFFF.toInt())
    ),
    GRAY_BLACK_HOT(
        1, "黑热",
        listOf(0f to 0xFFFFFFFF.toInt(), 1f to 0xFF000000.toInt())
    ),
    IRON_BOW(
        2, "铁红",
        listOf(
            0.00f to 0xFF00000A.toInt(),
            0.20f to 0xFF28006E.toInt(),
            0.40f to 0xFF7D007E.toInt(),
            0.60f to 0xFFCE2C2C.toInt(),
            0.80f to 0xFFF79C00.toInt(),
            0.93f to 0xFFFFF066.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    RAINBOW(
        3, "彩虹",
        listOf(
            0.00f to 0xFF000050.toInt(),
            0.20f to 0xFF0028FF.toInt(),
            0.40f to 0xFF00D8FF.toInt(),
            0.60f to 0xFF20E040.toInt(),
            0.80f to 0xFFFFE600.toInt(),
            0.95f to 0xFFFF2000.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    GLOW_BOW(
        4, "辉虹",
        listOf(
            0.00f to 0xFF000000.toInt(),
            0.25f to 0xFF1A0078.toInt(),
            0.45f to 0xFF0088C8.toInt(),
            0.65f to 0xFF40D850.toInt(),
            0.82f to 0xFFFFA000.toInt(),
            0.94f to 0xFFFF2828.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    AUTUMN(
        5, "秋色",
        listOf(
            0.00f to 0xFF140804.toInt(),
            0.35f to 0xFF8E1800.toInt(),
            0.70f to 0xFFE86E00.toInt(),
            1.00f to 0xFFFFFF38.toInt()
        )
    ),
    WINTER(
        6, "冬色",
        listOf(
            0.00f to 0xFF000040.toInt(),
            0.35f to 0xFF0038C8.toInt(),
            0.70f to 0xFF00B4D8.toInt(),
            1.00f to 0xFFC8FFFA.toInt()
        )
    ),
    HOT_METAL(
        7, "熔岩",
        listOf(
            0.00f to 0xFF000000.toInt(),
            0.33f to 0xFF9C0000.toInt(),
            0.66f to 0xFFFF7A00.toInt(),
            0.90f to 0xFFFFFF40.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    JET(
        8, "Jet",
        listOf(
            0.00f to 0xFF00007F.toInt(),
            0.15f to 0xFF0000FF.toInt(),
            0.38f to 0xFF00FFFF.toInt(),
            0.62f to 0xFFFFFF00.toInt(),
            0.85f to 0xFFFF0000.toInt(),
            1.00f to 0xFF7F0000.toInt()
        )
    ),
    RED_SATURATION(
        9, "红热",
        listOf(
            0.00f to 0xFF0A0A0A.toInt(),
            0.55f to 0xFF5A5A5A.toInt(),
            0.78f to 0xFFA8A8A8.toInt(),
            0.86f to 0xFFFF3000.toInt(),
            1.00f to 0xFFFFFF60.toInt()
        )
    ),
    HIGH_CONTRAST(
        10, "高对比",
        listOf(
            0.00f to 0xFF000000.toInt(),
            0.18f to 0xFF0022AA.toInt(),
            0.36f to 0xFF00CCFF.toInt(),
            0.52f to 0xFF00FF44.toInt(),
            0.70f to 0xFFFFFF00.toInt(),
            0.86f to 0xFFFF1100.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    IRON_BOW_2(
        11, "铁红2",
        listOf(
            0.00f to 0xFF000018.toInt(),
            0.25f to 0xFF1E1488.toInt(),
            0.50f to 0xFF9E1878.toInt(),
            0.75f to 0xFFEA5B1C.toInt(),
            0.92f to 0xFFFFDB2A.toInt(),
            1.00f to 0xFFFFFFFF.toInt()
        )
    ),
    BLUE_TO_RED(
        12, "蓝红",
        listOf(
            0.00f to 0xFF001880.toInt(),
            0.28f to 0xFF0078FF.toInt(),
            0.50f to 0xFFE6E6E6.toInt(),
            0.72f to 0xFFFF6800.toInt(),
            1.00f to 0xFFB00000.toInt()
        )
    );

    /**
     * 预计算的 256 级 ARGB 查找表，供 60fps 零分配渲染使用
     */
    val lut: IntArray by lazy { buildLut(stops) }

    /**
     * 生成预览色条 Bitmap (横向或纵向)
     */
    fun createColorBarBitmap(width: Int, height: Int, vertical: Boolean = true): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        if (vertical) {
            for (y in 0 until height) {
                val idx = ((1f - y.toFloat() / (height - 1).coerceAtLeast(1)) * 255f).roundToInt().coerceIn(0, 255)
                val color = lut[idx]
                val rowStart = y * width
                for (x in 0 until width) {
                    pixels[rowStart + x] = color
                }
            }
        } else {
            for (x in 0 until width) {
                val idx = ((x.toFloat() / (width - 1).coerceAtLeast(1)) * 255f).roundToInt().coerceIn(0, 255)
                val color = lut[idx]
                for (y in 0 until height) {
                    pixels[y * width + x] = color
                }
            }
        }
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp
    }

    companion object {
        private fun buildLut(stops: List<Pair<Float, Int>>): IntArray {
            val table = IntArray(256)
            for (i in 0..255) {
                val t = i / 255f
                var seg = 0
                while (seg < stops.size - 2 && t > stops[seg + 1].first) {
                    seg++
                }
                val (t0, c0) = stops[seg]
                val (t1, c1) = stops[seg + 1]
                val local = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0f, 1f) else 0f
                val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * local).roundToInt()
                val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * local).roundToInt()
                val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * local).roundToInt()
                table[i] = Color.rgb(r, g, b)
            }
            return table
        }
    }
}
