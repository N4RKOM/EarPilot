package com.n4r.earpilot.util

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AbortableCallTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    /** Like BluetoothSocket.connect(): ignores interruption and ends only when closed. */
    private class UninterruptibleConnect {
        private val closed = CountDownLatch(1)
        val closeCalls = AtomicInteger()

        fun connect() {
            while (!closed.await(10, TimeUnit.MILLISECONDS)) {
                Thread.interrupted() // swallow interruption, as the Bluetooth stack does
            }
            throw IOException("socket closed")
        }

        fun close() {
            closeCalls.incrementAndGet()
            closed.countDown()
        }
    }

    @Test
    fun `timeout returns promptly and closes the blocked call`() = runBlocking {
        val socket = UninterruptibleConnect()
        val started = System.nanoTime()

        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking { runAbortable(scope, 100, socket::close, socket::connect) }
        }

        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue("returned after $elapsedMs ms", elapsedMs < 2_000)
        assertEquals(1, socket.closeCalls.get())
    }

    @Test
    fun `cancelling the caller closes the blocked call`() = runBlocking {
        val socket = UninterruptibleConnect()
        val call = async(Dispatchers.Default) {
            runAbortable(scope, 60_000, socket::close, socket::connect)
        }
        delay(100)
        // Returns at once although connect() is still blocked until the close.
        withTimeout(2_000) { call.cancelAndJoin() }
        assertEquals(1, socket.closeCalls.get())
    }

    @Test
    fun `a finished call returns its result and never aborts`() = runBlocking {
        val aborts = AtomicInteger()
        val value = runAbortable(scope, 1_000, { aborts.incrementAndGet() }) { 42 }
        assertEquals(42, value)
        assertEquals(0, aborts.get())
    }

    @Test
    fun `a failed call reports its own error`() = runBlocking {
        val error = assertThrows(IOException::class.java) {
            runBlocking { runAbortable(scope, 1_000, {}) { throw IOException("refused") } }
        }
        assertEquals("refused", error.message)
    }
}
