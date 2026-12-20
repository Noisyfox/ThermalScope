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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    private val _protocolLogs = MutableStateFlow<List<String>>(emptyList())
    val protocolLogs: StateFlow<List<String>> = _protocolLogs.asStateFlow()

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
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun log(msg: String) {
        val line = "[${timeFmt.format(Date())}] [HIK] $msg"
        _protocolLogs.value = (_protocolLogs.value + line).takeLast(500)
    }

    fun clearLogs() {
        _protocolLogs.value = emptyList()
    }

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
                _connectionState.value = ConnectionState.Connecting("正在打开海康微影 UVC 设备...")
                log("Connecting VID=0x${device.vendorId.toString(16)} PID=0x${device.productId.toString(16)} name=${device.productName}")

                val conn = usbManager.openDevice(device)
                if (conn == null) {
                    val msg = "无法打开 USB 设备（请确认已授予相机与 USB 权限）"
                    log(msg)
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock
                }

                // 1. 解析全部 UVC 描述符
                val descInfo = UvcDescriptorParser.parse(conn.rawDescriptors)
                log("UVC XU units=${descInfo.extensionUnitIds.map { "0x${it.toString(16)}" }}, frames=${descInfo.frames.size}")
                descInfo.frames.forEachIndexed { idx, f ->
                    log("  frame[$idx]: $f")
                }

                // 2. 占用 VideoControl (if#0)
                val vcIface = findInterface(device, UvcConstants.USB_SUBCLASS_VIDEOCONTROL)
                if (vcIface == null) {
                    conn.close()
                    val msg = "未找到 UVC VideoControl 接口"
                    log(msg)
                    _connectionState.value = ConnectionState.Error(msg)
                    return@withLock
                }
                if (!claimWithRetry(conn, vcIface)) {
                    conn.close()
                    val msg = "无法占用 UVC VideoControl 接口 #${vcIface.id}"
                    log(msg)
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
                log("Claimed VC if#$vcInterfaceNum, XU unitId=0x${xuUnitId.toString(16)}")

                // 3. 探测协议版本 (CS = 0x04) 及查询基础参数
                val version = detectDeviceVersion(conn)
                isProtocolV2 = version.startsWith(HikmicroProtocolConstants.V2_PROTOCOL_VERSION)
                log("Protocol version='$version' (isV2=$isProtocolV2)")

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
                        log("Claimed VS if#$vsInterfaceNum, Bulk IN EP=0x${bulkIn.address.toString(16)} maxPkt=${bulkIn.maxPacketSize}")

                        val candidate = descInfo.pickBestFrame()
                        if (candidate != null) {
                            negotiated = negotiateUvcStream(conn, vsInterfaceNum, candidate)
                            activeFrameDesc = negotiated
                        } else {
                            log("No UVC frame descriptor parsed; will probe default control")
                        }
                    } else {
                        log("claimInterface VS if#${vsIface.id} failed")
                    }
                } else {
                    log("No VS Bulk IN endpoint found (vsIface=$vsIface, bulkIn=$bulkIn)")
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
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_SYSTEM, logLabel = "SYS_INFO").coerceIn(1, 512)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_SYSTEM, buf)
            log("SYS_DEVICE_INFO (CS=0x01,sub=0x01): len=$len read=$n hex=[${hexPreview(buf, n, 24)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_ALG_VERSION, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "ALG_VER").coerceIn(1, 256)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            val algStr = if (n > 0) HikmicroPackets.parseVersionString(buf, n) else ""
            log("THERMAL_ALG_VERSION (CS=0x03,sub=0x04): len=$len read=$n str='$algStr' hex=[${hexPreview(buf, n, 24)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_STREAM_PARAM, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "STREAM_PARAM").coerceIn(1, 64)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            val coding = if (n >= 2) HikmicroPackets.parseThermalStreamParam(buf, 0) else null
            log("THERMAL_STREAM_PARAM (CS=0x03,sub=0x05): len=$len read=$n codingType=$coding hex=[${hexPreview(buf, n, 16)}]")
        }
        if (switchCommand(conn, HikmicroProtocolConstants.SUB_THERM_BASIC_PARAM, HikmicroProtocolConstants.CS_THERMOMETRY)) {
            val len = xuGetLen(conn, HikmicroProtocolConstants.CS_THERMOMETRY, logLabel = "BASIC_PARAM").coerceIn(1, 256)
            val buf = ByteArray(len)
            val n = xuGetCur(conn, HikmicroProtocolConstants.CS_THERMOMETRY, buf)
            log("THERMOMETRY_BASIC_PARAM (CS=0x03,sub=0x01): len=$len read=$n hex=[${hexPreview(buf, n, 32)}]")
        }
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
        log("UVC SET_CUR PROBE ($target): ret=$setProbe")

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
        log("UVC GET_CUR PROBE: ret=$getProbe ctrl=$negotiatedCtrl")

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
        log("UVC SET_CUR COMMIT: ret=$setCommit")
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
            log("UVC Bulk IN stream loop started on EP 0x${ep.address.toString(16)}")

            while (isActive && connection === conn) {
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
                    log("First UVC packet: len=$n head=[$hdrHex]")
                }

                val assembled = assembler.feed(pkt, n) ?: continue
                val bitmap = decodeVideoFrame(assembled, frameDesc)
                if (bitmap != null) {
                    frameIndex++
                    if (frameIndex == 1 || frameIndex % 100 == 0) {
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
            while (isActive && connection === conn) {
                val frame = fetchJpegWithAppendFrame(conn)
                if (frame != null) {
                    consecutiveErrors = 0
                    if (frameIndex == 1 || frameIndex % 20 == 0) {
                        log("P2P temp frame #$frameIndex: ${frame.width}x${frame.height} bpp=${frame.temperatureDataLength} scale=${frame.scale} offset=${frame.offset} p2pLen=${frame.p2pData.size}")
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
                            log("P2P decoded OK #$frameIndex: min=${"%.1f".format(mn)}C max=${"%.1f".format(mx)}C mid=${"%.1f".format(mid)}C")
                        }
                        _tempFrames.tryEmit(
                            HikmicroTempFrame(
                                width = frame.width,
                                height = frame.height,
                                tempsC = temps,
                                frameIndex = frameIndex++
                            )
                        )
                    } else if (frameIndex == 1) {
                        log("P2P decode returned null (p2pLen=${frame.p2pData.size}, ${frame.width}x${frame.height}, bpp=${frame.temperatureDataLength})")
                    }
                } else {
                    consecutiveErrors++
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
     * 触发手动快门校正 (FFC)：`CS = 0x02, sub = 0x03` (`USB_SET_IMAGE_MANUAL_CORRECT`)
     */
    fun triggerFfc() {
        val conn = connection ?: return
        if (_isFfcRunning.value) return
        scope.launch {
            _isFfcRunning.value = true
            try {
                log("Triggering manual shutter correction (FFC)...")
                ctrlMutex.withLock {
                    val swOk = switchCommand(
                        conn,
                        subCmd = HikmicroProtocolConstants.SUB_IMAGE_MANUAL_CORRECT,
                        targetCs = HikmicroProtocolConstants.CS_IMAGE
                    )
                    val ret = xuSetCur(conn, HikmicroProtocolConstants.CS_IMAGE, byteArrayOf(0x01))
                    log("FFC switchOk=$swOk SET_CUR(CS=0x02,sub=0x03) result=$ret")
                    // 查询设备命令状态字节（GetUVCLastError）确认快门是否执行完成或报错
                    val stLen = xuGetLen(conn, HikmicroProtocolConstants.CS_SYSTEM, logLabel = "FFC_STATUS").coerceIn(1, 16)
                    val stBuf = ByteArray(stLen)
                    val stN = xuGetCur(conn, HikmicroProtocolConstants.CS_SYSTEM, stBuf)
                    log("FFC status read=$stN hex=[${hexPreview(stBuf, stN, 8)}]")
                }
                delay(1200)
            } finally {
                _isFfcRunning.value = false
            }
        }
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
            val lenStep1 = xuGetLen(
                conn,
                cs,
                timeoutMs = JPEG_TIMEOUT_MS,
                logLabel = if (isVerboseFrame) "P2P" else null
            )
            if (lenStep1 <= 0) {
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
        logLabel: String? = null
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
                log("GET_LEN[$logLabel] CS=0x${controlSelector.toString(16)} ret=$n -> fallback ${HikmicroProtocolConstants.DEFAULT_CTRL_BUF_LEN}")
            }
            return HikmicroProtocolConstants.DEFAULT_CTRL_BUF_LEN
        }
        val bb = ByteBuffer.wrap(buf, 0, minOf(n, 4)).order(ByteOrder.LITTLE_ENDIAN)
        val len = if (n >= 4) bb.int else (bb.short.toInt() and 0xFFFF)
        if (logLabel != null) {
            log("GET_LEN[$logLabel] CS=0x${controlSelector.toString(16)} ret=$n len=$len hex=[${hexPreview(buf, n, 4)}]")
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
