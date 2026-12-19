package com.n4r.earpilot.artwork

import android.content.Context
import androidx.annotation.DrawableRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class HeadsetImageSource(
    @param:DrawableRes val drawableRes: Int? = null,
    val cachedFilePath: String? = null,
)

data class HeadsetArtwork(
    val leftEarbud: HeadsetImageSource? = null,
    val rightEarbud: HeadsetImageSource? = null,
    val closedCase: HeadsetImageSource? = null,
    val device: HeadsetImageSource? = null,
    val compactDevice: HeadsetImageSource? = device,
)

object HeadsetArtworkCatalog {
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()

    /** Artwork is shown only after it was downloaded and cached; no manufacturer images are bundled. */
    fun forDevice(context: Context, deviceName: String?): HeadsetArtwork? {
        val cached = HeadsetArtworkCache.read(context, deviceName) ?: return null
        fun source(path: String?): HeadsetImageSource? = path?.let { HeadsetImageSource(cachedFilePath = it) }
        val device = source(cached.devicePath)
        return HeadsetArtwork(
            leftEarbud = source(cached.leftPath),
            rightEarbud = source(cached.rightPath),
            closedCase = source(cached.casePath),
            device = device,
            compactDevice = device,
        )
    }

    internal fun invalidate() {
        _revision.update { it + 1L }
    }

    internal fun normalizeDeviceName(deviceName: String?): String = deviceName.orEmpty()
        .trim()
        .lowercase()
        .filter(Char::isLetterOrDigit)
}
