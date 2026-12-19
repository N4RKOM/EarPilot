package com.n4r.earpilot.protocol

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Independent wrapping UInt8 counter for each Bluetooth address. */
@Singleton
class TransferIdManager @Inject constructor() {
    private val counters = ConcurrentHashMap<String, AtomicInteger>()

    fun next(address: String): Int = counters
        .computeIfAbsent(address.uppercase()) { AtomicInteger(0) }
        .getAndUpdate { (it + 1) and 0xFF }

    fun clear(address: String) {
        counters.remove(address.uppercase())
    }
}
