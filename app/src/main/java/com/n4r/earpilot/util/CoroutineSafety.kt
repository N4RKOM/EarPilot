package com.n4r.earpilot.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Result wrapper for suspend work that preserves structured-concurrency cancellation.
 *
 * Kotlin's standard runCatching catches CancellationException, which can turn a cancelled
 * screen or service job into an ordinary command failure and let parent cleanup continue
 * under a false success path.
 */
internal suspend inline fun <T> runSuspendCatching(
    crossinline block: suspend () -> T,
): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

/** Serializes complete command transactions shared by the UI and companion service. */
internal class SuspendCommandGate {
    private val mutex = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock {
        block()
    }
}
