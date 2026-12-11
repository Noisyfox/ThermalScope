package com.thermalscope.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 清新极简现代浅色系 (Apple Clean Light × Braun Minimal)
val ThermalBg = Color(0xFFF5F7FA)
val ThermalSurface = Color(0xFFFFFFFF)
val ThermalSurfaceVariant = Color(0xFFE9EDF4)
val ThermalBorder = Color(0xFFE2E8F0)
val ThermalAccent = Color(0xFF2563EB)        // 克制科技蓝（选中/高亮）
val ThermalShutterAccent = Color(0xFFFF5A1F) // 博朗经典橙（快门/强调）
val ThermalCyan = Color(0xFF0284C7)          // 低温蓝
val ThermalHotRed = Color(0xFFE11D48)        // 高温红
val ThermalGoodGreen = Color(0xFF10B981)     // 在线绿
val ThermalTextPrimary = Color(0xFF0F172A)   // 深墨黑主字
val ThermalTextSecondary = Color(0xFF64748B) // 柔和灰次字

private val LightColorScheme = lightColorScheme(
    primary = ThermalAccent,
    onPrimary = Color.White,
    secondary = ThermalCyan,
    onSecondary = Color.White,
    background = ThermalBg,
    onBackground = ThermalTextPrimary,
    surface = ThermalSurface,
    onSurface = ThermalTextPrimary,
    surfaceVariant = ThermalSurfaceVariant,
    onSurfaceVariant = ThermalTextSecondary,
    outline = ThermalBorder,
    error = ThermalHotRed,
    onError = Color.White
)

@Composable
fun ThermalScopeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        content = content
    )
}
