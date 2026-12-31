package com.thermalscope.app.storage

import android.content.Context
import com.thermalscope.app.thermal.AlarmConfig
import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.FusionAlignment
import com.thermalscope.app.thermal.FusionDistance
import com.thermalscope.app.thermal.ImageTransform
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette

/**
 * 轻量本地配置持久化：重启 App 后自动恢复色板、测温参数、单位、旋转镜像、报警与自动 FFC 设置
 */
class ThermalPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("thermalscope_prefs", Context.MODE_PRIVATE)

    fun loadPalette(): ThermalPalette {
        val id = prefs.getInt("palette_id", ThermalPalette.IRON_BOW.id)
        return ThermalPalette.entries.firstOrNull { it.id == id } ?: ThermalPalette.IRON_BOW
    }

    fun savePalette(palette: ThermalPalette) {
        prefs.edit().putInt("palette_id", palette.id).apply()
    }

    fun loadUnit(): TemperatureUnit {
        val name = prefs.getString("temp_unit", TemperatureUnit.CELSIUS.name)
        return TemperatureUnit.entries.firstOrNull { it.name == name } ?: TemperatureUnit.CELSIUS
    }

    fun saveUnit(unit: TemperatureUnit) {
        prefs.edit().putString("temp_unit", unit.name).apply()
    }

    fun loadCorrection(): CorrectionParams = CorrectionParams(
        emissivity = prefs.getFloat("emissivity", 0.95f).coerceIn(0.05f, 1.0f),
        ambientTempC = prefs.getFloat("ambient_temp_c", 25.0f).coerceIn(-20f, 60f),
        distanceMeters = prefs.getFloat("distance_m", 1.0f).coerceIn(0.2f, 30f),
        taoAtm = prefs.getFloat("tao_atm", 1.0f).coerceIn(0.1f, 1.0f),
        taoFilter = prefs.getFloat("tao_filter", 1.0f).coerceIn(0.1f, 1.0f)
    )

    fun saveCorrection(p: CorrectionParams) {
        prefs.edit()
            .putFloat("emissivity", p.emissivity)
            .putFloat("ambient_temp_c", p.ambientTempC)
            .putFloat("distance_m", p.distanceMeters)
            .putFloat("tao_atm", p.taoAtm)
            .putFloat("tao_filter", p.taoFilter)
            .apply()
    }

    fun loadTransform(): ImageTransform = ImageTransform(
        rotationDegrees = prefs.getInt("rotation_deg", 0),
        flipHorizontal = prefs.getBoolean("flip_h", false),
        flipVertical = prefs.getBoolean("flip_v", false)
    ).normalized()

    fun saveTransform(t: ImageTransform) {
        val n = t.normalized()
        prefs.edit()
            .putInt("rotation_deg", n.rotationDegrees)
            .putBoolean("flip_h", n.flipHorizontal)
            .putBoolean("flip_v", n.flipVertical)
            .apply()
    }

    fun loadFusionAlignment(profile: String, distance: FusionDistance): FusionAlignment? {
        val parts = prefs.getString("fusion_${profile}_${distance.name}", null)?.split(',') ?: return null
        if (parts.size != 3) return null
        val offsetX = parts[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
        val offsetY = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
        val scale = parts[2].toFloatOrNull()?.takeIf { it in 0.2f..5f } ?: return null
        return FusionAlignment(offsetX, offsetY, scale)
    }

    fun saveFusionAlignment(profile: String, distance: FusionDistance, alignment: FusionAlignment) {
        val encoded = "${alignment.offsetX},${alignment.offsetY},${alignment.scale}"
        prefs.edit().putString("fusion_${profile}_${distance.name}", encoded).apply()
    }

    fun loadAlarm(): AlarmConfig = AlarmConfig(
        enabled = prefs.getBoolean("alarm_enabled", false),
        highThresholdC = prefs.getFloat("alarm_high_c", 60.0f),
        lowThresholdC = prefs.getFloat("alarm_low_c", 10.0f),
        vibrateOnAlarm = prefs.getBoolean("alarm_vibrate", true)
    )

    fun saveAlarm(a: AlarmConfig) {
        prefs.edit()
            .putBoolean("alarm_enabled", a.enabled)
            .putFloat("alarm_high_c", a.highThresholdC)
            .putFloat("alarm_low_c", a.lowThresholdC)
            .putBoolean("alarm_vibrate", a.vibrateOnAlarm)
            .apply()
    }

    fun loadShowMaxMin(): Boolean = prefs.getBoolean("show_max_min", true)
    fun saveShowMaxMin(v: Boolean) = prefs.edit().putBoolean("show_max_min", v).apply()

    fun loadShowCenter(): Boolean = prefs.getBoolean("show_center", true)
    fun saveShowCenter(v: Boolean) = prefs.edit().putBoolean("show_center", v).apply()

    /**
     * -1 = 智能自动（原厂温漂 + 帧数 + 预热，默认），0 = 仅手动，>0 = 固定分钟间隔
     */
    fun loadAutoFfcMinutes(): Int = prefs.getInt("auto_ffc_min", -1)
    fun saveAutoFfcMinutes(min: Int) = prefs.edit().putInt("auto_ffc_min", min).apply()

    fun loadLanguageCode(): String = prefs.getString("app_language", "system") ?: "system"
    fun saveLanguageCode(code: String) = prefs.edit().putString("app_language", code).apply()
}
