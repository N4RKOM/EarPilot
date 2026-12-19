package com.n4r.earpilot.scenario

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Whether Do Not Disturb (or a focus mode built on it) silences notifications. Reading the
 * filter needs no permission; only changing it would.
 */
internal fun doNotDisturbFlow(context: Context): Flow<Boolean?> {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return flowOf(null)
    return callbackFlow {
        fun publish() {
            trySend(isDndOn(manager.currentInterruptionFilter))
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = publish()
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        publish()
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }.distinctUntilChanged()
}

internal fun isDndOn(filter: Int): Boolean? = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_ALL -> false
    NotificationManager.INTERRUPTION_FILTER_PRIORITY,
    NotificationManager.INTERRUPTION_FILTER_ALARMS,
    NotificationManager.INTERRUPTION_FILTER_NONE,
    -> true
    else -> null
}

/**
 * A call is in progress: the audio system is in call or communication mode. This covers
 * phone calls and messenger calls alike and needs no phone permission. Ringing does not count.
 */
internal fun callActiveFlow(context: Context): Flow<Boolean?> {
    val audio = context.getSystemService(AudioManager::class.java) ?: return flowOf(null)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return callbackFlow {
            val listener = AudioManager.OnModeChangedListener { mode -> trySend(isCallMode(mode)) }
            trySend(isCallMode(audio.mode))
            audio.addOnModeChangedListener(ContextCompat.getMainExecutor(context), listener)
            awaitClose { runCatching { audio.removeOnModeChangedListener(listener) } }
        }.distinctUntilChanged()
    }
    // No mode callback before Android 12: a light poll while a call scenario exists.
    return flow {
        while (true) {
            emit(isCallMode(audio.mode))
            delay(CALL_POLL_MS)
        }
    }.distinctUntilChanged()
}

internal fun isCallMode(mode: Int): Boolean =
    mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && mode == AudioManager.MODE_CALL_SCREENING)

/**
 * Emits at every minute boundary of the wall clock, and right away when the clock or the
 * time zone is changed, so time scenarios are checked on time.
 */
internal fun minuteTickFlow(context: Context): Flow<Long> = callbackFlow {
    fun publish() {
        trySend(System.currentTimeMillis() / 60_000L)
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = publish()
    }
    // TIME_TICK reaches only registered receivers and stops while the screen sleeps;
    // the loop below covers that time.
    ContextCompat.registerReceiver(
        context,
        receiver,
        IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        },
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    publish()
    launch {
        while (true) {
            val now = System.currentTimeMillis()
            delay(60_000L - now % 60_000L + 200L)
            publish()
        }
    }
    awaitClose { runCatching { context.unregisterReceiver(receiver) } }
}.distinctUntilChanged()

private const val CALL_POLL_MS = 2_000L
