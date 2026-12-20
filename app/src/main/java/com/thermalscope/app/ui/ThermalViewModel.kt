package com.thermalscope.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thermalscope.app.R
import com.thermalscope.app.protocol.ConnectionState
import com.thermalscope.app.protocol.DemoThermalSource
import com.thermalscope.app.protocol.HikmicroUsbDriver
import com.thermalscope.app.protocol.MagnityUsbDriver
import com.thermalscope.app.protocol.PlanckRadiometry
import com.thermalscope.app.storage.ThermalMediaStore
import com.thermalscope.app.storage.ThermalPreferences
import android.graphics.Bitmap
import android.graphics.Matrix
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
import com.thermalscope.app.thermal.ThermalFrameStats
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
    val hikmicroDriver = HikmicroUsbDriver(application)
    private val prefs = ThermalPreferences(application)

    private enum class ActiveCameraVendor { NONE, MAGNITY, HIKMICRO }
    @Volatile
    private var activeVendor: ActiveCameraVendor = ActiveCameraVendor.NONE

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
    @Volatile
    private var lastHikmicroP2pMs: Long = 0L

    init {
        driver.smartAutoFfcEnabled = (_uiState.value.autoFfcMinutes == -1)
        viewModelScope.launch {
            driver.connectionState.collect { state ->
                if (activeVendor != ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(connectionState = state) }
                    if (state is ConnectionState.Streaming) {
                        stopDemoMode()
                        restartAutoFfcTimer()
                    } else {
                        autoFfcJob?.cancel()
                    }
                }
            }
        }
        viewModelScope.launch {
            hikmicroDriver.connectionState.collect { state ->
                if (activeVendor == ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(connectionState = state) }
                    if (state is ConnectionState.Streaming) {
                        stopDemoMode()
                        restartAutoFfcTimer()
                    } else {
                        autoFfcJob?.cancel()
                    }
                }
            }
        }
        viewModelScope.launch {
            driver.isFfcRunning.collect { running ->
                if (activeVendor != ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(isFfcRunning = running) }
                }
            }
        }
        viewModelScope.launch {
            hikmicroDriver.isFfcRunning.collect { running ->
                if (activeVendor == ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(isFfcRunning = running) }
                }
            }
        }
        viewModelScope.launch {
            driver.protocolLogs.collect { logs ->
                if (activeVendor != ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(protocolLogs = logs) }
                }
            }
        }
        viewModelScope.launch {
            hikmicroDriver.protocolLogs.collect { logs ->
                if (activeVendor == ActiveCameraVendor.HIKMICRO) {
                    _uiState.update { it.copy(protocolLogs = logs) }
                }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            hikmicroDriver.videoFrames.collect { vFrame ->
                val st = _uiState.value
                if (st.isPaused || activeVendor != ActiveCameraVendor.HIKMICRO) return@collect
                // 始终以 25-30 FPS 实时渲染 UVC MJPEG 视频流（并将当前伪彩色板 LUT 实时映射到视频帧），
                // 同时融合最新的 P2P 全帧校准温度矩阵用于极值、ROI、报警与色标显示，彻底告别 2 FPS 卡顿。
                processUvcVideoFrame(vFrame.bitmap, vFrame.width, vFrame.height, vFrame.frameIndex)
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            hikmicroDriver.tempFrames.collect { frame ->
                val st = _uiState.value
                if (st.isPaused || activeVendor != ActiveCameraVendor.HIKMICRO) return@collect
                val corrected = if (st.correction.emissivity < 0.999f) {
                    FloatArray(frame.tempsC.size) { i ->
                        PlanckRadiometry.fixTemperature(frame.tempsC[i], st.correction)
                    }
                } else {
                    frame.tempsC
                }
                latestRawTempsC = corrected
                latestSrcW = frame.width
                latestSrcH = frame.height
                latestFrameIndex = frame.frameIndex
                lastHikmicroP2pMs = System.currentTimeMillis()
                // 若当前没有任何实时 UVC 视频帧（兜底），则用 P2P 矩阵渲染
                if (_uiState.value.renderedFrame == null) {
                    processTemperatureFrame(
                        tempsC = corrected,
                        srcW = frame.width,
                        srcH = frame.height,
                        fpaTempC = 0f,
                        shutterTempC = 0f,
                        frameIndex = frame.frameIndex
                    )
                }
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
                    if (activeVendor == ActiveCameraVendor.HIKMICRO) {
                        hikmicroDriver.triggerFfc()
                    } else {
                        driver.triggerFfc()
                    }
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

    fun findConnectedCameras(): List<UsbDevice> {
        return driver.findConnectedCameras() + hikmicroDriver.findConnectedCameras()
    }

    fun isSupportedDevice(device: UsbDevice): Boolean {
        return driver.isSupportedDevice(device) || hikmicroDriver.isSupportedDevice(device)
    }

    fun hasUsbPermission(device: UsbDevice): Boolean {
        return if (hikmicroDriver.isSupportedDevice(device)) {
            hikmicroDriver.hasPermission(device)
        } else {
            driver.hasPermission(device)
        }
    }

    fun markRequestingPermission(device: UsbDevice) {
        if (hikmicroDriver.isSupportedDevice(device)) {
            activeVendor = ActiveCameraVendor.HIKMICRO
            hikmicroDriver.markRequestingPermission()
        } else {
            activeVendor = ActiveCameraVendor.MAGNITY
            driver.markRequestingPermission()
        }
    }

    fun onUsbDeviceReady(device: UsbDevice, force: Boolean = false) {
        stopDemoMode()
        if (hikmicroDriver.isSupportedDevice(device)) {
            driver.disconnect()
            activeVendor = ActiveCameraVendor.HIKMICRO
            hikmicroDriver.connect(device, force = force)
        } else {
            hikmicroDriver.disconnect()
            activeVendor = ActiveCameraVendor.MAGNITY
            driver.connect(device)
        }
    }

    fun onUsbDetached(device: UsbDevice) {
        if (hikmicroDriver.isSupportedDevice(device)) {
            hikmicroDriver.log("USB detached: ${device.deviceName}")
            hikmicroDriver.disconnect()
            if (activeVendor == ActiveCameraVendor.HIKMICRO) {
                activeVendor = ActiveCameraVendor.NONE
            }
            showBannerRes(R.string.msg_usb_detached)
        } else if (driver.isSupportedDevice(device)) {
            driver.log("USB detached: ${device.deviceName}")
            driver.disconnect()
            if (activeVendor == ActiveCameraVendor.MAGNITY) {
                activeVendor = ActiveCameraVendor.NONE
            }
            showBannerRes(R.string.msg_usb_detached)
        }
    }

    fun startDemoMode() {
        if (demoJob?.isActive == true) return
        driver.disconnect()
        hikmicroDriver.disconnect()
        activeVendor = ActiveCameraVendor.NONE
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

    private fun processUvcVideoFrame(
        srcBitmap: Bitmap,
        width: Int,
        height: Int,
        frameIndex: Int
    ) {
        val st = _uiState.value
        val transformed = applyImageTransform(srcBitmap, st.transform)
        val outW = transformed.width
        val outH = transformed.height
        val coloredBitmap = recolorUvcBitmap(transformed, st.palette)

        val now = System.currentTimeMillis()
        lastFrameTimes.addLast(now)
        while (lastFrameTimes.size > 20) lastFrameTimes.removeFirst()
        val fps = if (lastFrameTimes.size >= 2) {
            val dt = (lastFrameTimes.last() - lastFrameTimes.first()).coerceAtLeast(1L)
            (lastFrameTimes.size - 1) * 1000f / dt
        } else 0f

        val temps = latestRawTempsC
        val hasTemps = temps != null && latestSrcW > 0 && latestSrcH > 0 && temps.size >= latestSrcW * latestSrcH
        val tempW = if (hasTemps) latestSrcW else outW
        val tempH = if (hasTemps) latestSrcH else outH
        val safeTemps = if (hasTemps) temps!! else FloatArray(0)
        val stats = if (hasTemps) {
            computeSimpleStats(safeTemps, tempW, tempH)
        } else {
            ThermalFrameStats(0f, 0f, 0f, 0f, 0.5f, 0.5f, 0.5f, 0.5f)
        }
        val measurements = if (hasTemps) {
            RoiCalculator.measureAll(st.rois, safeTemps, tempW, tempH)
        } else {
            emptyList()
        }
        val alarmTriggered = hasTemps && st.alarm.enabled &&
            (stats.maxTempC >= st.alarm.highThresholdC || stats.minTempC <= st.alarm.lowThresholdC)

        val rendered = RenderedThermalFrame(
            bitmap = coloredBitmap,
            width = outW,
            height = outH,
            temperaturesC = safeTemps,
            stats = stats,
            displayMinC = stats.minTempC,
            displayMaxC = stats.maxTempC,
            fpaTempC = 0f,
            shutterTempC = 0f,
            frameIndex = frameIndex
        )
        _uiState.update {
            it.copy(
                renderedFrame = rendered,
                roiMeasurements = measurements,
                fps = fps,
                isAlarmTriggered = alarmTriggered
            )
        }
    }

    /**
     * 将 UVC 视频帧亮度按当前伪彩色板 LUT 实时着色（~1ms 级别，保证 25–30 FPS 流畅切换 13 种色板）
     */
    private fun recolorUvcBitmap(src: Bitmap, palette: ThermalPalette): Bitmap {
        if (palette == ThermalPalette.GRAY_WHITE_HOT) return src
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val lut = palette.lut
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = ((r * 77 + g * 150 + b * 29) shr 8).coerceIn(0, 255)
            pixels[i] = lut[luma]
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyImageTransform(src: Bitmap, transform: ImageTransform): Bitmap {
        if (transform.rotationDegrees == 0 && !transform.flipHorizontal && !transform.flipVertical) {
            return src
        }
        val matrix = Matrix().apply {
            val sx = if (transform.flipHorizontal) -1f else 1f
            val sy = if (transform.flipVertical) -1f else 1f
            postScale(sx, sy, src.width / 2f, src.height / 2f)
            if (transform.rotationDegrees != 0) {
                postRotate(transform.rotationDegrees.toFloat())
            }
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun computeSimpleStats(temps: FloatArray, w: Int, h: Int): ThermalFrameStats {
        var minT = Float.POSITIVE_INFINITY
        var maxT = Float.NEGATIVE_INFINITY
        var sum = 0.0
        var minIdx = 0
        var maxIdx = 0
        val count = w * h
        for (i in 0 until count) {
            val t = temps[i]
            sum += t
            if (t < minT) { minT = t; minIdx = i }
            if (t > maxT) { maxT = t; maxIdx = i }
        }
        val cx = w / 2
        val cy = h / 2
        return ThermalFrameStats(
            minTempC = minT,
            maxTempC = maxT,
            avgTempC = (sum / count).toFloat(),
            centerTempC = temps[cy * w + cx],
            maxNx = (maxIdx % w).toFloat() / (w - 1).coerceAtLeast(1),
            maxNy = (maxIdx / w).toFloat() / (h - 1).coerceAtLeast(1),
            minNx = (minIdx % w).toFloat() / (w - 1).coerceAtLeast(1),
            minNy = (minIdx / w).toFloat() / (h - 1).coerceAtLeast(1)
        )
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
        val next = !_uiState.value.isPaused
        _uiState.update { it.copy(isPaused = next) }
        if (activeVendor == ActiveCameraVendor.HIKMICRO) {
            hikmicroDriver.log("UI Freeze toggled -> isPaused=$next (hasP2p=${latestRawTempsC != null})")
        }
    }

    fun triggerFfc() {
        if (_uiState.value.isDemoMode) {
            showBannerRes(R.string.msg_demo_ffc_done)
            return
        }
        if (activeVendor == ActiveCameraVendor.HIKMICRO) {
            hikmicroDriver.triggerFfc()
        } else {
            driver.triggerFfc()
        }
        showBannerRes(R.string.msg_ffc_running)
    }

    fun setPalette(palette: ThermalPalette) {
        prefs.savePalette(palette)
        _uiState.update { it.copy(palette = palette) }
        if (activeVendor == ActiveCameraVendor.HIKMICRO) {
            hikmicroDriver.log("UI Palette -> ${palette.name} (hasP2p=${latestRawTempsC != null}, paused=${_uiState.value.isPaused})")
        }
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

    fun clearLogs() {
        driver.clearLogs()
        hikmicroDriver.clearLogs()
        _uiState.update { it.copy(protocolLogs = emptyList()) }
    }

    /**
     * 生成包含环境信息、所有已连接 USB 设备描述符及完整协议日志的调试报告
     */
    fun buildDebugLogReport(): String {
        val app = getApplication<Application>()
        val nowFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val pkgInfo = try {
            app.packageManager.getPackageInfo(app.packageName, 0)
        } catch (_: Exception) {
            null
        }
        val sb = StringBuilder()
        sb.appendLine("=== ThermalScope Debug Log ===")
        sb.appendLine("Time: ${nowFmt.format(Date())}")
        sb.appendLine("Package: ${app.packageName} (version=${pkgInfo?.versionName ?: "?"}, code=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo?.longVersionCode else "?"})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        val camGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            app,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        sb.appendLine("CameraPermission: $camGranted")
        sb.appendLine("ActiveVendor: $activeVendor")
        sb.appendLine("ConnectionState: ${_uiState.value.connectionState}")
        sb.appendLine("FPS: ${"%.1f".format(_uiState.value.fps)}")
        _uiState.value.renderedFrame?.let { f ->
            sb.appendLine("Frame: ${f.width}x${f.height}, fpa=${f.fpaTempC}C, shutter=${f.shutterTempC}C, idx=${f.frameIndex}")
        }

        sb.appendLine()
        sb.appendLine("=== Connected USB Devices ===")
        val usbMgr = app.getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = usbMgr.deviceList.values.toList()
        if (devices.isEmpty()) {
            sb.appendLine("(none)")
        } else {
            for (d in devices) {
                val hasPerm = usbMgr.hasPermission(d)
                sb.appendLine(
                    "- ${d.deviceName}: VID=0x${d.vendorId.toString(16)}(${d.vendorId}) " +
                        "PID=0x${d.productId.toString(16)}(${d.productId}) " +
                        "class=${d.deviceClass}/${d.deviceSubclass}/${d.deviceProtocol} " +
                        "perm=$hasPerm mfg=${d.manufacturerName} prod=${d.productName}"
                )
                for (i in 0 until d.interfaceCount) {
                    val iface = d.getInterface(i)
                    val eps = (0 until iface.endpointCount).joinToString(", ") { eIdx ->
                        val ep = iface.getEndpoint(eIdx)
                        "0x${ep.address.toString(16)}(type=${ep.type},dir=${ep.direction},max=${ep.maxPacketSize})"
                    }
                    sb.appendLine(
                        "    if#${iface.id}(alt=${iface.alternateSetting}): " +
                            "class=${iface.interfaceClass}/${iface.interfaceSubclass}/${iface.interfaceProtocol} " +
                            "eps=[$eps]"
                    )
                }
            }
        }

        val combinedLogs = (driver.protocolLogs.value + hikmicroDriver.protocolLogs.value).sorted()
        sb.appendLine()
        sb.appendLine("=== Protocol Logs (${combinedLogs.size}) ===")
        if (combinedLogs.isEmpty()) {
            sb.appendLine("(empty)")
        } else {
            combinedLogs.forEach { sb.appendLine(it) }
        }
        return sb.toString()
    }

    fun copyDebugLogs() {
        val app = getApplication<Application>()
        val report = buildDebugLogReport()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ThermalScope Debug Log", report))
        showBannerRes(R.string.msg_logs_copied)
    }

    fun exportAndShareDebugLogs(activityContext: Context) {
        try {
            val report = buildDebugLogReport()
            val logsDir = File(activityContext.cacheDir, "logs").apply { mkdirs() }
            val fileFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            val file = File(logsDir, "thermalscope_debug_${fileFmt.format(Date())}.txt")
            file.writeText(report, Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                activityContext,
                "${activityContext.packageName}.fileprovider",
                file
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, appStr(R.string.share_logs_chooser_title))
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activityContext.startActivity(chooser)
        } catch (e: Exception) {
            driver.log("Export debug logs failed: ${e.message}")
            showBannerRes(R.string.msg_logs_export_failed)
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
        hikmicroDriver.disconnect()
    }
}
