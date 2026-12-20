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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import com.thermalscope.app.R
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.protocol.HikmicroHardwareOsdConfig
import com.thermalscope.app.protocol.HikmicroHardwarePalette
import com.thermalscope.app.protocol.HikmicroImageSettings
import com.thermalscope.app.protocol.HikmicroMeasurementMode
import com.thermalscope.app.thermal.AlarmConfig
import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.DEFAULT_EMISSIVITY_PRESETS
import com.thermalscope.app.thermal.EnhancementConfig
import com.thermalscope.app.thermal.EnhancementType
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import com.thermalscope.app.ui.AppLanguage
import com.thermalscope.app.ui.ThermalUiState
import com.thermalscope.app.ui.labelRes
import com.thermalscope.app.ui.str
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
    isHikmicroActive: Boolean = false,
    currentHikmicroPalette: HikmicroHardwarePalette = HikmicroHardwarePalette.WHITE_HOT,
    onSelectHikmicroPalette: (HikmicroHardwarePalette) -> Unit = {},
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ThermalSurface
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (isHikmicroActive) {
                Text("海康 UVC 硬件色板", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "UVC 预览直出相机原画，切换将直接下发至模组硬件",
                    fontSize = 12.sp,
                    color = ThermalTextSecondary
                )
                Spacer(Modifier.height(12.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.heightIn(max = 360.dp)
                ) {
                    items(HikmicroHardwarePalette.entries) { hwPal ->
                        val selected = hwPal == currentHikmicroPalette
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(ThermalBg)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) ThermalAccent else ThermalBorder,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectHikmicroPalette(hwPal) }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = hwPal.displayNameZh,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) ThermalAccent else ThermalTextPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                return@Column
            }

            Text(str(R.string.sheet_palette_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.heightIn(max = 360.dp)
            ) {
                items(ThermalPalette.entries) { palette ->
                    val selected = palette == current
                    val name = str(palette.labelRes())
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
                            contentDescription = name,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(16.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = name,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) ThermalAccent else ThermalTextPrimary,
                            maxLines = 1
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
    onSetLanguage: (AppLanguage) -> Unit,
    onSetHikmicroMeasurementMode: (HikmicroMeasurementMode) -> Unit = {},
    onUpdateHikmicroOsdConfig: (HikmicroHardwareOsdConfig) -> Unit = {},
    onUpdateHikmicroImageSettings: (HikmicroImageSettings, Boolean, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _, _ -> },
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
                Text(str(R.string.sheet_settings_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
                OutlinedButton(onClick = onOpenDiagnostics) {
                    Text(str(R.string.btn_device_logs), fontSize = 12.sp, color = ThermalTextPrimary)
                }
            }

            if (uiState.isHikmicroActive) {
                Text("海康 UVC 测温模式", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = uiState.hikmicroMeasurementMode == HikmicroMeasurementMode.APP_P2P,
                        onClick = { onSetHikmicroMeasurementMode(HikmicroMeasurementMode.APP_P2P) },
                        label = { Text("App 精准测温 (点/线/框)", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = uiState.hikmicroMeasurementMode == HikmicroMeasurementMode.HARDWARE_OSD,
                        onClick = { onSetHikmicroMeasurementMode(HikmicroMeasurementMode.HARDWARE_OSD) },
                        label = { Text("硬件 OSD 极速 (原画)", fontSize = 12.sp) }
                    )
                }
                if (uiState.hikmicroMeasurementMode == HikmicroMeasurementMode.HARDWARE_OSD) {
                    val osdCfg = uiState.hikmicroOsdConfig
                    Text("硬件 OSD 叠加项与点测温", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = ThermalTextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = osdCfg.showMax,
                            onClick = { onUpdateHikmicroOsdConfig(osdCfg.copy(showMax = !osdCfg.showMax)) },
                            label = { Text("最高温", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = osdCfg.showMin,
                            onClick = { onUpdateHikmicroOsdConfig(osdCfg.copy(showMin = !osdCfg.showMin)) },
                            label = { Text("最低温", fontSize = 12.sp) }
                        )
                        if (uiState.hikmicroSupportsCenterTempOsd) {
                            FilterChip(
                                selected = osdCfg.showCenter,
                                onClick = { onUpdateHikmicroOsdConfig(osdCfg.copy(showCenter = !osdCfg.showCenter)) },
                                label = { Text("中心温", fontSize = 12.sp) }
                            )
                        }
                        FilterChip(
                            selected = osdCfg.showAvg,
                            onClick = { onUpdateHikmicroOsdConfig(osdCfg.copy(showAvg = !osdCfg.showAvg)) },
                            label = { Text("平均温", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = osdCfg.showSpotRois,
                            onClick = { onUpdateHikmicroOsdConfig(osdCfg.copy(showSpotRois = !osdCfg.showSpotRois)) },
                            label = { Text("已设点测温", fontSize = 12.sp) }
                        )
                    }
                }
                HorizontalDivider(color = ThermalBorder)

                // 海康 UVC 专属高级图像调整（严格仅对 HIKMICRO 摄像头生效，对齐热成像相机.apk）
                val imgCfg = uiState.hikmicroImageSettings
                Text("海康硬件图像调整", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)

                // 亮度 & 对比度
                Text("亮度: ${imgCfg.brightness}", fontSize = 12.sp, color = ThermalTextPrimary)
                Slider(
                    value = imgCfg.brightness.toFloat(),
                    onValueChange = {
                        onUpdateHikmicroImageSettings(imgCfg.copy(brightness = it.toInt()), false, false, false, false)
                    },
                    onValueChangeFinished = {
                        onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, true, false, false, false)
                    },
                    valueRange = 0f..100f
                )

                Text("对比度: ${imgCfg.contrast}", fontSize = 12.sp, color = ThermalTextPrimary)
                Slider(
                    value = imgCfg.contrast.toFloat(),
                    onValueChange = {
                        onUpdateHikmicroImageSettings(imgCfg.copy(contrast = it.toInt()), false, false, false, false)
                    },
                    onValueChangeFinished = {
                        onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, false, true, false, false)
                    },
                    valueRange = 0f..100f
                )

                // 数字降噪（普通模式 / 专家模式）
                Text("数字降噪", fontSize = 12.sp, color = ThermalTextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = imgCfg.noiseReduceMode == 1,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(noiseReduceMode = 1), false, false, true, false)
                        },
                        label = { Text("普通模式", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = imgCfg.noiseReduceMode == 2,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(noiseReduceMode = 2), false, false, true, false)
                        },
                        label = { Text("专家模式", fontSize = 12.sp) }
                    )
                }
                if (imgCfg.noiseReduceMode == 1) {
                    Text("降噪级别: ${imgCfg.generalNoiseLevel}", fontSize = 12.sp, color = ThermalTextPrimary)
                    Slider(
                        value = imgCfg.generalNoiseLevel.toFloat(),
                        onValueChange = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(generalNoiseLevel = it.toInt()), false, false, false, false)
                        },
                        onValueChangeFinished = {
                            onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, false, false, true, false)
                        },
                        valueRange = 0f..100f
                    )
                } else {
                    Text("空域降噪级别: ${imgCfg.frameNoiseLevel}", fontSize = 12.sp, color = ThermalTextPrimary)
                    Slider(
                        value = imgCfg.frameNoiseLevel.toFloat(),
                        onValueChange = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(frameNoiseLevel = it.toInt()), false, false, false, false)
                        },
                        onValueChangeFinished = {
                            onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, false, false, true, false)
                        },
                        valueRange = 0f..100f
                    )
                    Text("时域降噪级别: ${imgCfg.interFrameNoiseLevel}", fontSize = 12.sp, color = ThermalTextPrimary)
                    Slider(
                        value = imgCfg.interFrameNoiseLevel.toFloat(),
                        onValueChange = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(interFrameNoiseLevel = it.toInt()), false, false, false, false)
                        },
                        onValueChangeFinished = {
                            onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, false, false, true, false)
                        },
                        valueRange = 0f..100f
                    )
                }

                // 图像细节增强（关闭 / 普通模式 + 等级）
                Text("图像细节增强", fontSize = 12.sp, color = ThermalTextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !imgCfg.detailEnhanceEnabled,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(detailEnhanceEnabled = false), false, false, true, false)
                        },
                        label = { Text("关闭", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = imgCfg.detailEnhanceEnabled,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(detailEnhanceEnabled = true), false, false, true, false)
                        },
                        label = { Text("普通模式", fontSize = 12.sp) }
                    )
                }
                if (imgCfg.detailEnhanceEnabled) {
                    Text("细节增强等级: ${imgCfg.detailEnhanceLevel}", fontSize = 12.sp, color = ThermalTextPrimary)
                    Slider(
                        value = imgCfg.detailEnhanceLevel.toFloat(),
                        onValueChange = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(detailEnhanceLevel = it.toInt()), false, false, false, false)
                        },
                        onValueChangeFinished = {
                            onUpdateHikmicroImageSettings(uiState.hikmicroImageSettings, false, false, true, false)
                        },
                        valueRange = 0f..100f
                    )
                }

                // 硬件镜像（关闭 / 左右 / 上下 / 中心）
                Text("硬件镜像", fontSize = 12.sp, color = ThermalTextSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0 to "关闭", 1 to "左右", 2 to "上下", 3 to "中心").forEach { (code, label) ->
                        FilterChip(
                            selected = imgCfg.imageFlipStyle == code,
                            onClick = {
                                onUpdateHikmicroImageSettings(imgCfg.copy(imageFlipStyle = code), false, false, false, true)
                            },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                // 硬件旋转（走廊模式：关闭 / 开启）
                Text("硬件旋转", fontSize = 12.sp, color = ThermalTextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !imgCfg.corridorRotate,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(corridorRotate = false), false, false, false, true)
                        },
                        label = { Text("关闭", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = imgCfg.corridorRotate,
                        onClick = {
                            onUpdateHikmicroImageSettings(imgCfg.copy(corridorRotate = true), false, false, false, true)
                        },
                        label = { Text("开启", fontSize = 12.sp) }
                    )
                }

                HorizontalDivider(color = ThermalBorder)
            }

            // 1. 图像增强与方向
            Text(str(R.string.sec_enhancement), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnhancementType.entries.forEach { type ->
                    FilterChip(
                        selected = enhancement.type == type,
                        onClick = { onUpdateEnhancement(enhancement.copy(type = type)) },
                        label = { Text(str(type.labelRes()), fontSize = 12.sp) }
                    )
                }
            }

            if (enhancement.type == EnhancementType.MANUAL_SPAN) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(str(R.string.label_span_min), fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.manualMinC)} ℃", color = ThermalCyan, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.manualMinC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(manualMinC = it)) },
                        valueRange = -20f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(str(R.string.label_span_max), fontSize = 13.sp, color = ThermalTextPrimary)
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
                        Text(str(R.string.label_iso_min), fontSize = 13.sp, color = ThermalTextPrimary)
                        Text("${String.format(Locale.US, "%.1f", enhancement.isothermLowC)} ℃", color = ThermalAccent, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = enhancement.isothermLowC,
                        onValueChange = { onUpdateEnhancement(enhancement.copy(isothermLowC = it)) },
                        valueRange = -10f..120f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(str(R.string.label_iso_max), fontSize = 13.sp, color = ThermalTextPrimary)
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
                    Text(str(R.string.btn_rotate_90, uiState.transform.rotationDegrees), fontSize = 12.sp, color = ThermalTextPrimary)
                }
                FilterChip(
                    selected = uiState.transform.flipHorizontal,
                    onClick = onToggleFlipH,
                    label = { Text(str(R.string.chip_flip_h), fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.transform.flipVertical,
                    onClick = onToggleFlipV,
                    label = { Text(str(R.string.chip_flip_v), fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.showMaxMinTrace,
                    onClick = onToggleMaxMin,
                    label = { Text(str(R.string.chip_max_min_trace), fontSize = 12.sp) }
                )
                FilterChip(
                    selected = uiState.showCenterCross,
                    onClick = onToggleCenter,
                    label = { Text(str(R.string.chip_center_cross), fontSize = 12.sp) }
                )
            }

            HorizontalDivider(color = ThermalBorder)

            // 2. 测温参数
            Text(str(R.string.sec_measurement), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemperatureUnit.entries.forEach { u ->
                    FilterChip(
                        selected = u == unit,
                        onClick = { onUpdateUnit(u) },
                        label = { Text(str(u.labelRes()), fontSize = 12.sp) }
                    )
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(str(R.string.label_emissivity), fontSize = 13.sp, color = ThermalTextPrimary)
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
                                Text("${str(preset.labelRes())} ${String.format(Locale.US, "%.2f", preset.emissivity)}", fontSize = 11.sp)
                            }
                        )
                    }
                }
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(str(R.string.label_ambient_temp), fontSize = 13.sp, color = ThermalTextPrimary)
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
                    Text(str(R.string.label_distance), fontSize = 13.sp, color = ThermalTextPrimary)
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
                Text(str(R.string.label_temp_alarm), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = { onUpdateAlarm(alarm.copy(enabled = it)) }
                )
            }

            if (alarm.enabled) {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(str(R.string.label_alarm_high), fontSize = 13.sp, color = ThermalTextPrimary)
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
                        Text(str(R.string.label_alarm_low), fontSize = 13.sp, color = ThermalTextPrimary)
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

            // 4. 自动快门校准 (Auto-FFC: 智能温漂+帧数+预热 / 手动 / 固定定时)
            Text(str(R.string.sec_auto_ffc), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    -1 to R.string.ffc_smart_auto,
                    0 to R.string.ffc_manual,
                    3 to R.string.ffc_3min,
                    5 to R.string.ffc_5min
                ).forEach { (min, labelResId) ->
                    FilterChip(
                        selected = uiState.autoFfcMinutes == min,
                        onClick = { onSetAutoFfcMinutes(min) },
                        label = { Text(str(labelResId), fontSize = 12.sp) }
                    )
                }
            }
            if (uiState.autoFfcMinutes == -1) {
                Text(
                    text = str(R.string.ffc_smart_hint),
                    fontSize = 11.sp,
                    color = ThermalTextSecondary
                )
            }

            HorizontalDivider(color = ThermalBorder)

            // 5. 应用语言切换（默认跟随系统，支持即时热切换中英文）
            Text(str(R.string.sec_language), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = uiState.language == lang,
                        onClick = { onSetLanguage(lang) },
                        label = { Text(str(lang.labelRes()), fontSize = 12.sp) }
                    )
                }
            }

            Text(
                text = str(R.string.about_footer),
                fontSize = 11.sp,
                color = ThermalTextSecondary
            )

            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
    uiState: ThermalUiState,
    onScanUsb: () -> Unit,
    onToggleDemo: () -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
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
            Text(str(R.string.sheet_diag_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)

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
                    is ConnectionState.Streaming -> str(R.string.status_connected, st.cameraInfo.modelLabel)
                    is ConnectionState.Connecting -> st.step
                    is ConnectionState.DownloadingCali -> str(R.string.status_downloading_cali, (st.progress * 100).toInt())
                    is ConnectionState.RequestingPermission -> str(R.string.status_waiting_permission)
                    is ConnectionState.Error -> str(R.string.status_error, st.message)
                    ConnectionState.Disconnected -> str(if (uiState.isDemoMode) R.string.status_demo_mode else R.string.status_disconnected)
                }
                Text(str(R.string.diag_status, statusText), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ThermalTextPrimary)
                if (streaming != null) {
                    val info = streaming.cameraInfo
                    Text(str(R.string.diag_sn_fpa, info.serialNumber, info.fpaWidth, info.fpaHeight), fontSize = 12.sp, color = ThermalTextSecondary)
                    Text(str(R.string.diag_fw_ep, info.firmwareFlags.toString(16), info.caliEndpointAddress.toString(16)), fontSize = 12.sp, color = ThermalTextSecondary)
                    Text(
                        text = streaming.caliTable?.let { str(R.string.diag_cali_loaded, it.version, it.fileSizeBytes) }
                            ?: str(R.string.diag_cali_default),
                        fontSize = 12.sp,
                        color = ThermalTextSecondary
                    )
                }
                uiState.renderedFrame?.let { f ->
                    val diagLine = if (f.fpaTempC.isNaN() || f.shutterTempC.isNaN()) {
                        "FPS: ${"%.1f".format(uiState.fps)}  |  FPA: N/A  |  Shutter: N/A"
                    } else {
                        str(R.string.diag_fps_temps, uiState.fps, f.fpaTempC, f.shutterTempC)
                    }
                    Text(
                        diagLine,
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
                    Text(str(R.string.btn_rescan_otg), color = Color.White, fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(onClick = onToggleDemo) {
                    Text(
                        str(if (uiState.isDemoMode) R.string.btn_stop_demo else R.string.btn_start_demo),
                        fontSize = 12.sp,
                        color = ThermalTextPrimary,
                        maxLines = 1
                    )
                }
                OutlinedButton(onClick = onClearLogs) {
                    Text(str(R.string.btn_clear), fontSize = 12.sp, color = ThermalTextPrimary, maxLines = 1)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onCopyLogs,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(str(R.string.btn_copy_logs), fontSize = 12.sp, color = ThermalTextPrimary, maxLines = 1)
                }
                Button(
                    onClick = onShareLogs,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ThermalAccent)
                ) {
                    Text(str(R.string.btn_export_logs), fontSize = 12.sp, color = Color.White, maxLines = 1)
                }
            }

            Text(str(R.string.diag_logs_title, uiState.protocolLogs.size), fontSize = 13.sp, color = ThermalTextSecondary)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0F172A))
                    .padding(10.dp)
            ) {
                SelectionContainer {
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
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
