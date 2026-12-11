package com.thermalscope.app.ui

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.thermalscope.app.R
import com.thermalscope.app.thermal.EmissivityPreset
import com.thermalscope.app.thermal.EnhancementType
import com.thermalscope.app.thermal.RoiToolMode
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import java.util.Locale

enum class AppLanguage(val code: String) {
    SYSTEM("system"),
    ZH("zh"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

val LocalLocalizedContext = staticCompositionLocalOf<Context> {
    error("LocalLocalizedContext not provided")
}

/**
 * 基于当前语言选项构造对应的资源 Context：
 * - SYSTEM: 直接跟随手机系统语言
 * - ZH / EN: 原地切换语言，无需重启 Activity，不中断 OTG USB 连接
 */
fun Context.localizedContext(language: AppLanguage): Context {
    val locale = when (language) {
        AppLanguage.SYSTEM -> return this
        AppLanguage.ZH -> Locale.SIMPLIFIED_CHINESE
        AppLanguage.EN -> Locale.ENGLISH
    }
    val config = Configuration(resources.configuration)
    config.setLocale(locale)
    return createConfigurationContext(config)
}

@Composable
fun str(@StringRes id: Int, vararg args: Any): String {
    val ctx = LocalLocalizedContext.current
    return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
}

@StringRes
fun ThermalPalette.labelRes(): Int = when (this) {
    ThermalPalette.GRAY_WHITE_HOT -> R.string.pal_white_hot
    ThermalPalette.GRAY_BLACK_HOT -> R.string.pal_black_hot
    ThermalPalette.IRON_BOW -> R.string.pal_iron_bow
    ThermalPalette.RAINBOW -> R.string.pal_rainbow
    ThermalPalette.GLOW_BOW -> R.string.pal_glow_bow
    ThermalPalette.AUTUMN -> R.string.pal_autumn
    ThermalPalette.WINTER -> R.string.pal_winter
    ThermalPalette.HOT_METAL -> R.string.pal_hot_metal
    ThermalPalette.JET -> R.string.pal_jet
    ThermalPalette.RED_SATURATION -> R.string.pal_red_hot
    ThermalPalette.HIGH_CONTRAST -> R.string.pal_high_contrast
    ThermalPalette.IRON_BOW_2 -> R.string.pal_iron_bow_2
    ThermalPalette.BLUE_TO_RED -> R.string.pal_blue_red
}

@StringRes
fun TemperatureUnit.labelRes(): Int = when (this) {
    TemperatureUnit.CELSIUS -> R.string.unit_celsius
    TemperatureUnit.FAHRENHEIT -> R.string.unit_fahrenheit
    TemperatureUnit.KELVIN -> R.string.unit_kelvin
}

@StringRes
fun EnhancementType.labelRes(): Int = when (this) {
    EnhancementType.AUTO -> R.string.enh_auto
    EnhancementType.MANUAL_SPAN -> R.string.enh_manual
    EnhancementType.ISOTHERM -> R.string.enh_isotherm
}

@StringRes
fun RoiToolMode.labelRes(): Int = when (this) {
    RoiToolMode.NONE -> R.string.roi_browse
    RoiToolMode.SPOT -> R.string.roi_spot
    RoiToolMode.LINE -> R.string.roi_line
    RoiToolMode.RECT -> R.string.roi_rect
}

@StringRes
fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.lang_system
    AppLanguage.ZH -> R.string.lang_zh
    AppLanguage.EN -> R.string.lang_en
}

@StringRes
fun EmissivityPreset.labelRes(): Int = when (emissivity) {
    1.00f -> R.string.mat_blackbody
    0.98f -> R.string.mat_skin
    0.96f -> R.string.mat_water_ice
    0.97f -> R.string.mat_matte_black
    0.95f -> R.string.mat_concrete
    0.92f -> R.string.mat_ceramic_glass
    0.93f -> R.string.mat_clay_soil
    0.90f -> R.string.mat_pcb
    0.80f -> R.string.mat_oxide_paint
    else -> R.string.mat_polished_metal
}
