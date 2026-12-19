package com.n4r.earpilot.util

import com.n4r.earpilot.protocol.toHex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

data class LogEntry(val time: String, val direction: String, val message: String)

@Singleton
class AppLog @Inject constructor() {
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries = _entries.asStateFlow()
    private val entryLock = Any()
    @Volatile private var rawCaptureEnabled = false

    fun rawRx(hex: String) = addRaw("RX", hex)

    fun rawTx(hex: String) = addRaw("TX", hex)

    /** Formats the bytes only when raw capture is on; RX chunks arrive continuously. */
    fun rawRx(bytes: ByteArray) {
        if (rawCaptureEnabled) rawRx(bytes.toHex(" "))
    }

    fun rawTx(bytes: ByteArray) {
        if (rawCaptureEnabled) rawTx(bytes.toHex(" "))
    }

    fun info(message: String) = add("INFO", message)
    fun error(message: String) = add("ERROR", message)
    fun clear() = synchronized(entryLock) { _entries.value = emptyList() }

    fun setRawCaptureEnabled(enabled: Boolean) = synchronized(entryLock) {
        rawCaptureEnabled = enabled
        if (!enabled) {
            _entries.update { entries -> entries.filterNot(LogEntry::isRaw) }
        }
    }

    fun exportText(includeRaw: Boolean = false): String {
        val snapshot = synchronized(entryLock) {
            _entries.value.filter { includeRaw || !it.isRaw() }
        }
        return buildString {
            appendLine("RLME Diagnostics log")
            appendLine("Exported: ${java.time.LocalDateTime.now()}")
            appendLine()
            snapshot.forEach { entry ->
                append(entry.time)
                append('\t')
                append(entry.direction)
                append('\t')
                appendLine(entry.message)
            }
        }
    }

    private fun addRaw(direction: String, message: String) = synchronized(entryLock) {
        if (rawCaptureEnabled) addLocked(direction, message)
    }

    private fun add(direction: String, message: String) = synchronized(entryLock) {
        addLocked(direction, message)
    }

    private fun addLocked(direction: String, message: String) {
        Timber.d("%s %s", direction, message)
        val entry = LogEntry(LocalTime.now().format(TIME_FORMATTER), direction, message)
        _entries.update { entries -> appendBounded(entries, entry, MAX_ENTRIES) }
    }

    private companion object {
        const val MAX_ENTRIES = 500
        val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}

private fun LogEntry.isRaw(): Boolean = direction == "RX" || direction == "TX"

internal fun <T> appendBounded(entries: List<T>, entry: T, limit: Int): List<T> {
    require(limit > 0) { "Bounded log limit must be positive" }
    val retainedCount = minOf(entries.size, limit - 1)
    val firstRetainedIndex = entries.size - retainedCount
    return ArrayList<T>(retainedCount + 1).apply {
        for (index in firstRetainedIndex until entries.size) add(entries[index])
        add(entry)
    }
}
