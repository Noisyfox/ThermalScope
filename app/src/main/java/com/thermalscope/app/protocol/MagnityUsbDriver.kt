package com.thermalscope.app.protocol

import android.content.Context
import android.hardware.usb.UsbConfiguration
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
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object RequestingPermission : ConnectionState
    data class Connecting(val step: String) : ConnectionState
    data class DownloadingCali(val progress: Float, val downloadedBytes: Int, val totalBytes: Int) : ConnectionState
    data class Streaming(val cameraInfo: CameraInfoBlock1, val caliTable: CalibrationTable?) : ConnectionState
    data class Error(val message: String) : ConnectionState
}

/**
 * 纯 Kotlin 实现的巨哥电子 (Magnity) USB OTG 驱动
 * 严格遵循 Android usbfs 单次 bulkTransfer <= 16384 字节限制，并序列化连接生命周期避免并发竞态。
 */
class MagnityUsbDriver(
    private val context: Context
) {
    companion object {
        // Android Linux usbfs USBDEVFS_BULK 单次传输硬上限 (16 KB)
        private const val USB_BULK_MAX_CHUNK = 16384
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cmdMutex = Mutex()
    private val lifecycleMutex = Mutex()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _rawFrames = MutableSharedFlow<RawThermalFrame>(extraBufferCapacity = 2)
    val rawFrames: SharedFlow<RawThermalFrame> = _rawFrames.asSharedFlow()

    private val _shutterBaseline = MutableStateFlow<FloatArray?>(null)
    val shutterBaseline: StateFlow<FloatArray?> = _shutterBaseline.asStateFlow()

    private val _isFfcRunning = MutableStateFlow(false)
    val isFfcRunning: StateFlow<Boolean> = _isFfcRunning.asStateFlow()

    private val logBuffer = ProtocolLogBuffer(prefix = "", maxSessionEntries = 40, maxRuntimeEntries = 200)
    val protocolLogs: StateFlow<List<String>> = logBuffer.lines

    @Volatile
    private var activeDevice: UsbDevice? = null
    @Volatile
    private var connection: UsbDeviceConnection? = null
    @Volatile
    private var claimedInterface: UsbInterface? = null

    private var epCmdOut: UsbEndpoint? = null
    private var epCmdIn: UsbEndpoint? = null
    private var epStreamIn: UsbEndpoint? = null
    private var epCaliInV1: UsbEndpoint? = null
    private var epCaliInV2: UsbEndpoint? = null

    private var connectJob: Job? = null
    private var streamJob: Job? = null
    private var currentCamInfo1: CameraInfoBlock1? = null
    private var currentCamInfo2: CameraInfoBlock2? = null
    private var currentCaliTable: CalibrationTable? = null

    // 原厂同款逐帧 Auto-FFC 状态机（预热 + 温漂 + 帧数兜底 + 帧驱动快门时序）
    @Volatile
    var smartAutoFfcEnabled: Boolean = true

    @Volatile
    private var autoFfcController: AutoFfcController? = null

    fun log(msg: String) {
        logBuffer.log(msg, pinnedToSession = false)
    }

    fun clearLogs() {
        logBuffer.clear()
    }

    fun snapshotSessionLogs(): List<ProtocolLogEntry> = logBuffer.snapshotSessionEntries()

    fun snapshotRuntimeLogs(): List<ProtocolLogEntry> = logBuffer.snapshotRuntimeEntries()

    fun findConnectedCameras(): List<UsbDevice> {
        return usbManager.deviceList.values.filter { isSupportedDevice(it) }
    }

    fun isSupportedDevice(device: UsbDevice): Boolean {
        return device.vendorId == MagnityProtocolConstants.VENDOR_ID &&
            (device.productId == MagnityProtocolConstants.PRODUCT_ID_CORE ||
                device.productId == MagnityProtocolConstants.PRODUCT_ID_TG)
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun markRequestingPermission() {
        _connectionState.value = ConnectionState.RequestingPermission
    }

    /**
     * 建立 USB 连接（带防重入与互斥保护）
     */
    fun connect(device: UsbDevice) {
        // 如果已经在连接或已连接到同一台设备，忽略重复触发（防止 onNewIntent + BroadcastReceiver 双重触发）
        val currentState = _connectionState.value
        if (activeDevice?.deviceId == device.deviceId &&
            (currentState is ConnectionState.Connecting ||
                currentState is ConnectionState.DownloadingCali ||
                currentState is ConnectionState.Streaming)
        ) {
            log("忽略重复连接请求: deviceId=${device.deviceId}")
            return
        }

        connectJob?.cancel()
        connectJob = scope.launch {
            lifecycleMutex.withLock {
                disconnectInternal(sendStopCmd = false)
                _connectionState.value = ConnectionState.Connecting("正在打开 USB 设备...")
                log("连接设备: VID=0x${device.vendorId.toString(16)}, PID=0x${device.productId.toString(16)}, name=${device.deviceName}, cfgs=${device.configurationCount}")

                if (!usbManager.hasPermission(device)) {
                    _connectionState.value = ConnectionState.Error("未授予 USB 访问权限")
                    log("错误: 缺少 USB 权限")
                    return@withLock
                }

                val conn = usbManager.openDevice(device)
                if (conn == null) {
                    _connectionState.value = ConnectionState.Error("无法打开 USB 设备连接")
                    log("错误: UsbManager.openDevice() 返回 null")
                    return@withLock
                }

                try {
                    // 1. 选择 Configuration，并从选中的 Configuration 获取 Interface 0
                    var selectedConfig: UsbConfiguration? = null
                    if (device.configurationCount > 0) {
                        val configs = (0 until device.configurationCount).map { device.getConfiguration(it) }
                        val cfg2 = configs.firstOrNull { it.id == 2 }
                        val cfg1 = configs.firstOrNull { it.id == 1 }
                        if (device.productId == MagnityProtocolConstants.PRODUCT_ID_CORE && cfg2 != null) {
                            val ok = conn.setConfiguration(cfg2)
                            log("setConfiguration(2) -> $ok")
                            if (ok) {
                                selectedConfig = cfg2
                            } else if (cfg1 != null) {
                                val ok1 = conn.setConfiguration(cfg1)
                                log("回退 setConfiguration(1) -> $ok1")
                                selectedConfig = cfg1
                            }
                        } else if (cfg1 != null) {
                            val ok1 = conn.setConfiguration(cfg1)
                            log("setConfiguration(1) -> $ok1")
                            selectedConfig = cfg1
                        }
                    }

                    val intf = if (selectedConfig != null && selectedConfig.interfaceCount > 0) {
                        selectedConfig.getInterface(0)
                    } else if (device.interfaceCount > 0) {
                        device.getInterface(0)
                    } else {
                        throw IllegalStateException("USB 设备不包含任何 Interface")
                    }

                    if (!conn.claimInterface(intf, true)) {
                        throw IllegalStateException("claimInterface(0) 失败")
                    }

                    activeDevice = device
                    connection = conn
                    claimedInterface = intf
                    resolveEndpoints(intf)
                    log("Interface 0 (cfg=${selectedConfig?.id ?: 0}) 已声明，共 ${intf.endpointCount} 个端点")

                    if (device.productId == MagnityProtocolConstants.PRODUCT_ID_TG) {
                        _connectionState.value = ConnectionState.Error(
                            "已识别 ThermoGroup (PID=0x0002) 设备，端点 EP0x01/EP0x82 已就绪；当前实时流驱动优先支持 CoreSDK (PID=0x0001)"
                        )
                        log("提示: 检测到 PID=0x0002 (ThermoGroupSDK 模式)")
                        return@withLock
                    }

                    // 2. 清理可能残留的旧状态：清空 EP 0x82 残余缓冲并停止旧流
                    drainStaleResponses(conn)

                    // 3. 读取相机信息块 1 & 2 (0x6BB6B66B / 0x6BB6B66C)
                    _connectionState.value = ConnectionState.Connecting("正在读取相机参数...")
                    val info1 = readCameraInfo1()
                        ?: throw IllegalStateException("读取相机信息块 1 (0x6BB6B66B) 超时或校验失败")
                    currentCamInfo1 = info1
                    log("相机信息1: SN=${info1.serialNumber}, FPA=${info1.fpaWidth}x${info1.fpaHeight}, FW=0x${info1.firmwareFlags.toString(16)}, CaliEP=0x${info1.caliEndpointAddress.toString(16)}")

                    val info2 = readCameraInfo2()
                    currentCamInfo2 = info2
                    if (info2 != null) {
                        log(
                            "相机信息2: collect=${info2.effectiveCollectFrames}f, " +
                                "closeDelay=${info2.effectiveCloseDelayFrames}f, " +
                                "openDelay=${info2.effectiveOpenDelayFrames}f, " +
                                "frameTrigger=${info2.effectiveFrameTrigger}f, " +
                                "tempTrigger=${String.format(Locale.US, "%.2f", info2.effectiveTempTriggerMilliC / 1000f)}℃, " +
                                "tempOffset=${info2.tempOffsetMilliC}m℃"
                        )
                    } else {
                        log("相机信息2: 未返回，使用默认 Auto-FFC 参数")
                    }

                    // 4. 查询并缓存/下载校准表 (0x6BB6B66F / 0x6BB6B670)
                    _connectionState.value = ConnectionState.Connecting("正在检查校准表...")
                    currentCaliTable = prepareCalibrationTable(info1)

                    // 5. 启动实时热成像数据流 (严格按 libcoresdk.so 顺序：先起读线程，等 50ms，再发 START_STREAM)
                    _connectionState.value = ConnectionState.Connecting("正在启动红外图像流...")
                    startStreamingLoop(info1)
                } catch (e: Exception) {
                    log("连接异常: ${e.message}")
                    _connectionState.value = ConnectionState.Error(e.message ?: "连接失败")
                    disconnectInternal(sendStopCmd = false)
                }
            }
        }
    }

    private fun resolveEndpoints(intf: UsbInterface) {
        epCmdOut = null
        epCmdIn = null
        epStreamIn = null
        epCaliInV1 = null
        epCaliInV2 = null

        for (i in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(i)
            val dir = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT"
            log("  端点[$i]: addr=0x${ep.address.toString(16)} ($dir), type=${ep.type}, maxPkt=${ep.maxPacketSize}")
            when (ep.address) {
                MagnityProtocolConstants.EP_CMD_OUT -> epCmdOut = ep
                MagnityProtocolConstants.EP_CMD_IN -> epCmdIn = ep
                MagnityProtocolConstants.EP_STREAM_IN -> epStreamIn = ep
                MagnityProtocolConstants.EP_CALI_IN_V1 -> epCaliInV1 = ep
                MagnityProtocolConstants.EP_CALI_IN_V2 -> epCaliInV2 = ep
            }
        }
        // 兼容回退：如果未找到 0x03 但存在 Bulk OUT (例如 0x02)，记录提示
        if (epCmdOut == null) {
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.direction == UsbConstants.USB_DIR_OUT && ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    epCmdOut = ep
                    log("回退使用 Bulk OUT 端点: 0x${ep.address.toString(16)}")
                    break
                }
            }
        }
    }

    private suspend fun drainStaleResponses(conn: UsbDeviceConnection) {
        val inEp = epCmdIn ?: return
        val buf = ByteArray(4096)
        val n = conn.bulkTransfer(inEp, buf, buf.size, 60)
        if (n > 0) {
            log("已清理 EP 0x82 残余数据: ${n}B")
        }
    }

    /**
     * 互斥保护的命令收发 (EP 0x03 OUT -> EP 0x82 IN)
     */
    private suspend fun sendCommand(packet: ByteArray): Pair<Int, ByteArray>? = cmdMutex.withLock {
        val conn = connection ?: return null
        val outEp = epCmdOut ?: return null
        val inEp = epCmdIn ?: return null

        val sent = conn.bulkTransfer(outEp, packet, packet.size, MagnityProtocolConstants.TIMEOUT_CMD_OUT_MS)
        if (sent != packet.size) {
            log("TX 失败 (ep=0x${outEp.address.toString(16)}, len=${packet.size}, ret=$sent)")
            return null
        }

        val respBuf = ByteArray(MagnityProtocolConstants.CMD_RESPONSE_MAX_BYTES)
        val received = conn.bulkTransfer(inEp, respBuf, respBuf.size, MagnityProtocolConstants.TIMEOUT_CMD_IN_MS)
        if (received < 4) {
            log("RX 超时或短包 (ep=0x${inEp.address.toString(16)}, ret=$received)")
            return null
        }
        return MagnityPacketCodec.parseResponseHeader(respBuf, received)
    }

    private suspend fun readCameraInfo1(): CameraInfoBlock1? {
        repeat(3) { attempt ->
            val resp = sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_GET_CAM_INFO_1))
            if (resp != null) {
                log("信息块1响应: respId=0x${resp.first.toString(16)}, len=${resp.second.size}B")
                if (resp.first == MagnityProtocolConstants.RESP_CAM_INFO_1) {
                    val parsed = MagnityPacketCodec.parseCameraInfo1(resp.second)
                    if (parsed != null) return parsed
                }
            }
            // 若首次失败，尝试发送一次 STOP_STREAM 复位相机状态机后再试
            if (attempt == 0) {
                log("尝试发送 STOP_STREAM (0x6BB6B674) 复位相机状态...")
                sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_STOP_STREAM))
            }
            log("读取信息块1重试 (${attempt + 1}/3)...")
            delay(80)
        }
        return null
    }

    private suspend fun readCameraInfo2(): CameraInfoBlock2? {
        val resp = sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_GET_CAM_INFO_2))
        if (resp != null && resp.first == MagnityProtocolConstants.RESP_CAM_INFO_2) {
            return MagnityPacketCodec.parseCameraInfo2(resp.second)
        }
        return null
    }

    private suspend fun prepareCalibrationTable(info1: CameraInfoBlock1): CalibrationTable? {
        val queryResp = sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_QUERY_CALI_INFO))
        if (queryResp == null ||
            (queryResp.first != MagnityProtocolConstants.RESP_CALI_INFO_1 &&
                queryResp.first != MagnityProtocolConstants.RESP_CALI_INFO_2)
        ) {
            log("未获取到校准表元数据，将使用默认响应系数")
            return null
        }

        val meta = MagnityPacketCodec.parseCaliMetadata(queryResp.second) ?: return null
        log("校准表元数据: size=${meta.fileSize}B, ts=${meta.timestamp}")
        if (!meta.isValid) return null

        val cacheFile = MagnityCaliParser.getCacheFile(context.filesDir, info1.serialNumber, meta)
        if (MagnityCaliParser.hasValidCache(context.filesDir, info1.serialNumber, meta)) {
            log("命中本地校准表缓存: ${cacheFile.name}")
            return MagnityCaliParser.parse(cacheFile.readBytes(), info1.fpaWidth, info1.fpaHeight)
        }

        val caliEp = if (info1.caliEndpointAddress == MagnityProtocolConstants.EP_CALI_IN_V1) {
            epCaliInV1 ?: epCaliInV2
        } else {
            epCaliInV2 ?: epCaliInV1
        }
        val conn = connection
        if (caliEp == null || conn == null) {
            log("未找到校准下载端点 0x${info1.caliEndpointAddress.toString(16)}，跳过下载")
            return null
        }

        log("开始下载校准表 (${meta.fileSize}B) via EP 0x${caliEp.address.toString(16)} (16KB 分块)...")
        val dlResp = sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_DOWNLOAD_CALI))
        if (dlResp == null) {
            log("触发校准表下载指令 0x6BB6B670 失败")
            return null
        }

        val total = meta.fileSize
        var remaining = total
        var downloaded = 0
        // 严格遵守 Android usbfs 16KB 单次传输限制
        val chunkBuf = ByteArray(USB_BULK_MAX_CHUNK)
        val tempFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")

        try {
            FileOutputStream(tempFile).use { fos ->
                while (remaining > 0) {
                    val toRead = minOf(remaining, USB_BULK_MAX_CHUNK)
                    val read = conn.bulkTransfer(caliEp, chunkBuf, toRead, MagnityProtocolConstants.TIMEOUT_CALI_IN_MS)
                    if (read <= 0) {
                        log("校准表下载中断 (ret=$read, 已下载 $downloaded/$total)")
                        tempFile.delete()
                        return null
                    }
                    fos.write(chunkBuf, 0, read)
                    downloaded += read
                    remaining -= read
                    _connectionState.value = ConnectionState.DownloadingCali(
                        progress = downloaded.toFloat() / total.toFloat(),
                        downloadedBytes = downloaded,
                        totalBytes = total
                    )
                }
            }
            tempFile.renameTo(cacheFile)
            log("校准表下载完成并已缓存: ${cacheFile.name}")
            return MagnityCaliParser.parse(cacheFile.readBytes(), info1.fpaWidth, info1.fpaHeight)
        } catch (e: Exception) {
            log("校准表写入失败: ${e.message}")
            tempFile.delete()
            return null
        }
    }

    private suspend fun startStreamingLoop(info1: CameraInfoBlock1) {
        val streamEp = epStreamIn ?: throw IllegalStateException("未找到图像流端点 EP 0x81")
        val conn = connection ?: throw IllegalStateException("USB 连接已关闭")

        val ffcCtrl = AutoFfcController(info1.hwType, currentCamInfo2)
        autoFfcController = ffcCtrl
        _isFfcRunning.value = false
        val synchronizer = ThermalFrameSynchronizer(info1.fpaWidth, info1.fpaHeight)
        // 严格遵守 Android usbfs 单次 bulkTransfer <= 16384 字节上限！
        val readBuf = ByteArray(USB_BULK_MAX_CHUNK)

        // 1. 严格按 libcoresdk.so @ 0x4a536 先启动 EP 0x81 读循环
        streamJob?.cancel()
        streamJob = scope.launch {
            var consecutiveErrors = 0
            var totalFrames = 0
            log(
                "EP 0x81 读线程启动 (chunk=${readBuf.size}B, expectedFrame=${info1.totalFrameBytes}B, " +
                    "hwType=${info1.hwType}, autoFFC=${if (smartAutoFfcEnabled) "智能" else "关闭"})"
            )
            while (isActive && connection === conn) {
                val n = conn.bulkTransfer(streamEp, readBuf, readBuf.size, MagnityProtocolConstants.TIMEOUT_STREAM_IN_MS)
                if (n > 0) {
                    consecutiveErrors = 0
                    val frames = synchronizer.feed(readBuf, n)
                    for (frame in frames) {
                        totalFrames++
                        if (totalFrames == 1) {
                            log("首帧同步成功! idx=${frame.frameIndex}, ${frame.width}x${frame.height}, fpa=${frame.fpaTempMilliC / 1000f}℃")
                        }
                        handleIncomingFrame(frame, ffcCtrl)
                    }
                } else {
                    consecutiveErrors++
                    if (consecutiveErrors == 1 || consecutiveErrors % 5 == 0) {
                        log("EP 0x81 读取返回 $n (连续 $consecutiveErrors 次)")
                    }
                    if (consecutiveErrors >= 20) {
                        log("连续 $consecutiveErrors 次读取超时，判定设备断开")
                        _connectionState.value = ConnectionState.Error("热成像数据流中断，请检查 OTG 连接")
                        scope.launch {
                            lifecycleMutex.withLock { disconnectInternal(sendStopCmd = false) }
                        }
                        break
                    }
                    delay(15)
                }
            }
        }

        // 2. 等待 50ms（与 libcoresdk.so @ 0x4a53e usleep(50000) 完全一致）
        delay(50)

        // 3. 发送 START_STREAM (0x6BB6B673)
        val startAck = sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_START_STREAM))
        log("发送 START_STREAM (0x6BB6B673) -> ${if (startAck != null) "ACK 0x${startAck.first.toString(16)}" else "无响应"}")
        _connectionState.value = ConnectionState.Streaming(info1, currentCaliTable)
    }

    private fun handleIncomingFrame(frame: RawThermalFrame, ffcCtrl: AutoFfcController) {
        val decision = ffcCtrl.onFrame(frame, smartAutoEnabled = smartAutoFfcEnabled)

        if (_isFfcRunning.value != decision.isShutterActive) {
            _isFfcRunning.value = decision.isShutterActive
        }

        decision.completedBaseline?.let { baseline ->
            _shutterBaseline.value = baseline
            log("FFC 快门本底采集完成 (${baseline.size} 像素)")
        }

        when (decision.action) {
            FfcShutterAction.CLOSE_SHUTTER -> {
                val reason = decision.triggerDetail ?: decision.triggerReason?.name ?: "FFC"
                log("FFC 触发 [$reason]: 闭合快门 (0x6BB6B672 arg=0)")
                scope.launch {
                    sendCommand(MagnityPacketCodec.encodeCommandWithArg(MagnityProtocolConstants.CMD_SHUTTER_CTRL, 0))
                }
            }
            FfcShutterAction.OPEN_SHUTTER -> {
                log("FFC: 打开快门 (0x6BB6B672 arg=1)")
                scope.launch {
                    sendCommand(MagnityPacketCodec.encodeCommandWithArg(MagnityProtocolConstants.CMD_SHUTTER_CTRL, 1))
                }
            }
            FfcShutterAction.NONE -> Unit
        }

        if (decision.emitFrame && decision.adjustedFrame != null) {
            _rawFrames.tryEmit(decision.adjustedFrame)
        }
    }

    /**
     * 请求手动/外部快门 FFC 校准（进入同一帧驱动状态机，零闪屏、不阻塞读流）
     */
    fun triggerFfc() {
        if (connection == null) return
        val ctrl = autoFfcController ?: return
        if (ctrl.isRunning()) return
        ctrl.requestManualFfc(FfcTriggerReason.MANUAL)
    }

    fun disconnect() {
        connectJob?.cancel()
        scope.launch {
            lifecycleMutex.withLock {
                disconnectInternal(sendStopCmd = true)
                _connectionState.value = ConnectionState.Disconnected
            }
        }
    }

    private suspend fun disconnectInternal(sendStopCmd: Boolean) {
        streamJob?.cancel()
        streamJob = null
        autoFfcController = null
        _isFfcRunning.value = false
        if (sendStopCmd && connection != null) {
            try {
                sendCommand(MagnityPacketCodec.encodeCommand(MagnityProtocolConstants.CMD_STOP_STREAM))
                log("已发送 STOP_STREAM (0x6BB6B674)")
            } catch (_: Exception) {
            }
        }
        try {
            claimedInterface?.let { connection?.releaseInterface(it) }
        } catch (_: Exception) {
        }
        try {
            connection?.close()
        } catch (_: Exception) {
        }
        claimedInterface = null
        connection = null
        activeDevice = null
        epCmdOut = null
        epCmdIn = null
        epStreamIn = null
        epCaliInV1 = null
        epCaliInV2 = null
    }
}
