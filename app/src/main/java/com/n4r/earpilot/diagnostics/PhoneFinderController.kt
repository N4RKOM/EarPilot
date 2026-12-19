package com.n4r.earpilot.diagnostics

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build

/** Plays the phone-side alert requested by the verified TL request command 0x0502. */
class PhoneFinderController(context: Context) {
    private val appContext = context.applicationContext
    private var ringtone: Ringtone? = null

    @Synchronized
    fun start(): Result<Unit> = runCatching {
        stop()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: error("На телефоне не выбран звук будильника или звонка")
        val next = RingtoneManager.getRingtone(appContext, uri)
            ?: error("Android не смог открыть звук поиска телефона")
        next.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) next.isLooping = true
        ringtone = next
        next.play()
        check(next.isPlaying) { "Android не запустил звук поиска телефона" }
    }

    @Synchronized
    fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
    }
}
