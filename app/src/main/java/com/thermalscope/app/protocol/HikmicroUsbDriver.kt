package com.thermalscope.app.protocol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 纯 Kotlin 实现的海康微影 (HIKMICRO, VID 0x2BDF, PID 0x0101..0x0200) USB OTG 驱动
 *
 * 完整对齐 `热成像相机.apk` / `UHikCamera` (`libHCUSBSDK.so` + `libuvc.so`) 工作流程：
 * 1. 扫描 UVC 描述符，定位 VideoControl (if#0) / Extension Unit (0x0A) 与 VideoStreaming (if#1) / Bulk IN (0x81)
 * 2. 探测协议版本 (CS=0x04 -> "2.0") 并读取设备信息、算法版本、测温模式、视频流参数
 * 3. UVC Probe/Commit 协商 (VS_PROBE_CONTROL / VS_COMMIT_CONTROL)，优先 MJPEG，回退 YUY2
 * 4. 启动 EP 0x81 Bulk IN 实时视频流线程，解析 UVC Payload Header (FID/EOF) 并实时解码显示
 * 5. 并行低频轮询 CS=0x03/sub=0x09 (JPEG+P2P) 获取全帧校准温度矩阵，与实时画面融合
 * 6. 支持手动快门校正 (CS=0x02/sub=0x03)、背景校正 (CS=0x02/sub=0x04) 及状态查询
 */
class HikmicroUsbDriver(
    private val context: Context
) {
    companion object {
        private const val CTRL_TIMEOUT_MS = 2000
        private const val JPEG_TIMEOUT_MS = 5000
        private const val BULK_TIMEOUT_MS = 500
        private const val BULK_READ_SIZE = 16384 // Android usbfs 安全上限
        private const val P2P_POLL_INTERVAL_MS = 60L
        private const val MAX_TRANSFER_BYTES = 16384
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ctrlMutex = Mutex()
    private val lifecycleMutex = Mutex()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _videoFrames = MutableSharedFlow<HikmicroVideoFrame>(extraBufferCapacity = 2)
    val videoFrames: SharedFlow<HikmicroVideoFrame> = _videoFrames.asSharedFlow()

    private val _tempFrames = MutableSharedFlow<HikmicroTempFrame>(extraBufferCapacity = 2)
    val tempFrames: SharedFlow<HikmicroTempFrame> = _tempFrames.asSharedFlow()

    private val _isFfcRunning = MutableStateFlow(false)
    val isFfcRunning: StateFlow<Boolean> = _isFfcRunning.asStateFlow()

    private val logBuffer = ProtocolLogBuffer(prefix = "[HIK]", maxSessionEntries = 80, maxRuntimeEntries = 420)
    val protocolLogs: StateFlow<List<String>> = logBuffer.lines

    @Volatile
    private var activeDevice: UsbDevice? = null
    @Volatile
    private var connection: UsbDeviceConnection? = null
    @Volatile
    private var claimedVcInterface: UsbInterface? = null
    @Volatile
    private var claimedVsInterface: UsbInterface? = null
    @Volatile
    private var vcInterfaceNum: Int = 0
    @Volatile
    private var vsInterfaceNum: Int = 1
    @Volatile
    private var epVideoIn: UsbEndpoint? = null
    @Volatile
    private var xuUnitId: Int = HikmicroProtocolConstants.DEFAULT_XU_UNIT_ID
    @Volatile
    private var isProtocolV2: Boolean = false
    @Volatile
    private var activeFrameDesc: UvcFrameDesc? = null

    private var connectJob: Job? = null
    private var videoStreamJob: Job? = null
    private var p2pPollJob: Job? = null
    private var p2pLogCounter: Long = 0L
    @Volatile
    private var manualFfcActive: Boolean = false
    @Volatile
    private var lastP2pFreezeState: Boolean = false
    @Volatile
    private var cachedP2pLenStep1: Int = -1
    @Volatile
    var measurementMode: HikmicroMeasurementMode = HikmicroMeasurementMode.APP_P2P
    @Volatile
    var needP2pForSpotInHwOsd: Boolean = false

    private val _hardwarePalette = MutableStateFlow(HikmicroHardwarePalette.WHITE_HOT)
    val hardwarePalette: StateFlow<HikmicroHardwarePalette> = _hardwarePalette.asStateFlow()

    private val _imageSettings = MutableStateFlow(HikmicroImageSettings())
    val imageSettings: StateFlow<HikmicroImageSettings> = _imageSettings.asStateFlow()

    fun log(msg: String) {
        logBuffer.log(msg, pinnedToSession = false)
    }

    private fun logSession(msg: String) {
        logBuffer.log(msg, pinnedToSession = true)
    }

    fun clearLogs() {
        logBuffer.clear()
    }

    fun snapshotSessionLogs(): List<ProtocolLogEntry> = logBuffer.snapshotSessionEntries()

    fun snapshotRuntimeLogs(): List<ProtocolLogEntry> = logBuffer.snapshotRuntimeEntries()

    fun isSupportedDevice(device: UsbDevice): Boolean {
        return HikmicroProtocolConstants.isHikmicroThermalDevice(device.vendorId, device.productId)
    }

    fun findConnectedCameras(): List<UsbDevice> {
        return usbManager.deviceList.values.filter { isSupportedDevice(it) }
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun markRequestingPermission() {
        _connectionState.value = ConnectionState.RequestingPermission
    }

    fun connect(device: UsbDevice, force: Boolean = false) {
        if (!force &&
            activeDevice?.deviceName == device.deviceName &&
            _connectionState.value is ConnectionState.Streaming
        ) {
            log("Already streaming ${device.deviceName}, skipping duplicate connect")
            return
        }
        if (force) {
            log("Force reconnect requested for ${device.deviceName}")
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            lifecycleMutex.withLock {
                disconnectInternal()
                logBuffer.resetSession()
                _connectionState.value = ConnectionState.Connecting("正在打开海康微影 UVC 设备...")
                logSession("Connecting VID=0x${device.vendorId.toString(16)} PID=0x${device.productId.toString(16)} name=${device.productName}")

                val conn = usbManager.openDevice(device)
                if (conn == null) {
                    val msg = "无法打开 USB 设备（请确认已授予相机与 USB 权限）"
                    logSession(msg)
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock
                }

                // 1. 解析全部 UVC 描述符
                val descInfo = UvcDescriptorParser.parse(conn.rawDescriptors)
                logSession("UVC XU units=${descInfo.extensionUnitIds.map { "0x${it.toString(16)}" }}, frames=${descInfo.frames.size}")
                descInfo.frames.forEachIndexed { idx, f ->
                    logSession("  frame[$idx]: $f")
                }

                // 2. 占用 VideoControl (if#0)
                val vcIface = findInterface(device, UvcConstants.USB_SUBCLASS_VIDEOCONTROL)
                if (vcIface == null) {
                    conn.close()
                    val msg = "未找到 UVC VideoControl 接口"
                    logSession(msg)
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock
                }
                if (!claimWithRetry(conn, vcIface)) {
                    conn.close()
                    val msg = "无法占用 UVC VideoControl 接口 #${vcIface.id}"
                    logSession(msg)
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock
                }

                activeDevice = device
                connection = conn
                claimedVcInterface = vcIface
                vcInterfaceNum = vcIface.id
                xuUnitId = when {
                    HikmicroProtocolConstants.DEFAULT_XU_UNIT_ID in descInfo.extensionUnitIds ->
                        HikmicroProtocolConstants.DEFAULT_XU_UNIT_ID
                    descInfo.extensionUnitIds.isNotEmpty() -> descInfo.extensionUnitIds.first()
                    else -> HikmicroProtocolConstants.DEFAULT_XU_UNIT_ID
                }
                logSession("Claimed VC if#$vcInterfaceNum, XU unitId=0x${xuUnitId.toString(16)}")

                // 3. 探测协议版本 (CS = 0x04) 及查询基础参数
                val version = detectDeviceVersion(conn)
                isProtocolV2 = version.startsWith(HikmicroProtocolConstants.V2_PROTOCOL_VERSION)
                logSession("Protocol version='$version' (isV2=$isProtocolV2)")

                ctrlMutex.withLock {
                    probeInitialDeviceInfo(conn)
                }

                // 4. 查找并占用 VideoStreaming 接口 (if#1) 与 Bulk IN 端点 (EP 0x81)
                val vsIface = findInterface(device, UvcConstants.USB_SUBCLASS_VIDEOSTREAMING)
                val bulkIn = vsIface?.let { findBulkInEndpoint(it) }
                var negotiated: UvcFrameDesc? = null
                if (vsIface != null && bulkIn != null) {
                    if (claimWithRetry(conn, vsIface)) {
                        claimedVsInterface = vsIface
                        vsInterfaceNum = vsIface.id
                        epVideoIn = bulkIn
                        logSession("Claimed VS if#$vsInterfaceNum, Bulk IN EP=0x${bulkIn.address.toString(16)} maxPkt=${bulkIn.maxPacketSize}")

                        val candidate = descInfo.pickBestFrame()
                        if (candidate != null) {
                            negotiated = negotiateUvcStream(conn, vsInterfaceNum, candidate)
                            activeFrameDesc = negotiated
                        } else {
                            logSession("No UVC frame descriptor parsed; will probe default control")
                        }
                    } else {
                        logSession("claimInterface VS if#${vsIface.id} failed")
                    }
                } else {
                    logSession("No VS Bulk IN endpoint found (vsIface=$vsIface, bulkIn=$bulkIn)")
                }

                val width = negotiated?.width ?: 256
                val height = negotiated?.height ?: 192
                val info = CameraInfoBlock1(
                    serialNumber = (device.serialNumber?.hashCode() ?: device.productId),
                    subType = device.productId,
                    firmwareFlags = if (isProtocolV2) 2 else 1,
                    reservedC = negotiated?.formatType?.ordinal ?: 0,
                    fpaWidth = width,
                    fpaHeight = height,
                    rawBytes = ByteArray(56)
                )
                _connectionState.value = ConnectionState.Streaming(info, null)

                // 5. 启动 EP 0x81 UVC 实时视频流（与原厂软件一致）
                if (bulkIn != null && claimedVsInterface != null) {
                    startVideoStreamLoop(conn, bulkIn, negotiated)
                }

                // 6. 并行低频轮询 CS=0x03/sub=0x09 (JPEG+P2P) 更新全帧温度矩阵
                startP2pPollingLoop(conn)
            }
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        videoStreamJob?.cancel()
        p2pPollJob?.cancel()
        scope.launch {
            lifecycleMutex.withLock {
                disconnectInternal()
                _connectionState.value = ConnectionState.Disconnected
            }
        }
    }

    private fun disconnectInternal() {
        videoStreamJob?.cancel()
        videoStreamJob = null
        p2pPollJob?.cancel()
        p2pPollJob = null
        claimedVsInterface?.let { iface ->
            try {
                connection?.releaseInterface(iface)
            } catch (_: Throwable) {}
        }
        claimedVsInterface = null
        claimedVcInterface?.let { iface ->
            try {
                connection?.releaseInterface(iface)
            } catch (_: Throwable) {}
        }
        claimedVcInterface = null
        epVideoIn = null
        activeFrameDesc = null
        try {
            connection?.close()
        } catch (_: Throwable) {}
        connection = null
        activeDevice = null
        cachedP2pLenStep1 = -1
        manualFfcActive = false
        lastP2pFreezeState = false
        _isFfcRunning.value = false
    }

    private fun claimWithRetry(conn: UsbDeviceConnection, iface: UsbInterface): Boolean {
        if (conn.claimInterface(iface, true)) return true
        return try {
            Thread.sleep(100)
            conn.claimInterface(iface, true)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 读取设备信息、算法版本与当前视频流编码参数，写入诊断日志方便真机排障
     */
    private fun probeInitialDeviceInfo(conn: UsbDeviceConnection) {
        if (switchCommand(conn, 0x01, HikmicroProtocolConstants.CS_SYSTEM)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_SYSTEM, logLabel = "SYS_INFO", pinned = true).coerceIn(1, 512)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_SYSTEM, buf)
            logSession("SYS_DEVICE_INFO (CS=0x01,sub=0x01): len=$len read=$n hex=[${hexPreview(buf, n, 24)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_ALG_VERSION, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "ALG_VER", pinned = true).coerceIn(1, 256)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            val algStr = if (n > 0) HikmicroPackets.parseVersionString(buf, n) else ""
            logSession("THERMAL_ALG_VERSION (CS=0x03,sub=0x04): len=$len read=$n str='$algStr' hex=[${hexPreview(buf, n, 24)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_STREAM_PARAM, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "STREAM_PARAM", pinned = true).coerceIn(1, 64)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            val coding = if (n >= 2) HikmicroPackets.parseThermalStreamParam(buf, 0) else null
            logSession("THERMAL_STREAM_PARAM (CS=0x03,sub=0x05): len=$len read=$n codingType=$coding hex=[${hexPreview(buf, n, 16)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_BASIC_PARAM, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "BASIC_PARAM", pinned = true).coerceIn(1, 256)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            logSession("THERMOMETRY_BASIC_PARAM (CS=0x03,sub=0x01): len=$len read=$n hex=[${hexPreview(buf, n, 48)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_MODE, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "THERM_MODE", pinned = true).coerceIn(1, 32)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            logSession("THERMOMETRY_MODE (CS=0x03,sub=0x02): len=$len read=$n hex=[${hexPreview(buf, n, 16)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_P2P_PARAM, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "P2P_PARAM", pinned = true).coerceIn(1, 64)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            logSession("THERMOMETRY_P2P_PARAM (CS=0x03,sub=0x0B): len=$len read=$n hex=[${hexPreview(buf, n, 24)}]")
        }
        var curImg = _imageSettings.value
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_IMAGE_BRIGHTNESS, HikmicroProtocolConstants.CS_IMAGE)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_IMAGE, logLabel = "BRIGHTNESS", pinned = true).coerceIn(1, 16)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_IMAGE, buf)
            val hdr = if (isProtocolV2 && n >= 3) 1 else 0
            if (n > hdr + 1) {
                curImg = curImg.copy(brightness = (buf[hdr + 1].toInt() and 0xFF).coerceIn(0, 100))
            }
            logSession("IMAGE_BRIGHTNESS (CS=0x02,sub=0x01): len=$len read=$n val=${curImg.brightness} hex=[${hexPreview(buf, n, 8)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_IMAGE_CONTRAST, HikmicroProtocolConstants.CS_IMAGE)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_IMAGE, logLabel = "CONTRAST", pinned = true).coerceIn(1, 16)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_IMAGE, buf)
            val hdr = if (isProtocolV2 && n >= 3) 1 else 0
            if (n > hdr + 1) {
                curImg = curImg.copy(contrast = (buf[hdr + 1].toInt() and 0xFF).coerceIn(0, 100))
            }
            logSession("IMAGE_CONTRAST (CS=0x02,sub=0x02): len=$len read=$n val=${curImg.contrast} hex=[${hexPreview(buf, n, 8)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_IMAGE_ENHANCEMENT, HikmicroProtocolConstants.CS_IMAGE)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_IMAGE, logLabel = "IMG_ENHANCE", pinned = true).coerceIn(1, 64)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_IMAGE, buf)
            val hdr = HikmicroPackets.imageEnhancementHeaderLen(n, isProtocolV2)
            val palCode = if (n > hdr + 0x05) (buf[hdr + 0x05].toInt() and 0xFF) else -1
            if (palCode >= 0) {
                _hardwarePalette.value = HikmicroHardwarePalette.fromCode(palCode)
            }
            if (n > hdr + 0x07) {
                curImg = curImg.copy(
                    noiseReduceMode = (buf[hdr + 0x01].toInt() and 0xFF).let { if (it in 1..2) it else 1 },
                    generalNoiseLevel = (buf[hdr + 0x02].toInt() and 0xFF).coerceIn(0, 100),
                    frameNoiseLevel = (buf[hdr + 0x03].toInt() and 0xFF).coerceIn(0, 100),
                    interFrameNoiseLevel = (buf[hdr + 0x04].toInt() and 0xFF).coerceIn(0, 100),
                    detailEnhanceEnabled = (buf[hdr + 0x06].toInt() and 0xFF) != 0,
                    detailEnhanceLevel = (buf[hdr + 0x07].toInt() and 0xFF).coerceIn(0, 100)
                )
            }
            logSession("IMAGE_ENHANCEMENT (CS=0x02,sub=0x05): len=$len read=$n hdr=$hdr paletteCode=$palCode hex=[${hexPreview(buf, n, 26)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_IMAGE_VIDEO_ADJUST, HikmicroProtocolConstants.CS_IMAGE)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_IMAGE, logLabel = "VIDEO_ADJUST", pinned = true).coerceIn(1, 64)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_IMAGE, buf)
            val hdr = if (isProtocolV2 && n >= 0x1E) 1 else 0
            if (n > hdr + 0x03) {
                curImg = curImg.copy(
                    imageFlipStyle = (buf[hdr + 0x01].toInt() and 0xFF).coerceIn(0, 3),
                    corridorRotate = (buf[hdr + 0x03].toInt() and 0xFF) != 0
                )
            }
            logSession("IMAGE_VIDEO_ADJUST (CS=0x02,sub=0x06): len=$len read=$n hdr=$hdr flip=${curImg.imageFlipStyle} corridor=${curImg.corridorRotate} hex=[${hexPreview(buf, n, 30)}]")
        }
        _imageSettings.value = curImg
    }

    private fun hexPreview(buf: ByteArray, actualLen: Int, maxBytes: Int): String {
        if (actualLen <= 0) return ""
        val count = minOf(actualLen, buf.size, maxBytes)
        return (0 until count).joinToString(" ") { "%02x".format(buf[it]) }
    }

    /**
     * 标准 UVC Probe/Commit 协商：`SET_CUR(PROBE)` -> `GET_CUR(PROBE)` -> `SET_CUR(COMMIT)`
     */
    private fun negotiateUvcStream(
        conn: UsbDeviceConnection,
        vsIf: Int,
        target: UvcFrameDesc
    ): UvcFrameDesc {
        val probeWVal = UvcConstants.makeWValueCompat(UvcConstants.VS_PROBE_CONTROL)
        val commitWVal = UvcConstants.makeWValueCompat(UvcConstants.VS_COMMIT_CONTROL)
        val wIdx = vsIf and 0xFF

        val reqCtrl = UvcStreamControl(
            bmHint = 1,
            formatIndex = target.formatIndex,
            frameIndex = target.frameIndex,
            frameInterval = target.defaultFrameInterval,
            maxVideoFrameSize = target.maxVideoFrameBufferSize,
            length = 26
        )
        val probeBuf = reqCtrl.toBytes()
        val setProbe = conn.controlTransfer(
            UvcConstants.BM_REQ_SET_IFACE,
            UvcConstants.UVC_SET_CUR,
            probeWVal,
            wIdx,
            probeBuf,
            probeBuf.size,
            CTRL_TIMEOUT_MS
        )
        logSession("UVC SET_CUR PROBE ($target): ret=$setProbe")

        val getBuf = ByteArray(34)
        val getProbe = conn.controlTransfer(
            UvcConstants.BM_REQ_GET_IFACE,
            UvcConstants.UVC_GET_CUR,
            probeWVal,
            wIdx,
            getBuf,
            getBuf.size,
            CTRL_TIMEOUT_MS
        )
        val negotiatedCtrl = UvcStreamControl.fromBytes(getBuf, getProbe)
        logSession("UVC GET_CUR PROBE: ret=$getProbe ctrl=$negotiatedCtrl")

        val commitBytes = if (negotiatedCtrl != null) {
            negotiatedCtrl.toBytes()
        } else {
            probeBuf
        }
        val setCommit = conn.controlTransfer(
            UvcConstants.BM_REQ_SET_IFACE,
            UvcConstants.UVC_SET_CUR,
            commitWVal,
            wIdx,
            commitBytes,
            commitBytes.size,
            CTRL_TIMEOUT_MS
        )
        logSession("UVC SET_CUR COMMIT: ret=$setCommit")
        return target
    }

    /**
     * 实时从 `if#1 EP 0x81` 读取 UVC Bulk 视频流并解码为 Bitmap
     */
    private fun startVideoStreamLoop(
        conn: UsbDeviceConnection,
        ep: UsbEndpoint,
        frameDesc: UvcFrameDesc?
    ) {
        videoStreamJob?.cancel()
        videoStreamJob = scope.launch {
            val assembler = UvcPayloadAssembler()
            val pkt = ByteArray(BULK_READ_SIZE)
            var frameIndex = 0
            var rawPacketCount = 0L
            var emptyCount = 0
            var decodeErrCount = 0
            var lastIterMs = System.currentTimeMillis()
            logSession("UVC Bulk IN stream loop started on EP 0x${ep.address.toString(16)}")

            while (isActive && connection === conn) {
                val nowIterMs = System.currentTimeMillis()
                val gapMs = nowIterMs - lastIterMs
                if (gapMs > 2000L) {
                    log("UVC stream loop stall detected: gap=${gapMs}ms (frames=$frameIndex)")
                }
                lastIterMs = nowIterMs

                val n = conn.bulkTransfer(ep, pkt, pkt.size, BULK_TIMEOUT_MS)
                if (n <= 0) {
                    emptyCount++
                    if (emptyCount == 1 || emptyCount % 20 == 0) {
                        log("UVC bulkTransfer returned $n (emptyCount=$emptyCount, pkts=$rawPacketCount, frames=$frameIndex)")
                    }
                    delay(20)
                    continue
                }
                emptyCount = 0
                rawPacketCount++
                if (rawPacketCount == 1L) {
                    val hdrHex = pkt.take(minOf(n, 16)).joinToString(" ") { "%02x".format(it) }
                    logSession("First UVC packet: len=$n head=[$hdrHex]")
                }

                val assembled = assembler.feed(pkt, n) ?: continue
                val bitmap = decodeVideoFrame(assembled, frameDesc)
                if (bitmap != null) {
                    frameIndex++
                    if (frameIndex == 1) {
                        logSession("UVC video frame #1 OK: ${bitmap.width}x${bitmap.height} bytes=${assembled.size} fmt=${frameDesc?.formatType}")
                    } else if (frameIndex % 100 == 0) {
                        log("UVC video frame #$frameIndex OK: ${bitmap.width}x${bitmap.height} bytes=${assembled.size} fmt=${frameDesc?.formatType}")
                    }
                    _videoFrames.tryEmit(
                        HikmicroVideoFrame(
                            bitmap = bitmap,
                            width = bitmap.width,
                            height = bitmap.height,
                            format = frameDesc?.formatType ?: UvcFormatType.UNKNOWN,
                            frameIndex = frameIndex
                        )
                    )
                } else {
                    decodeErrCount++
                    if (decodeErrCount <= 5 || decodeErrCount % 50 == 0) {
                        val fHex = assembled.take(minOf(assembled.size, 8)).joinToString(" ") { "%02x".format(it) }
                        log("UVC decode failed #$decodeErrCount: size=${assembled.size} fmt=${frameDesc?.formatType} head=[$fHex]")
                    }
                }
            }
            log("UVC Bulk IN stream loop stopped")
        }
    }

    private fun decodeVideoFrame(data: ByteArray, desc: UvcFrameDesc?): Bitmap? {
        // 优先检查 JPEG SOI 魔数 (FF D8)
        if (data.size >= 4 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte()) {
            return BitmapFactory.decodeByteArray(data, 0, data.size)
        }
        // YUY2 未压缩帧
        if (desc != null && desc.formatType == UvcFormatType.UNCOMPRESSED_YUY2) {
            val argb = UvcColorConverter.yuy2ToArgb(data, desc.width, desc.height) ?: return null
            return Bitmap.createBitmap(argb, desc.width, desc.height, Bitmap.Config.ARGB_8888)
        }
        // 兜底尝试按 JPEG 解码
        return BitmapFactory.decodeByteArray(data, 0, data.size)
    }

    /**
     * 低频轮询 `CS=0x03/sub=0x09` (`USB_GET_JPEGPIC_WITH_APPENDDATA`) 获取校准后的全帧 P2P 温度矩阵
     */
    private fun startP2pPollingLoop(conn: UsbDeviceConnection) {
        p2pPollJob?.cancel()
        p2pPollJob = scope.launch {
            var frameIndex = 1
            var consecutiveErrors = 0
            var lastIterMs = System.currentTimeMillis()
            while (isActive && connection === conn) {
                if (measurementMode == HikmicroMeasurementMode.HARDWARE_OSD && !needP2pForSpotInHwOsd) {
                    delay(250)
                    lastIterMs = System.currentTimeMillis()
                    continue
                }
                val nowIterMs = System.currentTimeMillis()
                val gapMs = nowIterMs - lastIterMs
                if (gapMs > 2000L) {
                    log("P2P poll loop stall detected: gap=${gapMs}ms (frameIndex=$frameIndex)")
                }
                lastIterMs = nowIterMs

                val frame = fetchJpegWithAppendFrame(conn)
                if (frame != null) {
                    consecutiveErrors = 0
                    if (frame.isFreezeData != lastP2pFreezeState) {
                        lastP2pFreezeState = frame.isFreezeData
                        log("P2P freeze state changed -> isFreezeData=${frame.isFreezeData} (frame#$frameIndex)")
                    }
                    _isFfcRunning.value = manualFfcActive || frame.isFreezeData
                    if (frameIndex == 1) {
                        logSession("P2P temp frame #1: ${frame.width}x${frame.height} bpp=${frame.temperatureDataLength} scale=${frame.scale} offset=${frame.offset} freeze=${frame.isFreezeData} jpeg=${frame.jpegData.size} p2pLen=${frame.p2pData.size}")
                    } else if (frameIndex % 20 == 0) {
                        log("P2P temp frame #$frameIndex: ${frame.width}x${frame.height} bpp=${frame.temperatureDataLength} scale=${frame.scale} offset=${frame.offset} freeze=${frame.isFreezeData} p2pLen=${frame.p2pData.size}")
                    }
                    val temps = HikmicroPackets.decodeP2pTemperatures(frame)
                    if (temps != null) {
                        if (frameIndex == 1 || frameIndex % 20 == 0) {
                            var mn = Float.POSITIVE_INFINITY
                            var mx = Float.NEGATIVE_INFINITY
                            for (t in temps) {
                                if (t < mn) mn = t
                                if (t > mx) mx = t
                            }
                            val mid = temps[temps.size / 2]
                            val msg = "P2P decoded OK #$frameIndex: min=${"%.1f".format(mn)}C max=${"%.1f".format(mx)}C mid=${"%.1f".format(mid)}C"
                            if (frameIndex == 1) logSession(msg) else log(msg)
                        }
                        _tempFrames.tryEmit(
                            HikmicroTempFrame(
                                width = frame.width,
                                height = frame.height,
                                tempsC = temps,
                                frameIndex = frameIndex++,
                                isFreezeData = frame.isFreezeData
                            )
                        )
                    } else if (frameIndex == 1) {
                        log("P2P decode returned null (p2pLen=${frame.p2pData.size}, ${frame.width}x${frame.height}, bpp=${frame.temperatureDataLength})")
                    }
                } else {
                    consecutiveErrors++
                    cachedP2pLenStep1 = -1
                    if (consecutiveErrors == 1 || consecutiveErrors % 30 == 0) {
                        log("P2P poll returned null (consecutive=$consecutiveErrors)")
                    }
                    delay(P2P_POLL_INTERVAL_MS * 2)
                    continue
                }
                delay(P2P_POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * 触发手动快门校正 (FFC)：严格对齐 `热成像相机.apk` `USB_SetImageManualCorrect` (cmd=2025 -> `CS = 0x02, sub = 0x04`)
     * + `ProtocolStrategyUvc20::WriteDataStrategy`：
     * 1. SwitchCommand(sub=0x04, cs=0x02)
     * 2. GET_LEN(CS=0x02) 获取固件期望写入长度
     * 3. 构造 `ByteArray(writeLen)` 并写入 `byChannelID = 1`，发 SET_CUR(CS=0x02)
     * 4. 轮询 `CS_COMMAND_STATE (0x06)` 等待完成
     */
    fun triggerFfc() {
        val conn = connection ?: return
        if (manualFfcActive) return
        scope.launch {
            manualFfcActive = true
            _isFfcRunning.value = true
            try {
                log("Triggering manual shutter correction (FFC, cmd=2025, CS=0x02, sub=0x04)...")
                ctrlMutex.withLock {
                    val swOk = switchCommand(
                        conn,
                        subCmd = HikmicroProtocolConstants.SUB_IMAGE_MANUAL_CORRECT,
                        targetCs = HikmicroProtocolConstants.CS_IMAGE
                    )
                    val writeLen = xuGetLen(conn, HikmicroProtocolConstants.CS_IMAGE, logLabel = "FFC_LEN").coerceIn(1, 64)
                    val payload = ByteArray(writeLen).apply { this[0] = 0x01 }
                    val ret = xuSetCur(conn, HikmicroProtocolConstants.CS_IMAGE, payload)
                    log("FFC switchOk=$swOk writeLen=$writeLen SET_CUR(CS=0x02,sub=0x04) result=$ret")
                    val statusResult = pollCommandState(conn, timeoutMs = 3000L, label = "FFC")
                    log("FFC CheckDeviceStatus(CS=0x06): $statusResult")
                }
            } finally {
                manualFfcActive = false
                _isFfcRunning.value = lastP2pFreezeState
            }
        }
    }

    /**
     * 对齐 `CUsbDeviceThermalV2::GetUVCLastError` (`CS = 0x06`, 1 字节状态) 与 `ProtocolStrategyUvc20::CheckDeviceStatus`
     */
    private suspend fun pollCommandState(
        conn: UsbDeviceConnection,
        timeoutMs: Long = 3000L,
        label: String = "CMD"
    ): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val statusBuf = ByteArray(1)
        var polls = 0
        while (System.currentTimeMillis() < deadline && connection === conn) {
            polls++
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_COMMAND_STATE, statusBuf, timeoutMs = CTRL_TIMEOUT_MS)
            if (n < 1) {
                return "read_err(ret=$n, polls=$polls)"
            }
            val code = statusBuf[0].toInt() and 0xFF
            if (code == HikmicroProtocolConstants.CMD_STATE_OK) {
                return "OK(0x00, polls=$polls)"
            }
            if (code != HikmicroProtocolConstants.CMD_STATE_BUSY) {
                return "err(code=0x${code.toString(16)}, polls=$polls)"
            }
            delay(25)
        }
        return "timeout(${timeoutMs}ms, polls=$polls)"
    }

    /**
     * 触发背景校正：`CS = 0x02, sub = 0x04` (`USB_SET_IMAGE_BACKGROUND_CORRECT`)
     */
    fun triggerBackgroundCorrect() {
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                switchCommand(
                    conn,
                    subCmd = HikmicroProtocolConstants.SUB_IMAGE_BACKGROUND_CORRECT,
                    targetCs = HikmicroProtocolConstants.CS_IMAGE
                )
                val ret = xuSetCur(conn, HikmicroProtocolConstants.CS_IMAGE, byteArrayOf(0x01))
                log("Background correct SET_CUR result=$ret")
            }
        }
    }

    /** 中心点使用独立的 0x06 子命令，32B BASIC_PARAM 固件也可控制。调用方持有 ctrlMutex。 */
    private suspend fun applyCenterTempOverlay(conn: UsbDeviceConnection, enabled: Boolean) {
        val cs = HikmicroProtocolConstants.CS_THERMOMETRY
        val sub = HikmicroProtocolConstants.SUB_THERM_TEMP_CORRECT
        if (!switchCommand(conn, sub, cs)) return
        val len = xuGetLen(conn, cs)
        if (len !in 24..29) {
            log("TEMP_CORRECT unexpected length=$len")
            return
        }
        val raw = ByteArray(len)
        val n = xuGetCur(conn, cs, raw)
        val patched = HikmicroPackets.patchTemperatureCorrectOverlay(raw, isProtocolV2, enabled)
        if (n != len || patched == null) {
            log("TEMP_CORRECT invalid response: len=$len read=$n")
            return
        }
        val header = n - patched.size
        if (patched.contentEquals(raw.copyOfRange(header, n))) return
        if (!switchCommand(conn, sub, cs)) return
        val ret = xuSetCur(conn, cs, patched)
        val state = if (ret == patched.size) pollCommandState(conn, timeoutMs = 1500L, label = "TEMP_CORRECT") else "skip"
        log("TEMP_CORRECT center=$enabled hdr=$header len=${patched.size} ret=$ret state=$state")
    }

    /** 更新基础测温参数，切换 OSD 时同步中心点叠加。 */
    fun applyThermometryBasicParam(
        osdOverlay: Boolean? = null,
        osdConfig: HikmicroHardwareOsdConfig? = null,
        emissivity: Float? = null,
        reflectedTempC: Float? = null
    ) {
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                if (osdOverlay != null) {
                    applyCenterTempOverlay(conn, osdOverlay && (osdConfig ?: HikmicroHardwareOsdConfig()).showCenter)
                }
                val cs = HikmicroProtocolConstants.CS_THERMOMETRY
                val sub = HikmicroProtocolConstants.SUB_THERM_BASIC_PARAM
                if (!switchCommand(conn, sub, cs)) return@withLock
                val getLen = xuGetLen(conn, cs).coerceIn(0x20, 256)
                val raw = ByteArray(getLen)
                val n = xuGetCur(conn, cs, raw)
                if (n < 0x20) {
                    log("BASIC_PARAM RMW read failed: getLen=$getLen got=$n")
                    return@withLock
                }
                val valid = raw.copyOf(n)
                val recvHeaderLen = if (isProtocolV2 && (n == 0x21 || n == 0x30)) 1 else 0
                val patched = HikmicroPackets.patchBasicParamBytes(
                    received = valid,
                    recvHeaderLen = recvHeaderLen,
                    osdOverlay = osdOverlay,
                    osdConfig = osdConfig,
                    emissivity = emissivity,
                    reflectedTempC = reflectedTempC
                ) ?: return@withLock
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(0x20, 256)
                val sendBuf = if (writeLen == patched.size) patched else patched.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "BASIC_PARAM") else "skip"
                var rbHex = ""
                if (setRet >= 0 && switchCommand(conn, sub, cs)) {
                    val rb = ByteArray(valid.size)
                    val rbN = xuGetCur(conn, cs, rb)
                    rbHex = hexPreview(rb, rbN, 48)
                }
                log("BASIC_PARAM RMW set(osd=$osdOverlay, cfg=$osdConfig, eps=$emissivity, refl=$reflectedTempC, hdr=$recvHeaderLen, wLen=$writeLen): ret=$setRet state=$st before=[${hexPreview(valid, valid.size, 48)}] after=[${hexPreview(sendBuf, sendBuf.size, 48)}] readback=[$rbHex]")
            }
        }
    }

    /**
     * Read-Modify-Write 切换海康硬件伪彩色板 (`USB_IMAGE_ENHANCEMENT`, `CS=0x02, sub=0x05`)
     * 严格对齐 UVC 2.0 读写头差异（GET_CUR 25B 含 1B 状态头，SET_CUR 24B 无状态头）
     */
    fun setHardwarePalette(palette: HikmicroHardwarePalette) {
        _hardwarePalette.value = palette
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                val cs = HikmicroProtocolConstants.CS_IMAGE
                val sub = HikmicroProtocolConstants.SUB_IMAGE_ENHANCEMENT
                if (!switchCommand(conn, sub, cs)) return@withLock
                val getLen = xuGetLen(conn, cs).coerceIn(0x08, 64)
                val raw = ByteArray(getLen)
                val n = xuGetCur(conn, cs, raw)
                if (n < 0x08) {
                    log("IMG_ENHANCE RMW read failed: getLen=$getLen got=$n")
                    return@withLock
                }
                val valid = raw.copyOf(n)
                val recvHeaderLen = HikmicroPackets.imageEnhancementHeaderLen(n, isProtocolV2)
                val patched = HikmicroPackets.patchImageEnhancementPalette(valid, palette.code, recvHeaderLen) ?: return@withLock
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(0x08, 64)
                val sendBuf = if (writeLen == patched.size) patched else patched.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "PALETTE") else "skip"
                var rbPal = -1
                if (setRet >= 0 && switchCommand(conn, sub, cs)) {
                    val rb = ByteArray(valid.size)
                    val rbN = xuGetCur(conn, cs, rb)
                    if (rbN > recvHeaderLen + 0x05) rbPal = rb[recvHeaderLen + 0x05].toInt() and 0xFF
                }
                log("IMG_ENHANCE palette -> ${palette.name}(${palette.code}, hdr=$recvHeaderLen, wLen=$writeLen): ret=$setRet state=$st beforePal=${valid[recvHeaderLen + 0x05].toInt() and 0xFF} readbackPal=$rbPal before=[${hexPreview(valid, valid.size, 26)}]")
            }
        }
    }

    /**
     * 设置海康硬件亮度 (`USB_IMAGE_BRIGHTNESS`, `CS=0x02, sub=0x01`, 0..100)
     */
    fun setBrightness(value: Int) {
        val clamped = value.coerceIn(0, 100)
        _imageSettings.value = _imageSettings.value.copy(brightness = clamped)
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                val cs = HikmicroProtocolConstants.CS_IMAGE
                val sub = HikmicroProtocolConstants.SUB_IMAGE_BRIGHTNESS
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(2, 16)
                val base = HikmicroPackets.buildSingleByteImageParam(clamped)
                val sendBuf = if (writeLen == base.size) base else base.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "BRIGHTNESS") else "skip"
                log("IMG_BRIGHTNESS -> $clamped (wLen=$writeLen): ret=$setRet state=$st")
            }
        }
    }

    /**
     * 设置海康硬件对比度 (`USB_IMAGE_CONTRAST`, `CS=0x02, sub=0x02`, 0..100)
     */
    fun setContrast(value: Int) {
        val clamped = value.coerceIn(0, 100)
        _imageSettings.value = _imageSettings.value.copy(contrast = clamped)
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                val cs = HikmicroProtocolConstants.CS_IMAGE
                val sub = HikmicroProtocolConstants.SUB_IMAGE_CONTRAST
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(2, 16)
                val base = HikmicroPackets.buildSingleByteImageParam(clamped)
                val sendBuf = if (writeLen == base.size) base else base.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "CONTRAST") else "skip"
                log("IMG_CONTRAST -> $clamped (wLen=$writeLen): ret=$setRet state=$st")
            }
        }
    }

    /**
     * Read-Modify-Write 更新海康数字降噪与图像细节增强 (`USB_IMAGE_ENHANCEMENT`, `CS=0x02, sub=0x05`)
     */
    fun applyImageEnhancement(settings: HikmicroImageSettings) {
        _imageSettings.value = settings
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                val cs = HikmicroProtocolConstants.CS_IMAGE
                val sub = HikmicroProtocolConstants.SUB_IMAGE_ENHANCEMENT
                if (!switchCommand(conn, sub, cs)) return@withLock
                val getLen = xuGetLen(conn, cs).coerceIn(0x08, 64)
                val raw = ByteArray(getLen)
                val n = xuGetCur(conn, cs, raw)
                if (n < 0x08) {
                    log("IMG_ENHANCE_ADV RMW read failed: getLen=$getLen got=$n")
                    return@withLock
                }
                val valid = raw.copyOf(n)
                val recvHeaderLen = HikmicroPackets.imageEnhancementHeaderLen(n, isProtocolV2)
                val patched = HikmicroPackets.patchImageEnhancement(
                    received = valid,
                    recvHeaderLen = recvHeaderLen,
                    noiseReduceMode = settings.noiseReduceMode,
                    generalNoiseLevel = settings.generalNoiseLevel,
                    frameNoiseLevel = settings.frameNoiseLevel,
                    interFrameNoiseLevel = settings.interFrameNoiseLevel,
                    detailEnhanceEnabled = settings.detailEnhanceEnabled,
                    detailEnhanceLevel = settings.detailEnhanceLevel
                ) ?: return@withLock
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(0x08, 64)
                val sendBuf = if (writeLen == patched.size) patched else patched.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "IMG_ENHANCE") else "skip"
                log("IMG_ENHANCE_ADV(nrMode=${settings.noiseReduceMode}, gen=${settings.generalNoiseLevel}, sp=${settings.frameNoiseLevel}, tm=${settings.interFrameNoiseLevel}, lse=${settings.detailEnhanceEnabled}/${settings.detailEnhanceLevel}): ret=$setRet state=$st")
            }
        }
    }

    /**
     * Read-Modify-Write 更新海康硬件镜像与旋转 (`USB_IMAGE_VIDEO_ADJUST`, `CS=0x02, sub=0x06`)
     */
    fun applyVideoAdjust(imageFlipStyle: Int, corridorRotate: Boolean) {
        val next = _imageSettings.value.copy(
            imageFlipStyle = imageFlipStyle.coerceIn(0, 3),
            corridorRotate = corridorRotate
        )
        _imageSettings.value = next
        val conn = connection ?: return
        scope.launch {
            ctrlMutex.withLock {
                val cs = HikmicroProtocolConstants.CS_IMAGE
                val sub = HikmicroProtocolConstants.SUB_IMAGE_VIDEO_ADJUST
                if (!switchCommand(conn, sub, cs)) return@withLock
                val getLen = xuGetLen(conn, cs).coerceIn(0x04, 64)
                val raw = ByteArray(getLen)
                val n = xuGetCur(conn, cs, raw)
                if (n < 0x04) {
                    log("VIDEO_ADJUST RMW read failed: getLen=$getLen got=$n")
                    return@withLock
                }
                val valid = raw.copyOf(n)
                val recvHeaderLen = if (isProtocolV2 && (n == 0x05 || n == 0x1E)) 1 else 0
                val patched = HikmicroPackets.patchImageVideoAdjust(
                    received = valid,
                    recvHeaderLen = recvHeaderLen,
                    imageFlipStyle = next.imageFlipStyle,
                    corridorRotate = next.corridorRotate
                ) ?: return@withLock
                if (!switchCommand(conn, sub, cs)) return@withLock
                val writeLen = xuGetLen(conn, cs).coerceIn(0x04, 64)
                val sendBuf = if (writeLen == patched.size) patched else patched.copyOf(writeLen)
                val setRet = xuSetCur(conn, cs, sendBuf)
                val st = if (setRet >= 0) pollCommandState(conn, timeoutMs = 1500L, label = "VIDEO_ADJUST") else "skip"
                log("VIDEO_ADJUST(flip=${next.imageFlipStyle}, corridor=${next.corridorRotate}, hdr=$recvHeaderLen, wLen=$writeLen): ret=$setRet state=$st")
            }
        }
    }

    /**
     * 拍照专用同步抓拍：主动获取一帧非冻结的 `USB_JPEGPIC_WITH_APPENDDATA`，
     * 返回严格同一时刻的真实全屏温度矩阵 (`float32`) 与 JPEG。
     */
    suspend fun captureSynchronizedFrame(maxRetries: Int = 3): HikmicroSyncCaptureResult? {
        val conn = connection ?: return null
        var fallback: HikmicroSyncCaptureResult? = null
        for (attempt in 1..maxRetries) {
            val frame = fetchJpegWithAppendFrame(conn) ?: continue
            val temps = HikmicroPackets.decodeP2pTemperatures(frame) ?: continue
            val res = HikmicroSyncCaptureResult(
                width = frame.width,
                height = frame.height,
                tempsC = temps,
                jpegData = frame.jpegData,
                isFreezeData = frame.isFreezeData
            )
            if (!frame.isFreezeData) {
                log("Sync capture OK on attempt #$attempt: ${res.width}x${res.height}, jpeg=${res.jpegData.size}B")
                return res
            }
            fallback = res
            log("Sync capture attempt #$attempt hit FFC freeze frame, retrying...")
            delay(180)
        }
        return fallback
    }

    private fun detectDeviceVersion(conn: UsbDeviceConnection): String {
        val len = xuGetLen(conn, HikmicroProtocolConstants.CS_VERSION).coerceIn(1, 64)
        val buf = ByteArray(len)
        val n = xuGetCur(conn, HikmicroProtocolConstants.CS_VERSION, buf)
        if (n <= 0) {
            log("GET_CUR version (CS=0x04) returned $n")
            return ""
        }
        return HikmicroPackets.parseVersionString(buf, n)
    }

    private suspend fun fetchJpegWithAppendFrame(conn: UsbDeviceConnection): HikmicroJpegAppendFrame? {
        return ctrlMutex.withLock {
            val cs = HikmicroProtocolConstants.CS_THERMOMETRY
            val sub = HikmicroProtocolConstants.SUB_THERM_JPEG_WITH_APPEND
            if (!switchCommand(conn, sub, cs)) {
                return@withLock null
            }
            val isVerboseFrame = (p2pLogCounter % 20L == 0L)
            p2pLogCounter++
            val lenStep1 = if (isProtocolV2 && cachedP2pLenStep1 in 4..8) {
                cachedP2pLenStep1
            } else {
                val queried = xuGetLen(
                    conn,
                    cs,
                    timeoutMs = JPEG_TIMEOUT_MS,
                    logLabel = if (isVerboseFrame) "P2P" else null
                )
                if (isProtocolV2 && queried in 4..8) {
                    cachedP2pLenStep1 = queried
                }
                queried
            }
            if (lenStep1 <= 0) {
                cachedP2pLenStep1 = -1
                log("P2P GET_LEN invalid: $lenStep1")
                return@withLock null
            }

            // 对齐 DoubleGetDeviceConfig (0xbf874):
            // 1) 当 GET_LEN == 5 时，第一次 GET_CUR(5B) 返回 [1B status][4B uint32_le totalDataLen]
            // 2) 第二次才按 totalDataLen 分片读取真正的 JPEG + P2P 温度矩阵
            val data: ByteArray = if (lenStep1 in 4..8) {
                val hdrBuf = ByteArray(lenStep1)
                val nHdr = xuGetCur(conn, cs, hdrBuf, timeoutMs = JPEG_TIMEOUT_MS)
                if (nHdr < 5) {
                    log("P2P step1 GET_CUR($lenStep1) failed: ret=$nHdr hex=[${hexPreview(hdrBuf, nHdr, 8)}]")
                    return@withLock null
                }
                val totalLen = ByteBuffer.wrap(hdrBuf, 1, 4).slice().order(ByteOrder.LITTLE_ENDIAN).int
                if (totalLen <= 0 || totalLen > 2 * 1024 * 1024) {
                    log("P2P step1 invalid totalLen=$totalLen hex=[${hexPreview(hdrBuf, nHdr, 8)}]")
                    return@withLock null
                }
                val chunked = xuGetCurChunkedV2(conn, cs, sub, totalLen, withChunkHeader = true, timeoutMs = JPEG_TIMEOUT_MS, verbose = isVerboseFrame)
                    ?: run {
                        log("P2P step2 chunked read failed (totalLen=$totalLen)")
                        return@withLock null
                    }
                if (isVerboseFrame) {
                    log("P2P step2 read OK: totalLen=$totalLen got=${chunked.size}")
                }
                chunked
            } else if (isProtocolV2 && lenStep1 > 512) {
                xuGetCurChunkedV2(conn, cs, sub, lenStep1, withChunkHeader = true, timeoutMs = JPEG_TIMEOUT_MS, verbose = isVerboseFrame)
                    ?: run {
                        log("P2P GET_CUR chunked failed (expectedLen=$lenStep1)")
                        return@withLock null
                    }
            } else {
                xuGetCurLarge(conn, cs, minOf(lenStep1 + 64, 512 * 1024), timeoutMs = JPEG_TIMEOUT_MS)
                    ?: run {
                        log("P2P GET_CUR failed (expectedLen=$lenStep1, isV2=$isProtocolV2)")
                        return@withLock null
                    }
            }

            var parsed: HikmicroJpegAppendFrame? = null
            var matchedHeader = -1
            for (hdr in intArrayOf(0, 1, 3, 5)) {
                if (data.size > hdr + 0x1B) {
                    val candidate = HikmicroPackets.parseJpegWithAppendData(data, data.size, hdr)
                    if (candidate != null) {
                        parsed = candidate
                        matchedHeader = hdr
                        break
                    }
                }
            }
            if (parsed == null) {
                val headHex = data.take(minOf(data.size, 32)).joinToString(" ") { "%02x".format(it) }
                log("P2P parse failed: got=${data.size} head=[$headHex]")
            } else if (isVerboseFrame) {
                log("P2P parse OK (hdr=$matchedHeader): ${parsed.width}x${parsed.height} jpeg=${parsed.jpegData.size} p2p=${parsed.p2pData.size} bpp=${parsed.temperatureDataLength} scale=${parsed.scale} offset=${parsed.offset}")
            }
            parsed
        }
    }

    /**
     * 对齐 `libHCUSBSDK.so` `ProtocolStrategyUvc20::ReadDataStrategy` 分片读取：
     * - `withChunkHeader = true` 时每包 `5` 字节头 + 最多 `507` 字节载荷（总包 `<= 512`）
     * - `withChunkHeader = false` 时每包最多 `512` 字节纯载荷
     */
    private fun xuGetCurChunkedV2(
        conn: UsbDeviceConnection,
        controlSelector: Int,
        subCmd: Int,
        totalLen: Int,
        withChunkHeader: Boolean,
        timeoutMs: Int = JPEG_TIMEOUT_MS,
        verbose: Boolean = false
    ): ByteArray? {
        val headerSize = if (withChunkHeader) 5 else 0
        val maxPayload = 512 - headerSize
        val safeTotal = totalLen.coerceAtMost(2 * 1024 * 1024)
        val out = ByteArray(safeTotal)
        var offset = 0
        var chunkIdx = 0
        val chunk = ByteArray(512)
        while (offset < safeTotal) {
            val wantPayload = minOf(maxPayload, safeTotal - offset)
            val wantTotal = wantPayload + headerSize
            val n = conn.controlTransfer(
                HikmicroProtocolConstants.BM_REQUEST_TYPE_GET,
                HikmicroProtocolConstants.UVC_GET_CUR,
                HikmicroProtocolConstants.makeWValue(controlSelector),
                HikmicroProtocolConstants.makeWIndex(xuUnitId, vcInterfaceNum),
                chunk,
                wantTotal,
                timeoutMs
            )
            if (verbose && chunkIdx == 0) {
                log("xuGetCurChunkedV2 chunk0: n=$n want=$wantTotal total=$safeTotal hex=[${hexPreview(chunk, n, 24)}]")
            }
            if (n <= headerSize) {
                log("xuGetCurChunkedV2 stopped at chunk#$chunkIdx offset=$offset/$safeTotal: n=$n want=$wantTotal")
                break
            }
            val gotPayload = minOf(n - headerSize, wantPayload)
            System.arraycopy(chunk, headerSize, out, offset, gotPayload)
            offset += gotPayload
            chunkIdx++
            if (n < wantTotal) {
                log("xuGetCurChunkedV2 short chunk#$chunkIdx: n=$n want=$wantTotal offset=$offset/$safeTotal")
                break
            }
        }
        return if (offset > 0) out.copyOf(offset) else null
    }

    private fun switchCommand(conn: UsbDeviceConnection, subCmd: Int, targetCs: Int): Boolean {
        val payload = HikmicroPackets.buildSwitchCommandPayload(subCmd, targetCs)
        val n = xuSetCur(conn, HikmicroProtocolConstants.CS_SWITCH, payload)
        if (n < 0) {
            log("SwitchCommand(sub=0x${subCmd.toString(16)}, cs=0x${targetCs.toString(16)}) failed: $n")
        }
        return n >= 0
    }

    private fun xuGetLen(
        conn: UsbDeviceConnection,
        controlSelector: Int,
        timeoutMs: Int = CTRL_TIMEOUT_MS,
        logLabel: String? = null,
        pinned: Boolean = false
    ): Int {
        val buf = ByteArray(4)
        val n = conn.controlTransfer(
            HikmicroProtocolConstants.BM_REQUEST_TYPE_GET,
            HikmicroProtocolConstants.UVC_GET_LEN,
            HikmicroProtocolConstants.makeWValue(controlSelector),
            HikmicroProtocolConstants.makeWIndex(xuUnitId, vcInterfaceNum),
            buf,
            buf.size,
            timeoutMs
        )
        if (n < 2) {
            if (logLabel != null) {
                val msg = "GET_LEN[$logLabel] CS=0x${controlSelector.toString(16)} ret=$n -> fallback ${HikmicroProtocolConstants.DEFAULT_CTRL_BUF_LEN}"
                if (pinned) logSession(msg) else log(msg)
            }
            return HikmicroProtocolConstants.DEFAULT_CTRL_BUF_LEN
        }
        val bb = ByteBuffer.wrap(buf, 0, minOf(n, 4)).order(ByteOrder.LITTLE_ENDIAN)
        val len = if (n >= 4) bb.int else (bb.short.toInt() and 0xFFFF)
        if (logLabel != null) {
            val msg = "GET_LEN[$logLabel] CS=0x${controlSelector.toString(16)} ret=$n len=$len hex=[${hexPreview(buf, n, 4)}]"
            if (pinned) logSession(msg) else log(msg)
        }
        return if (len in 1..0x0100_0000) len else HikmicroProtocolConstants.DEFAULT_CTRL_BUF_LEN
    }

    private fun xuGetCur(
        conn: UsbDeviceConnection,
        controlSelector: Int,
        buf: ByteArray,
        timeoutMs: Int = CTRL_TIMEOUT_MS
    ): Int {
        return conn.controlTransfer(
            HikmicroProtocolConstants.BM_REQUEST_TYPE_GET,
            HikmicroProtocolConstants.UVC_GET_CUR,
            HikmicroProtocolConstants.makeWValue(controlSelector),
            HikmicroProtocolConstants.makeWIndex(xuUnitId, vcInterfaceNum),
            buf,
            buf.size,
            timeoutMs
        )
    }

    private fun xuGetCurLarge(
        conn: UsbDeviceConnection,
        controlSelector: Int,
        totalLen: Int,
        timeoutMs: Int = JPEG_TIMEOUT_MS
    ): ByteArray? {
        if (totalLen <= MAX_TRANSFER_BYTES) {
            val buf = ByteArray(totalLen)
            val n = xuGetCur(conn, controlSelector, buf, timeoutMs)
            return if (n > 0) buf.copyOf(n) else null
        }
        val out = ByteArray(totalLen)
        var offset = 0
        while (offset < totalLen) {
            val chunkSize = minOf(MAX_TRANSFER_BYTES, totalLen - offset)
            val chunk = ByteArray(chunkSize)
            val n = xuGetCur(conn, controlSelector, chunk, timeoutMs)
            if (n <= 0) break
            System.arraycopy(chunk, 0, out, offset, n)
            offset += n
            if (n < chunkSize) break
        }
        return if (offset > 0) out.copyOf(offset) else null
    }

    private fun xuSetCur(
        conn: UsbDeviceConnection,
        controlSelector: Int,
        payload: ByteArray,
        timeoutMs: Int = CTRL_TIMEOUT_MS
    ): Int {
        return conn.controlTransfer(
            HikmicroProtocolConstants.BM_REQUEST_TYPE_SET,
            HikmicroProtocolConstants.UVC_SET_CUR,
            HikmicroProtocolConstants.makeWValue(controlSelector),
            HikmicroProtocolConstants.makeWIndex(xuUnitId, vcInterfaceNum),
            payload,
            payload.size,
            timeoutMs
        )
    }

    private fun findInterface(device: UsbDevice, subclass: Int): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UvcConstants.USB_CLASS_VIDEO &&
                iface.interfaceSubclass == subclass
            ) {
                return iface
            }
        }
        return null
    }

    private fun findBulkInEndpoint(iface: UsbInterface): UsbEndpoint? {
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                ep.direction == UsbConstants.USB_DIR_IN
            ) {
                return ep
            }
        }
        return null
    }
}

private fun UvcConstants.makeWValueCompat(cs: Int): Int = (cs and 0xFF) shl 8
