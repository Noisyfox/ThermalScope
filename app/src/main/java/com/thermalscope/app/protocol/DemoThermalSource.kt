package com.thermalscope.app.protocol

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * 内置高仿真热成像模拟源 (256x192 @ 25Hz)
 * 当手机未插入实体 OTG 摄像头时，可用于完整体验色板、ROI 测温、等温线、超温报警、拍照与相册功能。
 */
object DemoThermalSource {
    const val DEMO_WIDTH = 256
    const val DEMO_HEIGHT = 192

    fun streamFrames(): Flow<Pair<FloatArray, Int>> = flow {
        var frameIdx = 0
        val count = DEMO_WIDTH * DEMO_HEIGHT
        val temps = FloatArray(count)

        while (true) {
            val t = frameIdx * 0.06f
            // 模拟电路板/电机热场景：环境 24°C + 发热芯片(68°C) + 移动热点(46°C) + 低温散热片(17°C)
            val hotX1 = DEMO_WIDTH * 0.38f + sin(t * 0.6f) * 14f
            val hotY1 = DEMO_HEIGHT * 0.44f + cos(t * 0.45f) * 10f

            val hotX2 = DEMO_WIDTH * 0.68f + cos(t * 0.8f) * 20f
            val hotY2 = DEMO_HEIGHT * 0.56f + sin(t * 0.7f) * 16f

            val coldX = DEMO_WIDTH * 0.22f
            val coldY = DEMO_HEIGHT * 0.72f

            val hotspot1Peak = 66.5f + sin(t * 1.1f) * 3.2f
            val hotspot2Peak = 44.0f + cos(t * 0.9f) * 2.5f

            var idx = 0
            for (y in 0 until DEMO_HEIGHT) {
                val dy1 = y - hotY1
                val dy2 = y - hotY2
                val dyc = y - coldY
                val ambientGrad = 23.5f + (y.toFloat() / DEMO_HEIGHT) * 3.0f
                for (x in 0 until DEMO_WIDTH) {
                    val dx1 = x - hotX1
                    val dx2 = x - hotX2
                    val dxc = x - coldX

                    val g1 = exp(-((dx1 * dx1 + dy1 * dy1) / 480.0)).toFloat() * (hotspot1Peak - 24f)
                    val g2 = exp(-((dx2 * dx2 + dy2 * dy2) / 920.0)).toFloat() * (hotspot2Peak - 24f)
                    val gc = exp(-((dxc * dxc + dyc * dyc) / 650.0)).toFloat() * -7.5f

                    // 轻微的 PCB 走线/器件轮廓热纹路
                    val trace = if ((x in 80..180 && (y == 86 || y == 87 || y == 112 || y == 113))) 4.5f else 0f
                    val noise = (((x * 37 + y * 17 + frameIdx * 13) and 0x1F) - 16) * 0.015f

                    temps[idx++] = ambientGrad + g1 + g2 + gc + trace + noise
                }
            }

            emit(temps.copyOf() to frameIdx)
            frameIdx++
            delay(40) // 25 FPS
        }
    }
}
