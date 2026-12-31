package com.thermalscope.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.thermalscope.app.R
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.protocol.HikmicroHardwareOsdConfig
import com.thermalscope.app.protocol.HikmicroMeasurementMode
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.storage.ThermalPreferences
import com.thermalscope.app.thermal.FusionAlignment
import com.thermalscope.app.thermal.FusionDistance
import com.thermalscope.app.thermal.RoiToolMode
import com.thermalscope.app.ui.ActiveSheet
import com.thermalscope.app.ui.AppScreen
import com.thermalscope.app.ui.ThermalUiState
import com.thermalscope.app.ui.ThermalViewModel
import com.thermalscope.app.ui.components.DiagnosticsSheet
import com.thermalscope.app.ui.components.PaletteSheet
import com.thermalscope.app.ui.components.ThermalCanvasView
import com.thermalscope.app.ui.components.UnifiedSettingsSheet
import com.thermalscope.app.ui.components.VisibleCamera
import com.thermalscope.app.ui.components.VisibleFrame
import com.thermalscope.app.ui.labelRes
import com.thermalscope.app.ui.str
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
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val flashAlpha = remember { Animatable(0f) }
    val snackbarHostState = remember { SnackbarHostState() }
    val frame = uiState.renderedFrame
    val isHikHwOsd = uiState.isHikmicroActive &&
        uiState.hikmicroMeasurementMode == HikmicroMeasurementMode.HARDWARE_OSD
    var fusionEnabled by rememberSaveable { mutableStateOf(false) }
    var thermalOpacity by rememberSaveable { mutableFloatStateOf(0.55f) }
    val canFuse = frame != null && !isHikHwOsd && uiState.currentScreen == AppScreen.LIVE
    val preferences = remember(context.applicationContext) { ThermalPreferences(context.applicationContext) }
    val orientation = LocalConfiguration.current.orientation
    val displayRotation = LocalView.current.display?.rotation
    val imageSettings = uiState.hikmicroImageSettings
    val sourceId = if (uiState.isDemoMode) "demo" else uiState.thermalSourceId
    val profile = "$sourceId/$orientation/$displayRotation/${frame?.width}x${frame?.height}/" +
        "${uiState.transform.normalized()}/${imageSettings.imageFlipStyle}/${imageSettings.corridorRotate}"
    var visibleFrame by remember(profile) { mutableStateOf<VisibleFrame?>(null) }
    var distance by rememberSaveable { mutableStateOf(FusionDistance.FAR) }
    var alignment by remember(profile, distance) { mutableStateOf(preferences.loadFusionAlignment(profile, distance)) }
    var calibrationDraft by remember(profile, distance) { mutableStateOf<FusionAlignment?>(null) }
    val activeDraft = calibrationDraft.takeIf { canFuse && fusionEnabled }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        fusionEnabled = granted
        if (!granted) viewModel.showBannerRes(R.string.msg_fusion_permission)
    }
    var pendingCapture by remember { mutableStateOf<(() -> Unit)?>(null) }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val capture = pendingCapture
        pendingCapture = null
        if (granted) capture?.invoke() else viewModel.showBannerRes(R.string.msg_photo_storage_permission)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (!uiState.isPaused) visibleFrame = null
    }
    LaunchedEffect(canFuse, fusionEnabled) {
        if (!canFuse || !fusionEnabled) {
            visibleFrame = null
            calibrationDraft = null
        }
    }
    if (canFuse && fusionEnabled && !uiState.isPaused) {
        VisibleCamera(
            onFrame = { visibleFrame = it },
            onUnavailable = {
                fusionEnabled = false
                viewModel.showBannerRes(R.string.msg_fusion_camera_unavailable)
            }
        )
    }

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
    BackHandler(enabled = activeDraft != null && uiState.activeSheet == ActiveSheet.NONE) {
        calibrationDraft = null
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
            MinimalTopBar(
                uiState = uiState,
                onOpenDiagnostics = { viewModel.setActiveSheet(ActiveSheet.DIAGNOSTICS) },
                onOpenSettings = { viewModel.setActiveSheet(ActiveSheet.PARAMS) }
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (frame != null) {
                    ThermalCanvasView(
                        frame = frame,
                        palette = uiState.palette,
                        unit = uiState.unit,
                        showMaxMinTrace = !isHikHwOsd && activeDraft == null && uiState.showMaxMinTrace,
                        showCenterCross = !isHikHwOsd && activeDraft == null && uiState.showCenterCross,
                        showTempOverlayChrome = !isHikHwOsd && activeDraft == null,
                        roiToolMode = if (activeDraft != null || (isHikHwOsd && uiState.roiToolMode != RoiToolMode.SPOT)) RoiToolMode.NONE else uiState.roiToolMode,
                        roiMeasurements = if (activeDraft == null) uiState.roiMeasurements else emptyList(),
                        visibleFrame = visibleFrame?.bitmap.takeIf { canFuse && fusionEnabled },
                        thermalOpacity = if (activeDraft == null) thermalOpacity else 0.55f,
                        fusionAlignment = activeDraft ?: alignment ?: FusionAlignment(),
                        onCalibrateFusion = if (activeDraft == null) null else { updated -> calibrationDraft = updated },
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

                    if (flashAlpha.value > 0.01f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(26.dp))
                                .background(Color.White.copy(alpha = flashAlpha.value))
                        )
                    }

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
                                            contentDescription = str(R.string.cd_delete_roi),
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
                            Text(str(R.string.badge_alarm), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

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
                                text = str(if (uiState.isFfcRunning) R.string.badge_ffc_running else R.string.badge_frozen),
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

            val isHikHwOsdBar = uiState.isHikmicroActive &&
                uiState.hikmicroMeasurementMode == HikmicroMeasurementMode.HARDWARE_OSD
            if (isHikHwOsdBar) {
                HikmicroHardwareOsdQuickBar(
                    config = uiState.hikmicroOsdConfig,
                    onUpdateConfig = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.updateHikmicroOsdConfig(next)
                    }
                )
            }
            if (activeDraft == null) CameraModeStrip(
                currentMode = uiState.roiToolMode,
                availableModes = if (isHikHwOsdBar) listOf(RoiToolMode.NONE, RoiToolMode.SPOT) else RoiToolMode.entries,
                hasRois = uiState.rois.isNotEmpty(),
                onSelectMode = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setRoiToolMode(it)
                },
                onClearRois = viewModel::clearAllRois
            )

            if (activeDraft != null) {
                Text(str(if (distance == FusionDistance.FAR) R.string.fusion_align_far_hint else R.string.fusion_align_near_hint))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { calibrationDraft = null }) {
                        Text(str(R.string.fusion_cancel_alignment))
                    }
                    Button(onClick = {
                        preferences.saveFusionAlignment(profile, distance, activeDraft)
                        alignment = activeDraft
                        calibrationDraft = null
                    }) {
                        Text(str(R.string.fusion_save_alignment))
                    }
                }
            } else if (canFuse) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(onClick = {
                        if (fusionEnabled) {
                            fusionEnabled = false
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            fusionEnabled = true
                        } else {
                            cameraPermission.launch(Manifest.permission.CAMERA)
                        }
                    }) {
                        Text(str(if (fusionEnabled) R.string.action_fusion_off else R.string.action_fusion_on))
                    }
                    if (fusionEnabled) {
                        val opacityLabel = str(R.string.label_fusion_opacity)
                        Slider(
                            value = thermalOpacity,
                            onValueChange = { thermalOpacity = it },
                            modifier = Modifier.weight(1f).semantics { contentDescription = opacityLabel }
                        )
                    }
                }
                if (fusionEnabled) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = distance == FusionDistance.FAR,
                            onClick = { distance = FusionDistance.FAR },
                            label = { Text(str(R.string.fusion_far)) }
                        )
                        FilterChip(
                            selected = distance == FusionDistance.NEAR,
                            onClick = { distance = FusionDistance.NEAR },
                            label = { Text(str(R.string.fusion_near)) }
                        )
                        OutlinedButton(
                            enabled = visibleFrame != null && !uiState.isPaused,
                            onClick = { calibrationDraft = alignment ?: FusionAlignment() }
                        ) {
                            Text(str(if (alignment == null) R.string.fusion_align else R.string.fusion_realign))
                        }
                    }
                }
            }

            if (activeDraft == null) CameraBottomBar(
                uiState = uiState,
                onGallery = { viewModel.navigateTo(AppScreen.GALLERY) },
                onTogglePause = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (!uiState.isPaused && visibleFrame?.isRecent() != true) visibleFrame = null
                    viewModel.togglePause()
                },
                onCapture = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val capture: (() -> Unit)? = if (canFuse && fusionEnabled) {
                        val visible = visibleFrame
                        if (visible == null || (!uiState.isPaused && !visible.isRecent())) {
                            viewModel.showBannerRes(R.string.msg_fusion_wait_camera)
                            null
                        } else {
                            val captureAlignment = alignment ?: FusionAlignment()
                            val captureOpacity = thermalOpacity
                            val savePair = {
                                viewModel.captureFusionSnapshot(uiState, visible.bitmap, captureAlignment, captureOpacity)
                            }
                            savePair
                        }
                    } else viewModel::captureSnapshot

                    if (capture != null) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                        ) {
                            pendingCapture = capture
                            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            capture()
                        }
                    }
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
            isHikmicroActive = uiState.isHikmicroActive,
            currentHikmicroPalette = uiState.hikmicroHardwarePalette,
            onSelectHikmicroPalette = viewModel::setHikmicroHardwarePalette,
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
            onSetLanguage = viewModel::setLanguage,
            onSetHikmicroMeasurementMode = viewModel::setHikmicroMeasurementMode,
            onUpdateHikmicroOsdConfig = viewModel::updateHikmicroOsdConfig,
            onUpdateHikmicroImageSettings = viewModel::updateHikmicroImageSettings,
            onOpenDiagnostics = { viewModel.setActiveSheet(ActiveSheet.DIAGNOSTICS) },
            onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
        )
        ActiveSheet.DIAGNOSTICS -> DiagnosticsSheet(
            uiState = uiState,
            onScanUsb = onScanUsb,
            onToggleDemo = {
                if (uiState.isDemoMode) viewModel.stopDemoMode() else viewModel.startDemoMode()
            },
            onCopyLogs = viewModel::copyDebugLogs,
            onShareLogs = { viewModel.exportAndShareDebugLogs(context) },
            onClearLogs = viewModel::clearLogs,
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
                            else -> if (uiState.isDemoMode) str(R.string.mode_demo) else str(R.string.app_name)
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
                contentDescription = str(R.string.cd_settings),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun HikmicroHardwareOsdQuickBar(
    config: HikmicroHardwareOsdConfig,
    onUpdateConfig: (HikmicroHardwareOsdConfig) -> Unit
) {
    val items = buildList {
        add(Triple("最高温", config.showMax) { onUpdateConfig(config.copy(showMax = !config.showMax)) })
        add(Triple("最低温", config.showMin) { onUpdateConfig(config.copy(showMin = !config.showMin)) })
        add(Triple("中心点测温", config.showCenter) { onUpdateConfig(config.copy(showCenter = !config.showCenter)) })
        add(Triple("平均温", config.showAvg) { onUpdateConfig(config.copy(showAvg = !config.showAvg)) })
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (label, active, onClick) ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) ThermalAccent.copy(alpha = 0.14f) else ThermalSurface)
                    .border(
                        width = if (active) 1.5.dp else 1.dp,
                        color = if (active) ThermalAccent else ThermalBorder,
                        shape = RoundedCornerShape(999.dp)
                    )
                    .clickable { onClick() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (active) "✓ $label" else label,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) ThermalAccent else ThermalTextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraModeStrip(
    currentMode: RoiToolMode,
    availableModes: List<RoiToolMode> = RoiToolMode.entries,
    hasRois: Boolean,
    onSelectMode: (RoiToolMode) -> Unit,
    onClearRois: () -> Unit
) {
    val selectedIndex = availableModes.indexOf(currentMode).coerceAtLeast(0)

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
            availableModes.forEach { mode ->
                val selected = currentMode == mode
                Tab(
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                    selectedContentColor = ThermalTextPrimary,
                    unselectedContentColor = ThermalTextSecondary,
                    text = {
                        Text(
                            text = str(mode.labelRes()),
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
                    contentDescription = str(R.string.cd_clear_rois),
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
    val shutterLabel = str(R.string.cd_capture)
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
        NativeCircleAction(Icons.Outlined.PhotoLibrary, str(R.string.action_gallery), onClick = onGallery)
        NativeCircleAction(
            icon = if (uiState.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
            label = str(if (uiState.isPaused) R.string.action_resume else R.string.action_freeze),
            active = uiState.isPaused,
            onClick = onTogglePause
        )

        Box(
            modifier = Modifier
                .size(68.dp)
                .scale(shutterScale)
                .clip(CircleShape)
                .border(3.dp, ThermalTextPrimary, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .background(ThermalTextPrimary)
                .semantics { contentDescription = shutterLabel }
                .clickable(
                    interactionSource = shutterInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onCapture
                )
        )

        Column(
            modifier = Modifier.width(56.dp),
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
                text = str(R.string.action_calibrate),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = if (uiState.isFfcRunning) ThermalShutterAccent else ThermalTextSecondary,
                maxLines = 1
            )
        }

        val paletteLabel = if (uiState.isHikmicroActive) {
            uiState.hikmicroHardwarePalette.displayNameZh
        } else {
            str(uiState.palette.labelRes())
        }
        NativeCircleAction(Icons.Outlined.Palette, paletteLabel, onClick = onPalette)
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
        modifier = Modifier.width(56.dp),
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
        colors = CardDefaults.elevatedCardColors(containerColor = ThermalSurface)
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
            Text(str(R.string.waiting_otg_title), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ThermalTextPrimary)
            Text(
                text = str(R.string.waiting_otg_desc),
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
                        str(R.string.downloading_cali_progress, connectionState.downloadedBytes / 1024, connectionState.totalBytes / 1024),
                        fontSize = 12.sp,
                        color = ThermalAccent
                    )
                }
                is ConnectionState.Error -> {
                    Text(connectionState.message, fontSize = 12.sp, color = ThermalHotRed)
                }
                is ConnectionState.RequestingPermission -> {
                    Text(str(R.string.grant_usb_prompt), fontSize = 12.sp, color = ThermalAccent)
                }
                else -> Unit
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onScanUsb,
                    colors = ButtonDefaults.buttonColors(containerColor = ThermalTextPrimary)
                ) {
                    Text(str(R.string.btn_scan_usb), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = onStartDemo) {
                    Text(str(R.string.btn_try_demo), color = ThermalTextPrimary)
                }
            }
        }
    }
}
