package com.thermalscope.app.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 带全局单调序号的协议日志条目，保证跨驱动合并排序时同一毫秒内严格保持写入顺序
 */
data class ProtocolLogEntry(
    val timestampMs: Long,
    val seq: Long,
    val formatted: String
)

/**
 * 线程安全的协议日志缓冲：
 * - `sessionEntries` 固定保留每次连接的握手/描述符/参数初始化日志，不会被高频运行日志冲掉
 * - `runtimeEntries` 保留最近 [maxRuntimeEntries] 条运行时日志
 */
class ProtocolLogBuffer(
    private val prefix: String = "",
    private val maxSessionEntries: Int = 80,
    private val maxRuntimeEntries: Int = 420
) {
    companion object {
        private val globalSeq = AtomicLong(0L)
    }

    private val lock = Any()
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val sessionEntries = ArrayList<ProtocolLogEntry>(maxSessionEntries)
    private val runtimeEntries = ArrayDeque<ProtocolLogEntry>(maxRuntimeEntries)

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun log(msg: String, pinnedToSession: Boolean = false) {
        val now = System.currentTimeMillis()
        val seq = globalSeq.incrementAndGet()
        synchronized(lock) {
            val ts = timeFmt.format(Date(now))
            val text = if (prefix.isEmpty()) "[$ts] $msg" else "[$ts] $prefix $msg"
            val entry = ProtocolLogEntry(timestampMs = now, seq = seq, formatted = text)
            if (pinnedToSession && sessionEntries.size < maxSessionEntries) {
                sessionEntries.add(entry)
            } else {
                if (runtimeEntries.size >= maxRuntimeEntries) {
                    runtimeEntries.removeFirst()
                }
                runtimeEntries.addLast(entry)
            }
            _lines.value = buildCombinedFormattedLocked()
        }
    }

    fun resetSession() {
        synchronized(lock) {
            sessionEntries.clear()
            _lines.value = buildCombinedFormattedLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            sessionEntries.clear()
            runtimeEntries.clear()
            _lines.value = emptyList()
        }
    }

    fun snapshotSessionEntries(): List<ProtocolLogEntry> = synchronized(lock) {
        sessionEntries.toList()
    }

    fun snapshotRuntimeEntries(): List<ProtocolLogEntry> = synchronized(lock) {
        runtimeEntries.toList()
    }

    private fun buildCombinedFormattedLocked(): List<String> {
        val out = ArrayList<String>(sessionEntries.size + runtimeEntries.size)
        for (e in sessionEntries) out.add(e.formatted)
        for (e in runtimeEntries) out.add(e.formatted)
        return out
    }
}
