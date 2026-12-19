package com.n4r.earpilot.artwork

import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Progress of the headset image download, shown on the headset images screen. */
sealed interface ArtworkTransfer {
    val deviceName: String?

    data object Idle : ArtworkTransfer {
        override val deviceName: String? = null
    }

    /** [total] is 0 until the server has answered and the number of images is known. */
    data class Loading(override val deviceName: String, val done: Int, val total: Int) : ArtworkTransfer

    data class Done(override val deviceName: String) : ArtworkTransfer

    /** The server has no images for this model. */
    data class Unavailable(override val deviceName: String) : ArtworkTransfer

    data class Failed(override val deviceName: String) : ArtworkTransfer
}

@Singleton
class HeadsetArtworkRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val client: RealmeRusClient,
    private val downloadPreferences: ArtworkDownloadPreferences,
    private val appLog: AppLog,
) {
    private val mutex = Mutex()
    private val _transfer = MutableStateFlow<ArtworkTransfer>(ArtworkTransfer.Idle)
    val transfer: StateFlow<ArtworkTransfer> = _transfer.asStateFlow()
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /** [colorId] is the colour the headset reported, if known; null keeps whatever colour is cached. */
    suspend fun ensureArtwork(
        deviceName: String,
        force: Boolean = false,
        colorId: Int? = null,
    ) = withContext(Dispatchers.IO) {
        if (!isArtworkEligibleModel(deviceName)) return@withContext
        mutex.withLock {
            val cached = HeadsetArtworkCache.read(context, deviceName)
            val attemptKey = "attempt_${HeadsetArtworkCatalog.normalizeDeviceName(deviceName)}"
            val now = System.currentTimeMillis()
            val cacheFresh = cached != null && HeadsetArtworkCache.isFresh(cached) &&
                artworkMatchesColor(cached.colorId, cached.requestedColorId, colorId)
            if (!shouldUseArtworkNetwork(
                    downloadEnabled = downloadPreferences.enabled.value,
                    force = force,
                    cacheFresh = cacheFresh,
                    retryRecentlyAttempted = now - preferences.getLong(attemptKey, 0L) < FAILURE_RETRY_MILLIS,
                )
            ) {
                // Downloads are allowed but nothing to fetch: either the cache is current or a recent try failed.
                if (downloadPreferences.enabled.value) {
                    _transfer.value = if (cacheFresh) ArtworkTransfer.Done(deviceName) else ArtworkTransfer.Failed(deviceName)
                }
                return@withLock
            }
            preferences.edit { putLong(attemptKey, now) }
            _transfer.value = ArtworkTransfer.Loading(deviceName, done = 0, total = 0)

            client.fetch(deviceName, colorId).fold(
                onSuccess = { urls ->
                    if (urls == null) {
                        appLog.info("No server artwork configured for $deviceName")
                        _transfer.value = ArtworkTransfer.Unavailable(deviceName)
                        return@fold
                    }
                    val staged = runCatching {
                        download(urls, deviceName) { done, total ->
                            _transfer.value = ArtworkTransfer.Loading(deviceName, done, total)
                        }
                    }.getOrElse { error ->
                        appLog.error("Could not download artwork for $deviceName: ${error.message}")
                        _transfer.value = ArtworkTransfer.Failed(deviceName)
                        return@fold
                    }
                    if (staged.isEmpty()) {
                        appLog.error("Server artwork for $deviceName contained no usable images")
                        _transfer.value = ArtworkTransfer.Unavailable(deviceName)
                        return@fold
                    }
                    runCatching {
                        HeadsetArtworkCache.commit(context, deviceName, urls.colorId, colorId, staged)
                    }.onSuccess {
                        preferences.edit { remove(attemptKey) }
                        HeadsetArtworkCatalog.invalidate()
                        _transfer.value = ArtworkTransfer.Done(deviceName)
                        appLog.info("Artwork cached for $deviceName (color ${urls.colorId})")
                    }.onFailure { error ->
                        staged.values.forEach(File::delete)
                        _transfer.value = ArtworkTransfer.Failed(deviceName)
                        appLog.error("Could not cache artwork for $deviceName: ${error.message}")
                    }
                },
                onFailure = { error ->
                    _transfer.value = ArtworkTransfer.Failed(deviceName)
                    appLog.error("Could not load artwork for $deviceName: ${error.message}")
                },
            )
        }
    }

    private fun download(
        urls: RusArtworkUrls,
        deviceName: String,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Map<ArtworkRole, File> {
        val requested = linkedMapOf(
            ArtworkRole.LEFT to urls.left,
            ArtworkRole.RIGHT to urls.right,
            ArtworkRole.CASE to urls.case,
            ArtworkRole.DEVICE to urls.device,
        ).filterValues { it != null }
        val directory = HeadsetArtworkCache.modelDirectory(context, deviceName)
        val staged = linkedMapOf<ArtworkRole, File>()
        onProgress(0, requested.size)
        try {
            requested.forEach { (role, value) ->
                val url = checkNotNull(value)
                check(RealmeRusClient.isAllowedAssetUrl(url)) { "Untrusted artwork URL" }
                staged[role] = downloadImage(url, File.createTempFile("${role.jsonKey}-", ".tmp", directory))
                onProgress(staged.size, requested.size)
            }
            return staged
        } catch (error: Throwable) {
            staged.values.forEach(File::delete)
            throw error
        }
    }

    private fun downloadImage(url: String, destination: File): File {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            instanceFollowRedirects = false
        }
        try {
            check(connection.responseCode in 200..299) { "Artwork HTTP ${connection.responseCode}" }
            val declaredLength = connection.contentLengthLong
            check(declaredLength <= MAX_IMAGE_BYTES || declaredLength < 0L) { "Artwork is too large" }
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        check(total <= MAX_IMAGE_BYTES) { "Artwork is too large" }
                        output.write(buffer, 0, read)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(destination.absolutePath, bounds)
            check(bounds.outWidth in 1..MAX_IMAGE_DIMENSION && bounds.outHeight in 1..MAX_IMAGE_DIMENSION) {
                "Downloaded file is not a supported image"
            }
            return destination
        } catch (error: Throwable) {
            destination.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "headset_artwork_downloads"
        const val FAILURE_RETRY_MILLIS = 12L * 60L * 60L * 1_000L
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 30_000
        const val MAX_IMAGE_BYTES = 3L * 1024L * 1024L
        const val MAX_IMAGE_DIMENSION = 2_048
    }
}

/**
 * A cached set fits when no colour is wanted, or it was downloaded for that colour. It also fits when the
 * server had no such colour and offered another one, so that case is not fetched again and again.
 */
internal fun artworkMatchesColor(cachedColorId: Int, cachedRequestedColorId: Int?, wantedColorId: Int?): Boolean =
    wantedColorId == null || cachedRequestedColorId == wantedColorId || cachedColorId == wantedColorId

/** Only realme-family names are looked up on the server; anything else never leaves the phone. */
internal fun isArtworkEligibleModel(deviceName: String): Boolean {
    val value = deviceName.trim()
    if (value.length !in 3..128) return false
    val lower = value.lowercase()
    return "realme" in lower || "dizo" in lower || value.startsWith("RMA", ignoreCase = true)
}

internal fun shouldUseArtworkNetwork(
    downloadEnabled: Boolean,
    force: Boolean,
    cacheFresh: Boolean,
    retryRecentlyAttempted: Boolean,
): Boolean = downloadEnabled && (force || (!cacheFresh && !retryRecentlyAttempted))
