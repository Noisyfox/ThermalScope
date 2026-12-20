package com.thermalscope.app.thermal

import android.graphics.Bitmap
import android.net.Uri

enum class TemperatureUnit(val symbol: String, val label: String) {
    CELSIUS("℃", "摄氏度 (℃)"),
    FAHRENHEIT("℉", "华氏度 (℉)"),
    KELVIN("K", "开尔文 (K)")
}

/**
 * 原 App 内置的常见材质发射率预设
 */
data class EmissivityPreset(val name: String, val emissivity: Float)

val DEFAULT_EMISSIVITY_PRESETS = listOf(
    EmissivityPreset("理想黑体", 1.00f),
    EmissivityPreset("人体皮肤", 0.98f),
    EmissivityPreset("水 / 冰", 0.96f),
    EmissivityPreset("无光黑漆", 0.97f),
    EmissivityPreset("混凝土", 0.95f),
    EmissivityPreset("陶瓷 / 玻璃", 0.92f),
    EmissivityPreset("粘土 / 冻土", 0.93f),
    EmissivityPreset("PCB 阻焊层", 0.90f),
    EmissivityPreset("氧化铝 / 金属漆", 0.80f),
    EmissivityPreset("抛光金属 (低)", 0.20f)
)

/**
 * 辐射测温修正参数 (对应 CoreSDK CorrectionPara)
 */
data class CorrectionParams(
    val emissivity: Float = 0.95f,
    val ambientTempC: Float = 25.0f,
    val distanceMeters: Float = 1.0f,
    val taoAtm: Float = 1.0f,
    val taoFilter: Float = 1.0f
)

enum class EnhancementType(val label: String) {
    AUTO("自动增益"),
    MANUAL_SPAN("手动锁温"),
    ISOTHERM("等温线")
}

data class EnhancementConfig(
    val type: EnhancementType = EnhancementType.AUTO,
    val manualMinC: Float = 15.0f,
    val manualMaxC: Float = 60.0f,
    val isothermLowC: Float = 38.0f,
    val isothermHighC: Float = 55.0f,
    val isothermColor: Int = 0xFF00FF88.toInt()
)

data class AlarmConfig(
    val enabled: Boolean = false,
    val highThresholdC: Float = 60.0f,
    val lowThresholdC: Float = 10.0f,
    val vibrateOnAlarm: Boolean = true
)

data class ImageTransform(
    val rotationDegrees: Int = 0, // 0, 90, 180, 270
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false
) {
    /**
     * 归约冗余几何变换：同时水平+垂直镜像等价于旋转 180°，
     * 避免 rot=180 + flipH + flipV 这类等效于 0° 的恒等组合白白拷贝整帧 Bitmap/温度矩阵。
     */
    fun normalized(): ImageTransform {
        val baseRot = ((rotationDegrees % 360) + 360) % 360
        return if (flipHorizontal && flipVertical) {
            ImageTransform(
                rotationDegrees = (baseRot + 180) % 360,
                flipHorizontal = false,
                flipVertical = false
            )
        } else {
            ImageTransform(
                rotationDegrees = baseRot,
                flipHorizontal = flipHorizontal,
                flipVertical = flipVertical
            )
        }
    }

    val isIdentity: Boolean
        get() {
            val n = normalized()
            return n.rotationDegrees == 0 && !n.flipHorizontal && !n.flipVertical
        }
}

enum class RoiToolMode(val label: String) {
    NONE("浏览"),
    SPOT("点测温"),
    LINE("线测温"),
    RECT("框测温")
}

sealed interface RoiShape {
    val id: String
    val label: String

    data class Spot(
        override val id: String,
        override val label: String,
        val nx: Float, // 归一化坐标 0..1
        val ny: Float
    ) : RoiShape

    data class Line(
        override val id: String,
        override val label: String,
        val nx1: Float,
        val ny1: Float,
        val nx2: Float,
        val ny2: Float
    ) : RoiShape

    data class Rect(
        override val id: String,
        override val label: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) : RoiShape
}

data class RoiMeasurement(
    val shape: RoiShape,
    val maxTempC: Float,
    val minTempC: Float,
    val avgTempC: Float,
    val maxNx: Float,
    val maxNy: Float,
    val minNx: Float,
    val minNy: Float
)

data class ThermalFrameStats(
    val minTempC: Float,
    val maxTempC: Float,
    val avgTempC: Float,
    val centerTempC: Float,
    val maxNx: Float,
    val maxNy: Float,
    val minNx: Float,
    val minNy: Float
)

data class RenderedThermalFrame(
    val bitmap: Bitmap,
    val width: Int,
    val height: Int,
    val temperaturesC: FloatArray,
    val stats: ThermalFrameStats,
    val displayMinC: Float,
    val displayMaxC: Float,
    val fpaTempC: Float,
    val shutterTempC: Float,
    val frameIndex: Int
)

data class CapturedPhoto(
    val id: Long,
    val name: String,
    val uri: Uri,
    val dateModifiedSec: Long,
    val sizeBytes: Long
)
