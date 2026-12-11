package com.thermalscope.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.thermal.AlarmConfig
import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.DEFAULT_EMISSIVITY_PRESETS
import com.thermalscope.app.thermal.EnhancementConfig
import com.thermalscope.app.thermal.EnhancementType
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import com.thermalscope.app.ui.ThermalUiState
import com.thermalscope.app.ui.theme.ThermalAccent
import com.thermalscope.app.ui.theme.ThermalBg
import com.thermalscope.app.ui.theme.ThermalBorder
import com.thermalscope.app.ui.theme.ThermalCyan
import com.thermalscope.app.ui.theme.ThermalHotRed
import com.thermalscope.app.ui.theme.ThermalSurface
import com.thermalscope.app.ui.theme.ThermalTextPrimary
import com.thermalscope.app.ui.theme.ThermalTextSecondary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaletteSheet(
    current: ThermalPalette,
    onSelect: (ThermalPalette) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("伪彩色板 (13 种)", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.heightIn(max = 360.dp)
            ) {
                items(ThermalPalette.entries) { palette ->
                    val selected = palette == current
                    val barBmp = remember(palette) {
                        palette.createColorBarBitmap(120, 20, vertical = false).asImageBitmap()
                    }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(ThermalBg)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) ThermalAccent else ThermalBorder,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelect(palette) }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            bitmap = barBmp,
                            contentDescription = palette.displayName,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(16.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = palette.displayName,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) ThermalAccent else ThermalTextPrimary
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UnifiedSettingsSheet(
    uiState: ThermalUiState,
    onUpdateCorrection: (CorrectionParams) -> Unit,
    onUpdateUnit: (TemperatureUnit) -> Unit,
    onUpdateAlarm: (AlarmConfig) -> Unit,
    onUpdateEnhancement: (EnhancementConfig) -> Unit,
    onRotate90: () -> Unit,
    onToggleFlipH: () -> Unit,
    onToggleFlipV: () -> Unit,
    onToggleMaxMin: () -> Unit,
    onToggleCenter: () -> Unit,
    onSetAutoFfcMinutes: (Int) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismiss: () -> Unit
) {
    val correction = uiState.correction
    val unit = uiState.unit
    val alarm = uiState.alarm
    val enhancement = uiState.enhancement

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("参数与设置", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
                OutlinedButton(onClick = onOpenDiagnostics) {
                    Text("设备与协议日志", fontSize = 12.sp, color = ThermalTextPrimary)
                }
            }

            // 1. 图像增强与方向
            Text("图像增强与方向", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnhancementType.entries.forEach { type ->
                    FilterChip(
                        selected = enhancement.type == type,
                        onClick = { onUpdateEnhancement(enhancement.copy(type = type)) },
                        label = { Text(type.label, fontSize = 12.sp) }
                    )
                }
            }

            if (enhancement.type == EnhancementType.MANUAL_SPAN) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("温宽下限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.manualMinC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.manualMinC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(manualMinC = it)) },
                        valueRange = -20f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("温宽上限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.manualMaxC)} ℃", color = ThermalHotRed, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.manualMaxC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(manualMaxC = it)) },
                        valueRange = 0f..200f
                    )
                }
            }

            if (enhancement.type == EnhancementType.ISOTHERM) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("等温线下限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.isothermLowC)} ℃", color = ThermalAccent, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.isothermLowC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(isothermLowC = it)) },
                        valueRange = -10f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("等温线上限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.isothermHighC)} ℃", color = ThermalAccent, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.isothermHighC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(isothermHighC = it)) },
                        valueRange = 0f..150f
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onRotate90) {
                    Text("旋转 90° (${uiState.transform.rotationDegrees}°)", fontSize = 12.sp, color = ThermalTextPrimary)
                }
                FilterChip(
                    selected = uiState.transform.flipHorizontal,
                    onClick = onToggleFlipH,
                    label = { Text("水平镜像", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.transform.flipVertical,
                    onClick = onToggleFlipV,
                    label = { Text("垂直镜像", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.showMaxMinTrace,
                    onClick = onToggleMaxMin,
                    label = { Text("高低温追踪", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.showCenterCross,
                    onClick = onToggleCenter,
                    label = { Text("中心准星", fontSize = 12.sp) }
                )
            }

            HorizontalDivider(color = ThermalBorder)

            // 2. 测温参数
            Text("测温参数", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemperatureUnit.entries.forEach { u ->
                    FilterChip(
                        selected = u == unit,
                        onClick = { onUpdateUnit(u) },
                        label = { Text(u.label, fontSize = 12.sp) }
                    )
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("发射率 (Emissivity)", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text(String.format(Locale.US, "%.2f", correction.emissivity), color = ThermalAccent, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = correction.emissivity,
                    onValueChange = { onUpdateCorrection(correction.copy(emissivity = it)) },
                    valueRange = 0.05f..1.0f
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DEFAULT_EMISSIVITY_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = kotlin.math.abs(correction.emissivity - preset.emissivity) < 0.005f,
                            onClick = { onUpdateCorrection(correction.copy(emissivity = preset.emissivity)) },
                            label = {
                                Text("${preset.name} ${String.format(Locale.US, "%.2f", preset.emissivity)}", fontSize = 11.sp)
                            }
                        )
                    }
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("环境 / 反射温度", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text("${String.format(Locale.US, "%.1f", correction.ambientTempC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = correction.ambientTempC,
                    onValueChange = { onUpdateCorrection(correction.copy(ambientTempC = it)) },
                    valueRange = -20f..60f
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("测量距离", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text("${String.format(Locale.US, "%.1f", correction.distanceMeters)} m", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = correction.distanceMeters,
                    onValueChange = { onUpdateCorrection(correction.copy(distanceMeters = it)) },
                    valueRange = 0.2f..30f
                )
            }

            HorizontalDivider(color = ThermalBorder)

            // 3. 超温报警
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高低温超温报警", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = { onUpdateAlarm(alarm.copy(enabled = it)) }
                )
            }

            if (alarm.enabled) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("高温报警阈值", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", alarm.highThresholdC)} ℃", color = ThermalHotRed, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = alarm.highThresholdC,
                        onValueChange = { onUpdateAlarm(alarm.copy(highThresholdC = it)) },
                        valueRange = 20f..150f
                    )
                }
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("低温报警阈值", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", alarm.lowThresholdC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = alarm.lowThresholdC,
                        onValueChange = { onUpdateAlarm(alarm.copy(lowThresholdC = it)) },
                        valueRange = -20f..50f
                    )
                }
            }

            HorizontalDivider(color = ThermalBorder)

            // 4. 定时自动快门校准 (Auto-FFC) 与关于
            Text("自动快门校准 (Auto-FFC)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "手动", 3 to "每 3 分钟", 5 to "每 5 分钟").forEach { (min, label) ->
                    FilterChip(
                        selected = uiState.autoFfcMinutes == min,
                        onClick = { onSetAutoFfcMinutes(min) },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }

            Text(
                text = "ThermalScope v1.0.0 · 64 位纯 Kotlin OTG 驱动 (Magnity Core)",
                fontSize = 11.sp,
                color = ThermalTextSecondary
            )

            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParamsAndAlarmSheet(
    correction: CorrectionParams,
    unit: TemperatureUnit,
    alarm: AlarmConfig,
    onUpdateCorrection: (CorrectionParams) -> Unit,
    onUpdateUnit: (TemperatureUnit) -> Unit,
    onUpdateAlarm: (AlarmConfig) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("测温参数与超温报警", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemperatureUnit.entries.forEach { u ->
                    FilterChip(
                        selected = u == unit,
                        onClick = { onUpdateUnit(u) },
                        label = { Text(u.label, fontSize = 12.sp) }
                    )
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("发射率 (Emissivity)", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text(
                        String.format(Locale.US, "%.2f", correction.emissivity),
                        color = ThermalAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = correction.emissivity,
                    onValueChange = { onUpdateCorrection(correction.copy(emissivity = it)) },
                    valueRange = 0.05f..1.0f
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DEFAULT_EMISSIVITY_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = kotlin.math.abs(correction.emissivity - preset.emissivity) < 0.005f,
                            onClick = { onUpdateCorrection(correction.copy(emissivity = preset.emissivity)) },
                            label = {
                                Text(
                                    "${preset.name} ${String.format(Locale.US, "%.2f", preset.emissivity)}",
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("环境 / 反射温度", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text("${String.format(Locale.US, "%.1f", correction.ambientTempC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = correction.ambientTempC,
                    onValueChange = { onUpdateCorrection(correction.copy(ambientTempC = it)) },
                    valueRange = -20f..60f
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("测量距离", fontSize = 13.sp, color = ThermalTextPrimary)
                    Text("${String.format(Locale.US, "%.1f", correction.distanceMeters)} m", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = correction.distanceMeters,
                    onValueChange = { onUpdateCorrection(correction.copy(distanceMeters = it)) },
                    valueRange = 0.2f..30f
                )
            }

            HorizontalDivider(color = ThermalBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高低温超温报警", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = { onUpdateAlarm(alarm.copy(enabled = it)) }
                )
            }

            if (alarm.enabled) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("高温报警阈值", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", alarm.highThresholdC)} ℃", color = ThermalHotRed, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = alarm.highThresholdC,
                        onValueChange = { onUpdateAlarm(alarm.copy(highThresholdC = it)) },
                        valueRange = 20f..150f
                    )
                }
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("低温报警阈值", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", alarm.lowThresholdC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = alarm.lowThresholdC,
                        onValueChange = { onUpdateAlarm(alarm.copy(lowThresholdC = it)) },
                        valueRange = -20f..50f
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhancementSheet(
    enhancement: EnhancementConfig,
    rotationDegrees: Int,
    flipH: Boolean,
    flipV: Boolean,
    onUpdateEnhancement: (EnhancementConfig) -> Unit,
    onRotate90: () -> Unit,
    onToggleFlipH: () -> Unit,
    onToggleFlipV: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("图像增强与画面变换", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnhancementType.entries.forEach { type ->
                    FilterChip(
                        selected = enhancement.type == type,
                        onClick = { onUpdateEnhancement(enhancement.copy(type = type)) },
                        label = { Text(type.label, fontSize = 12.sp) }
                    )
                }
            }

            if (enhancement.type == EnhancementType.MANUAL_SPAN) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("温宽下限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.manualMinC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.manualMinC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(manualMinC = it)) },
                        valueRange = -20f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("温宽上限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.manualMaxC)} ℃", color = ThermalHotRed, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.manualMaxC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(manualMaxC = it)) },
                        valueRange = 0f..200f
                    )
                }
            }

            if (enhancement.type == EnhancementType.ISOTHERM) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("等温线下限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.isothermLowC)} ℃", color = ThermalAccent, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.isothermLowC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(isothermLowC = it)) },
                        valueRange = -10f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("等温线上限", fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.isothermHighC)} ℃", color = ThermalAccent, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.isothermHighC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(isothermHighC = it)) },
                        valueRange = 0f..150f
                    )
                }
            }

            HorizontalDivider(color = ThermalBorder)
            Text("画面方向", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRotate90) {
                    Text("旋转 90° ($rotationDegrees°)", fontSize = 12.sp, color = ThermalTextPrimary)
                }
                FilterChip(
                    selected = flipH,
                    onClick = onToggleFlipH,
                    label = { Text("水平镜像", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = flipV,
                    onClick = onToggleFlipV,
                    label = { Text("垂直镜像", fontSize = 12.sp) }
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
    uiState: ThermalUiState,
    onScanUsb: () -> Unit,
    onToggleDemo: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("设备信息与 USB 协议诊断", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)

            val streaming = uiState.connectionState as? ConnectionState.Streaming
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ThermalBg)
                    .border(1.dp, ThermalBorder, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val statusText = when (val st = uiState.connectionState) {
                    is ConnectionState.Streaming -> "已连接 (${st.cameraInfo.modelLabel})"
                    is ConnectionState.Connecting -> st.step
                    is ConnectionState.DownloadingCali -> "下载校准表 ${(st.progress * 100).toInt()}%"
                    is ConnectionState.RequestingPermission -> "等待 USB 授权..."
                    is ConnectionState.Error -> "错误: ${st.message}"
                    ConnectionState.Disconnected -> if (uiState.isDemoMode) "模拟热源模式 (256x192)" else "未连接设备"
                }
                Text("连接状态: $statusText", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
                if (streaming != null) {
                    val info = streaming.cameraInfo
                    Text("序列号 (SN): ${info.serialNumber}  |  FPA: ${info.fpaWidth}×${info.fpaHeight}", fontSize = 12.sp, color = ThermalTextSecondary)
                    Text("固件标志: 0x${info.firmwareFlags.toString(16)}  |  校准端点: 0x${info.caliEndpointAddress.toString(16)}", fontSize = 12.sp, color = ThermalTextSecondary)
                    Text("校准表: ${streaming.caliTable?.let { "v${it.version} (${it.fileSizeBytes} B)" } ?: "未加载(使用默认系数)"}", fontSize = 12.sp, color = ThermalTextSecondary)
                }
                uiState.renderedFrame?.let { f ->
                    Text(
                        "帧率: ${String.format(Locale.US, "%.1f", uiState.fps)} FPS  |  FPA: ${String.format(Locale.US, "%.1f", f.fpaTempC)}℃  |  快门: ${String.format(Locale.US, "%.1f", f.shutterTempC)}℃",
                        fontSize = 12.sp,
                        color = ThermalAccent
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onScanUsb,
                    colors = ButtonDefaults.buttonColors(containerColor = ThermalTextPrimary)
                ) {
                    Text("重新扫描 OTG", color = Color.White, fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(onClick = onToggleDemo) {
                    Text(if (uiState.isDemoMode) "关闭模拟源" else "开启模拟源", fontSize = 12.sp, color = ThermalTextPrimary, maxLines = 1)
                }
                OutlinedButton(onClick = onClearLogs) {
                    Text("清空", fontSize = 12.sp, color = ThermalTextPrimary, maxLines = 1)
                }
            }

            Text("实时协议日志 (${uiState.protocolLogs.size})", fontSize = 13.sp, color = ThermalTextSecondary)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0F172A))
                    .padding(10.dp)
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(uiState.protocolLogs.asReversed()) { line ->
                        Text(
                            text = line,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 14.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
