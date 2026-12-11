package com.thermalscope.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.thermal.RoiToolMode
import com.thermalscope.app.ui.ActiveSheet
import com.thermalscope.app.ui.AppScreen
import com.thermalscope.app.ui.ThermalUiState
import com.thermalscope.app.ui.ThermalViewModel
import com.thermalscope.app.ui.components.DiagnosticsSheet
import com.thermalscope.app.ui.components.PaletteSheet
import com.thermalscope.app.ui.components.ThermalCanvasView
import com.thermalscope.app.ui.components.UnifiedSettingsSheet
import com.thermalscope.app.ui.theme.ThermalAccent
import com.thermalscope.app.ui.theme.ThermalBg
import com.thermalscope.app.ui.theme.ThermalBorder
import com.thermalscope.app.ui.theme.ThermalGoodGreen
import com.thermalscope.app.ui.theme.ThermalHotRed
import com.thermalscope.app.ui.theme.ThermalShutterAccent
import com.thermalscope.app.ui.theme.ThermalSurface
import com.thermalscope.app.ui.theme.ThermalTextPrimary
import com.thermalscope.app.ui.theme.ThermalTextSecondary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveThermalScreen(
    uiState: ThermalUiState,
    viewModel: ThermalViewModel,
    onScanUsb: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val flashAlpha = remember { Animatable(0f) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.captureFlashTick) {
        if (uiState.captureFlashTick > 0L) {
            flashAlpha.snapTo(0.72f)
            flashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 200))
        }
    }

    LaunchedEffect(uiState.statusBanner) {
        val msg = uiState.statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
            viewModel.clearBanner()
        }
    }

    BackHandler(enabled = uiState.activeSheet != ActiveSheet.NONE) {
        viewModel.setActiveSheet(ActiveSheet.NONE)
    }

    Scaffold(
        containerColor = ThermalBg,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. 原生 Material 3 极简顶栏（AssistChip + OutlinedIconButton 自带水波纹）
            MinimalTopBar(
                uiState = uiState,
                onOpenDiagnostics = { viewModel.setActiveSheet(ActiveSheet.DIAGNOSTICS) },
                onOpenSettings = { viewModel.setActiveSheet(ActiveSheet.PARAMS) }
            )

            // 2. 超大圆角沉浸热图取景器
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val frame = uiState.renderedFrame
                if (frame != null) {
                    ThermalCanvasView(
                        frame = frame,
                        palette = uiState.palette,
                        unit = uiState.unit,
                        showMaxMinTrace = uiState.showMaxMinTrace,
                        showCenterCross = uiState.showCenterCross,
                        roiToolMode = uiState.roiToolMode,
                        roiMeasurements = uiState.roiMeasurements,
                        onAddSpot = { nx, ny ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.createSpotRoi(nx, ny)
                        },
                        onAddLine = { x1, y1, x2, y2 ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.createLineRoi(x1, y1, x2, y2)
                        },
                        onAddRect = { l, t, r, b ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.createRectRoi(l, t, r, b)
                        }
                    )

                    // 相机快门白闪动效层
                    if (flashAlpha.value > 0.01f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(26.dp))
                                .background(Color.White.copy(alpha = flashAlpha.value))
                        )
                    }

                    // 左上角 ROI 原生 InputChip 读数条（带进出场动画）
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.roiMeasurements.isNotEmpty(),
                        enter = fadeIn() + scaleIn(initialScale = 0.92f),
                        exit = fadeOut() + scaleOut(targetScale = 0.92f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 10.dp, top = 8.dp, end = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            uiState.roiMeasurements.forEach { m ->
                                InputChip(
                                    selected = false,
                                    onClick = { viewModel.removeRoi(m.shape.id) },
                                    label = {
                                        Text(
                                            text = if (m.maxTempC == m.minTempC) {
                                                "${m.shape.label} ${PlanckRadiometry.formatTemp(m.maxTempC, uiState.unit)}"
                                            } else {
                                                "${m.shape.label} ${PlanckRadiometry.formatTemp(m.maxTempC, uiState.unit)}/${PlanckRadiometry.formatTemp(m.minTempC, uiState.unit)}"
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "删除标注",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    colors = InputChipDefaults.inputChipColors(
                                        containerColor = Color.White.copy(alpha = 0.92f),
                                        labelColor = ThermalTextPrimary,
                                        trailingIconColor = ThermalTextSecondary
                                    ),
                                    border = BorderStroke(0.5.dp, ThermalBorder)
                                )
                            }
                        }
                    }

                    // 超温报警动态胶囊
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.isAlarmTriggered,
                        enter = fadeIn() + scaleIn(),
                        exit = fadeOut() + scaleOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(ThermalHotRed)
                                .padding(horizontal = 14.dp, vertical = 5.dp)
                        ) {
                            Text("超温报警", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // 冻结 / FFC 状态动态胶囊
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.isPaused || uiState.isFfcRunning,
                        enter = fadeIn() + scaleIn(),
                        exit = fadeOut() + scaleOut(),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.92f))
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (uiState.isFfcRunning) "校准中..." else "已冻结",
                                color = ThermalTextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    DisconnectedCard(
                        connectionState = uiState.connectionState,
                        onScanUsb = onScanUsb,
                        onStartDemo = viewModel::startDemoMode
                    )
                }
            }

            // 3. 原生 Material 3 SecondaryTabRow 高频测温模式条（自带原生平滑滑动指示条与水波纹）
            CameraModeStrip(
                currentMode = uiState.roiToolMode,
                hasRois = uiState.rois.isNotEmpty(),
                onSelectMode = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setRoiToolMode(it)
                },
                onClearRois = viewModel::clearAllRois
            )

            // 4. 底部 5 键原生相机操作栏（Material 3 OutlinedIconButton + 弹簧按压快门）
            CameraBottomBar(
                uiState = uiState,
                onGallery = { viewModel.navigateTo(AppScreen.GALLERY) },
                onTogglePause = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.togglePause()
                },
                onCapture = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.captureSnapshot()
                },
                onFfc = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.triggerFfc()
                },
                onPalette = { viewModel.setActiveSheet(ActiveSheet.PALETTE) }
            )
        }
    }

    when (uiState.activeSheet) {
        ActiveSheet.PALETTE -> PaletteSheet(
            current = uiState.palette,
            onSelect = viewModel::setPalette,
            onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
        )
        ActiveSheet.PARAMS, ActiveSheet.ENHANCEMENT -> UnifiedSettingsSheet(
            uiState = uiState,
            onUpdateCorrection = viewModel::updateCorrection,
            onUpdateUnit = viewModel::setUnit,
            onUpdateAlarm = viewModel::updateAlarm,
            onUpdateEnhancement = viewModel::updateEnhancement,
            onRotate90 = viewModel::rotate90,
            onToggleFlipH = viewModel::toggleFlipHorizontal,
            onToggleFlipV = viewModel::toggleFlipVertical,
            onToggleMaxMin = viewModel::toggleMaxMinTrace,
            onToggleCenter = viewModel::toggleCenterCross,
            onSetAutoFfcMinutes = viewModel::setAutoFfcMinutes,
            onOpenDiagnostics = { viewModel.setActiveSheet(ActiveSheet.DIAGNOSTICS) },
            onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
        )
        ActiveSheet.DIAGNOSTICS -> DiagnosticsSheet(
            uiState = uiState,
            onScanUsb = onScanUsb,
            onToggleDemo = {
                if (uiState.isDemoMode) viewModel.stopDemoMode() else viewModel.startDemoMode()
            },
            onClearLogs = viewModel.driver::clearLogs,
            onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
        )
        ActiveSheet.NONE -> Unit
    }
}

@Composable
private fun MinimalTopBar(
    uiState: ThermalUiState,
    onOpenDiagnostics: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val dotColor by animateColorAsState(
        targetValue = when {
            uiState.connectionState is ConnectionState.Streaming -> ThermalGoodGreen
            uiState.isDemoMode -> ThermalShutterAccent
            else -> ThermalTextSecondary.copy(alpha = 0.45f)
        },
        label = "status_dot_color"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        AssistChip(
            onClick = onOpenDiagnostics,
            leadingIcon = {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = when (val st = uiState.connectionState) {
                            is ConnectionState.Streaming -> st.cameraInfo.modelLabel
                            else -> if (uiState.isDemoMode) "模拟热源" else "热成像仪"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.0f", uiState.fps)}fps",
                        fontSize = 11.sp,
                        color = ThermalTextSecondary
                    )
                }
            },
            shape = RoundedCornerShape(999.dp),
            colors = AssistChipDefaults.assistChipColors(
                containerColor = ThermalSurface,
                labelColor = ThermalTextPrimary
            ),
            border = BorderStroke(1.dp, ThermalBorder)
        )

        OutlinedIconButton(
            onClick = onOpenSettings,
            modifier = Modifier.size(40.dp),
            colors = IconButtonDefaults.outlinedIconButtonColors(
                containerColor = ThermalSurface,
                contentColor = ThermalTextPrimary
            ),
            border = BorderStroke(1.dp, ThermalBorder)
        ) {
            Icon(
                imageVector = Icons.Outlined.Tune,
                contentDescription = "参数与设置",
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraModeStrip(
    currentMode: RoiToolMode,
    hasRois: Boolean,
    onSelectMode: (RoiToolMode) -> Unit,
    onClearRois: () -> Unit
) {
    val selectedIndex = RoiToolMode.entries.indexOf(currentMode).coerceAtLeast(0)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SecondaryTabRow(
            selectedTabIndex = selectedIndex,
            modifier = Modifier.weight(1f),
            containerColor = Color.Transparent,
            contentColor = ThermalTextPrimary,
            divider = {},
            indicator = {
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(selectedIndex, matchContentSize = true),
                    height = 2.5.dp,
                    color = ThermalTextPrimary
                )
            }
        ) {
            RoiToolMode.entries.forEach { mode ->
                val selected = currentMode == mode
                Tab(
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                    selectedContentColor = ThermalTextPrimary,
                    unselectedContentColor = ThermalTextSecondary,
                    text = {
                        Text(
                            text = mode.label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = hasRois,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut()
        ) {
            OutlinedIconButton(
                onClick = onClearRois,
                modifier = Modifier.size(34.dp),
                colors = IconButtonDefaults.outlinedIconButtonColors(
                    containerColor = ThermalSurface,
                    contentColor = ThermalTextPrimary
                ),
                border = BorderStroke(1.dp, ThermalBorder)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "清除全部测温标注",
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun CameraBottomBar(
    uiState: ThermalUiState,
    onGallery: () -> Unit,
    onTogglePause: () -> Unit,
    onCapture: () -> Unit,
    onFfc: () -> Unit,
    onPalette: () -> Unit
) {
    val shutterInteraction = remember { MutableInteractionSource() }
    val shutterPressed by shutterInteraction.collectIsPressedAsState()
    val shutterScale by animateFloatAsState(
        targetValue = if (shutterPressed) 0.90f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "shutter_scale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NativeCircleAction(Icons.Outlined.PhotoLibrary, "相册", onClick = onGallery)
        NativeCircleAction(
            icon = if (uiState.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
            label = if (uiState.isPaused) "继续" else "冻结",
            active = uiState.isPaused,
            onClick = onTogglePause
        )

        // 中央弹簧按压实体快门键
        Box(
            modifier = Modifier
                .size(68.dp)
                .scale(shutterScale)
                .clip(CircleShape)
                .border(3.dp, ThermalTextPrimary, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .background(ThermalTextPrimary)
                .clickable(
                    interactionSource = shutterInteraction,
                    indication = null,
                    onClick = onCapture
                )
        )

        // FFC 快门校准原生按钮
        Column(
            modifier = Modifier.width(52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OutlinedIconButton(
                onClick = onFfc,
                modifier = Modifier.size(44.dp),
                colors = IconButtonDefaults.outlinedIconButtonColors(
                    containerColor = ThermalSurface,
                    contentColor = if (uiState.isFfcRunning) ThermalShutterAccent else ThermalTextPrimary
                ),
                border = BorderStroke(
                    width = if (uiState.isFfcRunning) 1.5.dp else 1.dp,
                    color = if (uiState.isFfcRunning) ThermalShutterAccent else ThermalBorder
                )
            ) {
                Text(
                    text = "FFC",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Text(
                text = "校准",
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = if (uiState.isFfcRunning) ThermalShutterAccent else ThermalTextSecondary
            )
        }

        NativeCircleAction(Icons.Outlined.Palette, uiState.palette.displayName, onClick = onPalette)
    }
}

@Composable
private fun NativeCircleAction(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(52.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (active) {
            FilledIconButton(
                onClick = onClick,
                modifier = Modifier.size(44.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = ThermalTextPrimary,
                    contentColor = Color.White
                )
            ) {
                Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(20.dp))
            }
        } else {
            OutlinedIconButton(
                onClick = onClick,
                modifier = Modifier.size(44.dp),
                colors = IconButtonDefaults.outlinedIconButtonColors(
                    containerColor = ThermalSurface,
                    contentColor = ThermalTextPrimary
                ),
                border = BorderStroke(1.dp, ThermalBorder)
            ) {
                Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(20.dp))
            }
        }
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) ThermalTextPrimary else ThermalTextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun DisconnectedCard(
    connectionState: ConnectionState,
    onScanUsb: () -> Unit,
    onStartDemo: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = androidx.compose.material3.CardDefaults.elevatedCardColors(containerColor = ThermalSurface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(ThermalBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Usb,
                    contentDescription = null,
                    tint = ThermalTextPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text("等待连接 OTG 热成像摄像头", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
            Text(
                text = "支持巨哥 Magnity Core / Mx 系列 (VID 0x833C)\n请插入 Type-C OTG 摄像头并授予 USB 权限",
                fontSize = 12.sp,
                color = ThermalTextSecondary
            )

            when (connectionState) {
                is ConnectionState.Connecting -> {
                    CircularProgressIndicator(color = ThermalAccent, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                    Text(connectionState.step, fontSize = 12.sp, color = ThermalAccent)
                }
                is ConnectionState.DownloadingCali -> {
                    LinearProgressIndicator(
                        progress = { connectionState.progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = ThermalAccent
                    )
                    Text(
                        "首次初始化：下载校准表 (${connectionState.downloadedBytes / 1024} / ${connectionState.totalBytes / 1024} KB)",
                        fontSize = 12.sp,
                        color = ThermalAccent
                    )
                }
                is ConnectionState.Error -> {
                    Text(connectionState.message, fontSize = 12.sp, color = ThermalHotRed)
                }
                is ConnectionState.RequestingPermission -> {
                    Text("请在系统弹窗中授予 USB 权限", fontSize = 12.sp, color = ThermalAccent)
                }
                else -> Unit
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onScanUsb,
                    colors = ButtonDefaults.buttonColors(containerColor = ThermalTextPrimary)
                ) {
                    Text("扫描 USB 设备", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = onStartDemo) {
                    Text("模拟热源体验", color = ThermalTextPrimary)
                }
            }
        }
    }
}
