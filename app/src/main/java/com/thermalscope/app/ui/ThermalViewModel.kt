package com.thermalscope.app.ui

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thermalscope.app.R
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.protocol.DemoThermalSource
import com.thermalscope.app.protocol.MagnityUsbDriver
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.storage.ThermalMediaStore
import com.thermalscope.app.storage.ThermalPreferences
import com.thermalscope.app.thermal.AlarmConfig
import com.thermalscope.app.thermal.CapturedPhoto
import com.thermalscope.app.thermal.CorrectionParams
import com.thermalscope.app.thermal.EnhancementConfig
import com.thermalscope.app.thermal.ImageTransform
import com.thermalscope.app.thermal.RenderedThermalFrame
import com.thermalscope.app.thermal.RoiCalculator
import com.thermalscope.app.thermal.RoiMeasurement
import com.thermalscope.app.thermal.RoiShape
import com.thermalscope.app.thermal.RoiToolMode
import com.thermalscope.app.thermal.TemperatureUnit
import com.thermalscope.app.thermal.ThermalPalette
import com.thermalscope.app.thermal.ThermalRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

enum class ActiveSheet {
    NONE, PALETTE, PARAMS, ENHANCEMENT, DIAGNOSTICS
}

enum class AppScreen {
    LIVE, GALLERY
}

data class ThermalUiState(
    val currentScreen: AppScreen = AppScreen.LIVE,
    val activeSheet: ActiveSheet = ActiveSheet.NONE,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val isDemoMode: Boolean = false,
    val isPaused: Boolean = false,
    val isFfcRunning: Boolean = false,
    val autoFfcMinutes: Int = -1, // -1=智能自动(温漂+帧数+预热), 0=仅手动, 3=每3分钟, 5=每5分钟
    val language: AppLanguage = AppLanguage.SYSTEM,
    val palette: ThermalPalette = ThermalPalette.IRON_BOW,
    val unit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val correction: CorrectionParams = CorrectionParams(),
    val enhancement: EnhancementConfig = EnhancementConfig(),
    val transform: ImageTransform = ImageTransform(),
    val alarm: AlarmConfig = AlarmConfig(),
    val isAlarmTriggered: Boolean = false,
    val showMaxMinTrace: Boolean = true,
    val showCenterCross: Boolean = true,
    val roiToolMode: RoiToolMode = RoiToolMode.NONE,
    val rois: List<RoiShape> = emptyList(),
    val roiMeasurements: List<RoiMeasurement> = emptyList(),
    val renderedFrame: RenderedThermalFrame? = null,
    val fps: Float = 0f,
    val statusBanner: String? = null,
    val captureFlashTick: Long = 0L,
    val galleryPhotos: List<CapturedPhoto> = emptyList(),
    val protocolLogs: List<String> = emptyList()
)

class ThermalViewModel(application: Application) : AndroidViewModel(application) {

    val driver = MagnityUsbDriver(application)
    private val prefs = ThermalPreferences(application)

    private val _uiState = MutableStateFlow(
        ThermalUiState(
            palette = prefs.loadPalette(),
            unit = prefs.loadUnit(),
            correction = prefs.loadCorrection(),
            transform = prefs.loadTransform(),
            alarm = prefs.loadAlarm(),
            showMaxMinTrace = prefs.loadShowMaxMin(),
            showCenterCross = prefs.loadShowCenter(),
            autoFfcMinutes = prefs.loadAutoFfcMinutes(),
            language = AppLanguage.fromCode(prefs.loadLanguageCode())
        )
    )
    val uiState: StateFlow<ThermalUiState> = _uiState.asStateFlow()

    private var demoJob: Job? = null
    private var bannerJob: Job? = null
    private var autoFfcJob: Job? = null
    private var lastFrameTimes = ArrayDeque<Long>(30)
    private var lastAlarmVibrateMs = 0L

    private var latestRawTempsC: FloatArray? = null
    private var latestSrcW: Int = 0
    private var latestSrcH: Int = 0
    private var latestFpaTempC: Float = 25f
    private var latestShutterTempC: Float = 25f
    private var latestFrameIndex: Int = 0

    init {
        driver.smartAutoFfcEnabled = (_uiState.value.autoFfcMinutes == -1)
        viewModelScope.launch {
            driver.connectionState.collect { state ->
                _uiState.update { it.copy(connectionState = state) }
                if (state is ConnectionState.Streaming) {
                    stopDemoMode()
                    restartAutoFfcTimer()
                } else {
                    autoFfcJob?.cancel()
                }
            }
        }
        viewModelScope.launch {
            driver.isFfcRunning.collect { running ->
                _uiState.update { it.copy(isFfcRunning = running) }
            }
        }
        viewModelScope.launch {
            driver.protocolLogs.collect { logs ->
                _uiState.update { it.copy(protocolLogs = logs) }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            driver.rawFrames.collect { rawFrame ->
                val st = _uiState.value
                if (st.isPaused) return@collect
                val caliTable = (st.connectionState as? ConnectionState.Streaming)?.caliTable
                val tempsC = PlanckRadiometry.rawFrameToCelsius(
                    frame = rawFrame,
                    shutterBaseline = driver.shutterBaseline.value,
                    caliTable = caliTable,
                    correctionParams = st.correction
                )
                processTemperatureFrame(
                    tempsC = tempsC,
                    srcW = rawFrame.width,
                    srcH = rawFrame.height,
                    fpaTempC = rawFrame.fpaTempMilliC / 1000f,
                    shutterTempC = rawFrame.shutterTempMilliC / 1000f,
                    frameIndex = rawFrame.frameIndex
                )
            }
        }
        refreshGallery()
    }

    private fun restartAutoFfcTimer() {
        autoFfcJob?.cancel()
        val minutes = _uiState.value.autoFfcMinutes
        if (minutes <= 0) return
        autoFfcJob = viewModelScope.launch {
            while (isActive) {
                delay(minutes * 60_000L)
                if (_uiState.value.connectionState is ConnectionState.Streaming && !_uiState.value.isPaused) {
                    driver.triggerFfc()
                }
            }
        }
    }

    fun setAutoFfcMinutes(minutes: Int) {
        prefs.saveAutoFfcMinutes(minutes)
        driver.smartAutoFfcEnabled = (minutes == -1)
        _uiState.update { it.copy(autoFfcMinutes = minutes) }
        restartAutoFfcTimer()
    }

    fun setLanguage(language: AppLanguage) {
        prefs.saveLanguageCode(language.code)
        _uiState.update { it.copy(language = language) }
    }

    private fun appStr(@StringRes id: Int, vararg args: Any): String {
        val ctx = getApplication<Application>().localizedContext(_uiState.value.language)
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    fun showBannerRes(@StringRes id: Int, vararg args: Any) {
        showBanner(appStr(id, *args))
    }

    fun onUsbDeviceReady(device: UsbDevice) {
        stopDemoMode()
        driver.connect(device)
    }

    fun onUsbDetached(device: UsbDevice) {
        if (driver.isSupportedDevice(device)) {
            driver.log("USB detached: ${device.deviceName}")
            driver.disconnect()
            showBannerRes(R.string.msg_usb_detached)
        }
    }

    fun startDemoMode() {
        if (demoJob?.isActive == true) return
        driver.disconnect()
        driver.log("启动内置模拟热源 (256x192 @ 25Hz)")
        _uiState.update { it.copy(isDemoMode = true, isPaused = false) }
        demoJob = viewModelScope.launch(Dispatchers.Default) {
            DemoThermalSource.streamFrames().collect { (temps, idx) ->
                if (!_uiState.value.isPaused) {
                    val corrected = if (_uiState.value.correction.emissivity < 0.999f) {
                        FloatArray(temps.size) { i ->
                            PlanckRadiometry.fixTemperature(temps[i], _uiState.value.correction)
                        }
                    } else {
                        temps
                    }
                    processTemperatureFrame(
                        tempsC = corrected,
                        srcW = DemoThermalSource.DEMO_WIDTH,
                        srcH = DemoThermalSource.DEMO_HEIGHT,
                        fpaTempC = 31.4f,
                        shutterTempC = 32.1f,
                        frameIndex = idx
                    )
                }
            }
        }
    }

    fun stopDemoMode() {
        demoJob?.cancel()
        demoJob = null
        _uiState.update { it.copy(isDemoMode = false) }
    }

    private fun processTemperatureFrame(
        tempsC: FloatArray,
        srcW: Int,
        srcH: Int,
        fpaTempC: Float,
        shutterTempC: Float,
        frameIndex: Int
    ) {
        latestRawTempsC = tempsC
        latestSrcW = srcW
        latestSrcH = srcH
        latestFpaTempC = fpaTempC
        latestShutterTempC = shutterTempC
        latestFrameIndex = frameIndex

        val now = System.currentTimeMillis()
        lastFrameTimes.addLast(now)
        while (lastFrameTimes.size > 20) lastFrameTimes.removeFirst()
        val fps = if (lastFrameTimes.size >= 2) {
            val dt = (lastFrameTimes.last() - lastFrameTimes.first()).coerceAtLeast(1L)
            (lastFrameTimes.size - 1) * 1000f / dt
        } else 0f

        renderLatestFrame(fpsOverride = fps)
    }

    private fun renderLatestFrame(fpsOverride: Float? = null) {
        val temps = latestRawTempsC ?: return
        val st = _uiState.value
        val rendered = ThermalRenderer.render(
            rawTempsC = temps,
            srcWidth = latestSrcW,
            srcHeight = latestSrcH,
            palette = st.palette,
            enhancement = st.enhancement,
            transform = st.transform,
            fpaTempC = latestFpaTempC,
            shutterTempC = latestShutterTempC,
            frameIndex = latestFrameIndex
        )
        val measurements = RoiCalculator.measureAll(st.rois, rendered.temperaturesC, rendered.width, rendered.height)
        val alarmTriggered = st.alarm.enabled &&
            (rendered.stats.maxTempC >= st.alarm.highThresholdC || rendered.stats.minTempC <= st.alarm.lowThresholdC)

        if (alarmTriggered && st.alarm.vibrateOnAlarm) {
            val now = System.currentTimeMillis()
            if (now - lastAlarmVibrateMs > 2000L) {
                lastAlarmVibrateMs = now
                triggerAlarmVibration()
            }
        }

        _uiState.update {
            it.copy(
                renderedFrame = rendered,
                roiMeasurements = measurements,
                fps = fpsOverride ?: it.fps,
                isAlarmTriggered = alarmTriggered
            )
        }
    }

    fun togglePause() {
        _uiState.update { it.copy(isPaused = !it.isPaused) }
    }

    fun triggerFfc() {
        if (_uiState.value.isDemoMode) {
            showBannerRes(R.string.msg_demo_ffc_done)
            return
        }
        driver.triggerFfc()
        showBannerRes(R.string.msg_ffc_running)
    }

    fun setPalette(palette: ThermalPalette) {
        prefs.savePalette(palette)
        _uiState.update { it.copy(palette = palette) }
        if (_uiState.value.isPaused) viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun setUnit(unit: TemperatureUnit) {
        prefs.saveUnit(unit)
        _uiState.update { it.copy(unit = unit) }
    }

    fun updateCorrection(params: CorrectionParams) {
        prefs.saveCorrection(params)
        _uiState.update { it.copy(correction = params) }
    }

    fun updateEnhancement(config: EnhancementConfig) {
        _uiState.update { it.copy(enhancement = config) }
        if (_uiState.value.isPaused) viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun updateAlarm(config: AlarmConfig) {
        prefs.saveAlarm(config)
        _uiState.update { it.copy(alarm = config) }
    }

    fun rotate90() {
        val next = _uiState.value.transform.copy(rotationDegrees = (_uiState.value.transform.rotationDegrees + 90) % 360)
        prefs.saveTransform(next)
        _uiState.update { it.copy(transform = next) }
        if (_uiState.value.isPaused) viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun toggleFlipHorizontal() {
        val next = _uiState.value.transform.copy(flipHorizontal = !_uiState.value.transform.flipHorizontal)
        prefs.saveTransform(next)
        _uiState.update { it.copy(transform = next) }
        if (_uiState.value.isPaused) viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun toggleFlipVertical() {
        val next = _uiState.value.transform.copy(flipVertical = !_uiState.value.transform.flipVertical)
        prefs.saveTransform(next)
        _uiState.update { it.copy(transform = next) }
        if (_uiState.value.isPaused) viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun toggleMaxMinTrace() {
        val next = !_uiState.value.showMaxMinTrace
        prefs.saveShowMaxMin(next)
        _uiState.update { it.copy(showMaxMinTrace = next) }
    }

    fun toggleCenterCross() {
        val next = !_uiState.value.showCenterCross
        prefs.saveShowCenter(next)
        _uiState.update { it.copy(showCenterCross = next) }
    }

    fun setRoiToolMode(mode: RoiToolMode) {
        _uiState.update { it.copy(roiToolMode = mode) }
    }

    fun addRoi(shape: RoiShape) {
        _uiState.update { st ->
            if (st.rois.size >= 8) st else st.copy(rois = st.rois + shape)
        }
        viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun createSpotRoi(nx: Float, ny: Float) {
        val count = _uiState.value.rois.count { it is RoiShape.Spot } + 1
        addRoi(RoiShape.Spot(UUID.randomUUID().toString(), "P$count", nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f)))
    }

    fun createLineRoi(nx1: Float, ny1: Float, nx2: Float, ny2: Float) {
        val count = _uiState.value.rois.count { it is RoiShape.Line } + 1
        addRoi(
            RoiShape.Line(
                id = UUID.randomUUID().toString(),
                label = "L$count",
                nx1 = nx1.coerceIn(0f, 1f),
                ny1 = ny1.coerceIn(0f, 1f),
                nx2 = nx2.coerceIn(0f, 1f),
                ny2 = ny2.coerceIn(0f, 1f)
            )
        )
    }

    fun createRectRoi(left: Float, top: Float, right: Float, bottom: Float) {
        val count = _uiState.value.rois.count { it is RoiShape.Rect } + 1
        addRoi(
            RoiShape.Rect(
                id = UUID.randomUUID().toString(),
                label = "R$count",
                left = minOf(left, right).coerceIn(0f, 1f),
                top = minOf(top, bottom).coerceIn(0f, 1f),
                right = maxOf(left, right).coerceIn(0f, 1f),
                bottom = maxOf(top, bottom).coerceIn(0f, 1f)
            )
        )
    }

    fun removeRoi(id: String) {
        _uiState.update { st -> st.copy(rois = st.rois.filterNot { it.id == id }) }
        viewModelScope.launch(Dispatchers.Default) { renderLatestFrame() }
    }

    fun clearAllRois() {
        _uiState.update { it.copy(rois = emptyList(), roiMeasurements = emptyList()) }
    }

    fun setActiveSheet(sheet: ActiveSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
    }

    fun navigateTo(screen: AppScreen) {
        _uiState.update { it.copy(currentScreen = screen, activeSheet = ActiveSheet.NONE) }
        if (screen == AppScreen.GALLERY) {
            refreshGallery()
        }
    }

    fun captureSnapshot() {
        val st = _uiState.value
        val frame = st.renderedFrame
        if (frame == null) {
            showBannerRes(R.string.msg_no_frame)
            return
        }
        // 触发相机快门白闪动效
        _uiState.update { it.copy(captureFlashTick = System.currentTimeMillis()) }
        viewModelScope.launch {
            val uri = ThermalMediaStore.saveThermalSnapshot(
                context = getApplication(),
                frame = frame,
                palette = st.palette,
                unit = st.unit,
                roiMeasurements = st.roiMeasurements,
                emissivity = st.correction.emissivity
            )
            if (uri != null) {
                showBannerRes(R.string.msg_saved_ok)
                refreshGallery()
            } else {
                showBannerRes(R.string.msg_save_failed)
            }
        }
    }

    fun refreshGallery() {
        viewModelScope.launch {
            val photos = ThermalMediaStore.loadGalleryPhotos(getApplication())
            _uiState.update { it.copy(galleryPhotos = photos) }
        }
    }

    fun deletePhoto(photo: CapturedPhoto, onNeedsApproval: (android.content.IntentSender) -> Unit = {}) {
        viewModelScope.launch {
            when (val res = ThermalMediaStore.deletePhoto(getApplication(), photo.uri)) {
                ThermalMediaStore.DeleteResult.Deleted -> {
                    _uiState.update { st -> st.copy(galleryPhotos = st.galleryPhotos.filterNot { it.id == photo.id }) }
                    showBannerRes(R.string.msg_deleted_ok, photo.name)
                    refreshGallery()
                }
                is ThermalMediaStore.DeleteResult.NeedsUserApproval -> {
                    onNeedsApproval(res.intentSender)
                }
                ThermalMediaStore.DeleteResult.Failed -> {
                    showBannerRes(R.string.msg_delete_failed)
                    refreshGallery()
                }
            }
        }
    }

    fun showBanner(msg: String) {
        bannerJob?.cancel()
        _uiState.update { it.copy(statusBanner = msg) }
        bannerJob = viewModelScope.launch {
            delay(2600L)
            _uiState.update { it.copy(statusBanner = null) }
        }
    }

    fun clearBanner() {
        bannerJob?.cancel()
        _uiState.update { it.copy(statusBanner = null) }
    }

    private fun triggerAlarmVibration() {
        try {
            val app = getApplication<Application>()
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr = app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                mgr.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    override fun onCleared() {
        super.onCleared()
        autoFfcJob?.cancel()
        stopDemoMode()
        driver.disconnect()
    }
}
