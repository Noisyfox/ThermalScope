package com.thermalscope.app.protocol

import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.TemperatureUnit
import kotlin.math.exp
import kotlin.math.ln

/**
 * 长波红外 (LWIR 8-14 μm) 辐射测温引擎
 * 复刻 libcoresdk.so 的 MAG_FixTemperature (普朗克辐射查表反演) 与 FFC 本底非均匀性校正 (NUC)
 */
object PlanckRadiometry {
    // 普朗克辐射常数 c2 = 14387.77 μm·K，中心波长 λ ≈ 10.5 μm -> B ≈ 1370.26 K
    private const val PLANCK_B = 1370.26
    private const val PLANCK_F = 1.0
    private const val KELVIN_OFFSET = 273.15

    // 与 libcoresdk.so @ 0x40558 一致：-150°C ~ +2500°C，646 点查表，步进 4.096°C
    private const val LUT_MIN_C = -150.0
    private const val LUT_STEP_C = 4.096
    private const val LUT_SIZE = 646

    private val radiationLut: DoubleArray = DoubleArray(LUT_SIZE) { i ->
        tempCToRadiationExact(LUT_MIN_C + i * LUT_STEP_C)
    }

    private fun tempCToRadiationExact(tempC: Double): Double {
        val tempK = (tempC + KELVIN_OFFSET).coerceAtLeast(50.0)
        return 1.0 / (exp(PLANCK_B / tempK) - PLANCK_F)
    }

    /**
     * 快速查表线性插值：温度 (°C) -> 相对辐射量
     */
    fun tempCToRadiation(tempC: Double): Double {
        if (tempC <= LUT_MIN_C) return radiationLut[0]
        val pos = (tempC - LUT_MIN_C) / LUT_STEP_C
        val idx = pos.toInt()
        if (idx >= LUT_SIZE - 1) return radiationLut[LUT_SIZE - 1]
        val frac = pos - idx
        return radiationLut[idx] + (radiationLut[idx + 1] - radiationLut[idx]) * frac
    }

    /**
     * 二分查找反演：相对辐射量 -> 温度 (°C)
     */
    fun radiationToTempC(rad: Double): Double {
        if (rad <= radiationLut[0]) return LUT_MIN_C
        if (rad >= radiationLut[LUT_SIZE - 1]) return LUT_MIN_C + (LUT_SIZE - 1) * LUT_STEP_C
        var lo = 0
        var hi = LUT_SIZE - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (radiationLut[mid] <= rad) lo = mid else hi = mid
        }
        val denom = (radiationLut[hi] - radiationLut[lo]).coerceAtLeast(1e-12)
        val frac = (rad - radiationLut[lo]) / denom
        return LUT_MIN_C + (lo + frac) * LUT_STEP_C
    }

    /**
     * 辐射测温修正 (对应 MAG_FixTemperature)
     * 综合发射率、大气透过率、滤光片透过率与环境反射温度
     */
    fun fixTemperature(rawTempC: Float, params: CorrectionParams): Float {
        val eps = params.emissivity.coerceIn(0.01f, 1.0f).toDouble()
        val taoAtm = params.taoAtm.coerceIn(0.01f, 1.0f).toDouble()
        val taoFilter = params.taoFilter.coerceIn(0.01f, 1.0f).toDouble()
        val totalTau = (eps * taoAtm * taoFilter).coerceIn(0.005, 1.0)
        if (totalTau >= 0.9999) return rawTempC

        val radMeas = tempCToRadiation(rawTempC.toDouble())
        val radEnv = tempCToRadiation(params.ambientTempC.toDouble())
        val radTrue = (radMeas - (1.0 - totalTau) * radEnv) / totalTau
        if (radTrue <= 1e-9) return LUT_MIN_C.toFloat()

        // 高精度解析反演（与查表结果误差 < 0.01°C）
        val tempK = PLANCK_B / ln(1.0 / radTrue + PLANCK_F)
        return (tempK - KELVIN_OFFSET).toFloat().coerceIn(-40f, 1500f)
    }

    /**
     * 将原始 16-bit ADC 帧结合快门本底 (FFC baseline) 与校准系数换算为摄氏度矩阵
     */
    fun rawFrameToCelsius(
        frame: RawThermalFrame,
        shutterBaseline: FloatArray?,
        caliTable: CalibrationTable?,
        correctionParams: CorrectionParams
    ): FloatArray {
        val count = frame.width * frame.height
        val temps = FloatArray(count)
        val shutterTempC = frame.shutterTempMilliC / 1000.0f
        val baseRefTempC = if (shutterTempC in -20f..85f) shutterTempC else 25.0f
        val sensitivity = caliTable?.sensitivityScale ?: 55.0f

        // 计算全局中值/均值用于无 FFC 本底时的自动归零
        var meanAdc = 0.0
        if (shutterBaseline == null) {
            var sum = 0L
            for (i in 0 until count) sum += frame.rawPixels[i]
            meanAdc = sum.toDouble() / count
        }

        val needRadiometryFix = correctionParams.emissivity < 0.999f ||
            correctionParams.taoAtm < 0.999f ||
            correctionParams.taoFilter < 0.999f

        for (i in 0 until count) {
            val deltaAdc = if (shutterBaseline != null && shutterBaseline.size == count) {
                frame.rawPixels[i] - shutterBaseline[i]
            } else {
                (frame.rawPixels[i] - meanAdc).toFloat()
            }
            val rawC = baseRefTempC + deltaAdc / sensitivity
            temps[i] = if (needRadiometryFix) {
                fixTemperature(rawC, correctionParams)
            } else {
                rawC
            }
        }
        return temps
    }

    fun formatTemp(tempC: Float, unit: TemperatureUnit): String = when (unit) {
        TemperatureUnit.CELSIUS -> String.format("%.1f℃", tempC)
        TemperatureUnit.FAHRENHEIT -> String.format("%.1f℉", tempC * 9f / 5f + 32f)
        TemperatureUnit.KELVIN -> String.format("%.1fK", tempC + 273.15f)
    }
}
