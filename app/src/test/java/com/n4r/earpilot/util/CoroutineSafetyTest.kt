package com.n4r.earpilot.util

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoroutineSafetyTest {
    @Test
    fun `suspend result wrapper rethrows cancellation`() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                runSuspendCatching<Unit> {
                    throw CancellationException("cancelled")
                }
            }
        }
    }

    @Test
    fun `suspend result wrapper keeps ordinary failures in Result`() = runBlocking {
        val result = runSuspendCatching<Unit> {
            error("failed")
        }

        assertTrue(result.isFailure)
        assertEquals("failed", result.exceptionOrNull()?.message)
    }

    @Test
    fun `command gate admits only one transaction at a time`() = runBlocking {
        val gate = SuspendCommandGate()
        val active = AtomicInteger()
        val maximumActive = AtomicInteger()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val first = async(Dispatchers.Default) {
            gate.run {
                val count = active.incrementAndGet()
                maximumActive.accumulateAndGet(count, ::maxOf)
                firstEntered.complete(Unit)
                releaseFirst.await()
                active.decrementAndGet()
            }
        }
        firstEntered.await()
        val second = async(Dispatchers.Default) {
            gate.run {
                val count = active.incrementAndGet()
                maximumActive.accumulateAndGet(count, ::maxOf)
                active.decrementAndGet()
            }
        }

        delay(50)
        assertEquals(1, maximumActive.get())
        releaseFirst.complete(Unit)
        awaitAll(first, second)
        assertEquals(1, maximumActive.get())
    }
}
