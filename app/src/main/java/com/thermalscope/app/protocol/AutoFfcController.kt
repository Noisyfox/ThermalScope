package com.thermalscope.app.protocol

import kotlin.math.abs

/**
 * 自动快门校准触发原因（用于协议诊断日志与单元测试验证）
 */
enum class FfcTriggerReason {
    INITIAL,
    WARMUP,
    TEMP_DRIFT,
    FRAME_LIMIT,
    MANUAL
}

/**
 * 逐帧状态机向驱动层返回的指令动作
 */
enum class FfcShutterAction {
    NONE,
    CLOSE_SHUTTER,
    OPEN_SHUTTER
}

/**
 * 单帧处理结果
 */
data class FfcFrameDecision(
    val action: FfcShutterAction = FfcShutterAction.NONE,
    val triggerReason: FfcTriggerReason? = null,
    val triggerDetail: String? = null,
    val isShutterActive: Boolean = false,
    val emitFrame: Boolean = true,
    val adjustedFrame: RawThermalFrame? = null,
    val completedBaseline: FloatArray? = null
)

/**
 * 严格复刻原厂 libcoresdk.so (@ 0x4faf8 - 0x4fde0) 的逐帧自动校准 (Auto-FFC) 状态机：
 * 1. 开机丢弃最初不稳定帧（hwType 1/2 丢弃 19 帧，hwType 4 丢弃 7 帧）
 * 2. 上电首帧必执行一次快门本底采集
 * 3. 开机预热期高频补校准（应对通电初期探测器快速升温漂移）
 * 4. 最小冷却期后，监测焦平面温漂 |fpaTemp - lastFfcFpaTemp| > ffcTempTriggerMilliC 即刻触发
 * 5. 超过最大帧数间隔 ffcFrameTrigger 强制兜底校准
 * 6. 帧驱动快门时序：关快门等待 closeDelayFrames -> 采集 collectFrames 计算均值本底 -> 开快门等待 openDelayFrames
 */
class AutoFfcController(
    private val hwType: Int,
    info2: CameraInfoBlock2?
) {
    val collectFrames: Int = info2?.effectiveCollectFrames ?: 6
    val closeDelayFrames: Int = info2?.effectiveCloseDelayFrames ?: 5
    val openDelayFrames: Int = info2?.effectiveOpenDelayFrames ?: 3
    val ffcFrameTrigger: Int = info2?.effectiveFrameTrigger ?: 4500
    val ffcTempTriggerMilliC: Int = info2?.effectiveTempTriggerMilliC ?: 500
    val tempOffsetMilliC: Int = info2?.tempOffsetMilliC ?: 0

    val shutterTotalFrames: Int = closeDelayFrames + collectFrames + openDelayFrames

    private val isFastWarmupModule: Boolean = hwType in 0..6 && ((1 shl hwType) and 0x69) != 0
    val minCooldownFrames: Int = if (isFastWarmupModule) 30 else 100

    private var totalFrames: Int = 0
    private var framesSinceFfc: Int = -1
    private var warmupCount: Int = 0
    private var lastFfcFpaTempMilliC: Int = 0
    private var isShutterActive: Boolean = false

    @Volatile
    private var manualFfcPending: Boolean = false
    @Volatile
    private var manualReason: FfcTriggerReason = FfcTriggerReason.MANUAL

    private var accumulator: DoubleArray? = null
    private var collectedCount: Int = 0

    fun requestManualFfc(reason: FfcTriggerReason = FfcTriggerReason.MANUAL) {
        if (!isShutterActive) {
            manualReason = reason
            manualFfcPending = true
        }
    }

    fun isRunning(): Boolean = isShutterActive

    fun reset() {
        totalFrames = 0
        framesSinceFfc = -1
        warmupCount = 0
        lastFfcFpaTempMilliC = 0
        isShutterActive = false
        manualFfcPending = false
        accumulator = null
        collectedCount = 0
    }

    /**
     * 每收到一帧原始热成像帧调用一次
     * @param smartAutoEnabled true 表示启用原厂智能自动校准（预热 + 温漂 + 帧数兜底）；false 表示仅手动/外部触发
     */
    fun onFrame(frame: RawThermalFrame, smartAutoEnabled: Boolean): FfcFrameDecision {
        totalFrames++

        // 1. 丢弃开机最初不稳定帧 (libcoresdk.so @ 0x4fb38..0x4fb52)
        if (hwType == 1 || hwType == 2) {
            if (totalFrames < 20) {
                return FfcFrameDecision(emitFrame = false, isShutterActive = false)
            }
        } else if (hwType == 4 && totalFrames <= 7) {
            return FfcFrameDecision(emitFrame = false, isShutterActive = false)
        }

        // 2. 应用 CameraInfo2 温度补偿偏移 (libcoresdk.so @ 0x4fb60..0x4fb6c)
        val adjusted = if (tempOffsetMilliC != 0) {
            frame.copy(
                fpaTempMilliC = frame.fpaTempMilliC + tempOffsetMilliC,
                shutterTempMilliC = frame.shutterTempMilliC + tempOffsetMilliC
            )
        } else {
            frame
        }

        // 3. 上电首帧必触发一次 FFC (libcoresdk.so @ 0x4fb88..0x4fc3e)
        if (framesSinceFfc < 0) {
            return startShutterCycle(
                fpaTempMilliC = adjusted.fpaTempMilliC,
                reason = FfcTriggerReason.INITIAL,
                detail = "首帧校准 (FPA=${adjusted.fpaTempMilliC / 1000f}℃)"
            )
        }

        framesSinceFfc++

        // 4. 快门闭合等待阶段 (1 .. closeDelayFrames)
        if (framesSinceFfc <= closeDelayFrames) {
            return FfcFrameDecision(
                isShutterActive = true,
                emitFrame = false
            )
        }

        // 5. 本底采集阶段 (closeDelayFrames+1 .. closeDelayFrames+collectFrames)
        val collectEnd = closeDelayFrames + collectFrames
        if (framesSinceFfc <= collectEnd) {
            val count = adjusted.rawPixels.size
            val acc = accumulator?.takeIf { it.size == count } ?: DoubleArray(count).also {
                accumulator = it
                collectedCount = 0
            }
            for (i in 0 until count) {
                acc[i] += adjusted.rawPixels[i].toDouble()
            }
            collectedCount++

            if (framesSinceFfc == collectEnd) {
                val baseline = FloatArray(count) { i -> (acc[i] / collectedCount).toFloat() }
                accumulator = null
                collectedCount = 0
                return FfcFrameDecision(
                    action = FfcShutterAction.OPEN_SHUTTER,
                    isShutterActive = true,
                    emitFrame = false,
                    completedBaseline = baseline
                )
            }
            return FfcFrameDecision(
                isShutterActive = true,
                emitFrame = false
            )
        }

        // 6. 快门打开等待阶段 (collectEnd+1 .. shutterTotalFrames)
        if (framesSinceFfc <= shutterTotalFrames) {
            return FfcFrameDecision(
                isShutterActive = true,
                emitFrame = false
            )
        }

        // 快门周期已结束，恢复正常出流
        isShutterActive = false

        // 7. 处理外部手动/定时触发请求
        if (manualFfcPending) {
            manualFfcPending = false
            return startShutterCycle(
                fpaTempMilliC = adjusted.fpaTempMilliC,
                reason = manualReason,
                detail = "手动/定时校准 (FPA=${adjusted.fpaTempMilliC / 1000f}℃)"
            )
        }

        // 8. 原厂智能自动校准判定 (libcoresdk.so @ 0x4fbde..0x4fd5c)
        if (smartAutoEnabled) {
            // 8a. 开机预热期高频补校准
            if (isFastWarmupModule) {
                if (warmupCount == 0 && framesSinceFfc == 75) {
                    warmupCount = 1
                    return startShutterCycle(
                        fpaTempMilliC = adjusted.fpaTempMilliC,
                        reason = FfcTriggerReason.WARMUP,
                        detail = "开机预热补校 #1 (frame=75)"
                    )
                }
            } else {
                val warmupTarget = (130 - shutterTotalFrames).coerceAtLeast(30)
                if (warmupCount <= 4 && framesSinceFfc == warmupTarget) {
                    warmupCount++
                    return startShutterCycle(
                        fpaTempMilliC = adjusted.fpaTempMilliC,
                        reason = FfcTriggerReason.WARMUP,
                        detail = "开机预热补校 #$warmupCount (frame=$framesSinceFfc)"
                    )
                }
            }

            // 8b. 最大帧数间隔兜底触发
            if (framesSinceFfc >= shutterTotalFrames + ffcFrameTrigger) {
                return startShutterCycle(
                    fpaTempMilliC = adjusted.fpaTempMilliC,
                    reason = FfcTriggerReason.FRAME_LIMIT,
                    detail = "帧数间隔兜底 ($framesSinceFfc >= ${shutterTotalFrames + ffcFrameTrigger})"
                )
            }

            // 8c. 最小冷却期后监测焦平面温漂
            if (framesSinceFfc >= shutterTotalFrames + minCooldownFrames) {
                val driftMilliC = abs(adjusted.fpaTempMilliC - lastFfcFpaTempMilliC)
                if (driftMilliC > ffcTempTriggerMilliC) {
                    return startShutterCycle(
                        fpaTempMilliC = adjusted.fpaTempMilliC,
                        reason = FfcTriggerReason.TEMP_DRIFT,
                        detail = "焦平面温漂 Δ${driftMilliC / 1000f}℃ > ${ffcTempTriggerMilliC / 1000f}℃"
                    )
                }
            }
        }

        return FfcFrameDecision(
            isShutterActive = false,
            emitFrame = true,
            adjustedFrame = adjusted
        )
    }

    private fun startShutterCycle(
        fpaTempMilliC: Int,
        reason: FfcTriggerReason,
        detail: String
    ): FfcFrameDecision {
        isShutterActive = true
        framesSinceFfc = 0
        lastFfcFpaTempMilliC = fpaTempMilliC
        accumulator = null
        collectedCount = 0
        return FfcFrameDecision(
            action = FfcShutterAction.CLOSE_SHUTTER,
            triggerReason = reason,
            triggerDetail = detail,
            isShutterActive = true,
            emitFrame = false
        )
    }
}
