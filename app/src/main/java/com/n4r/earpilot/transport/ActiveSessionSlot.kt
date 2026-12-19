package com.n4r.earpilot.transport

import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks ownership by identity so a stale callback cannot clear a newer session.
 *
 * Resource cleanup and state transitions still belong to the caller's lifecycle
 * lock; this slot only makes the ownership check explicit and testable.
 */
internal class ActiveSessionSlot<T : Any> {
    private val reference = AtomicReference<T?>(null)

    fun current(): T? = reference.get()

    fun replace(next: T): T? = reference.getAndSet(next)

    fun clear(): T? = reference.getAndSet(null)

    fun clearIfCurrent(expected: T): Boolean = reference.compareAndSet(expected, null)

    fun isCurrent(expected: T): Boolean = reference.get() === expected
}
