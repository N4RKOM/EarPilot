package com.n4r.earpilot.artwork

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal enum class ArtworkRole(val jsonKey: String) {
    LEFT("left"),
    RIGHT("right"),
    CASE("case"),
    DEVICE("device"),
}

internal data class CachedArtworkRecord(
    val modelName: String,
    val colorId: Int,
    /** The colour the headset asked for when this was downloaded; null when it was unknown. */
    val requestedColorId: Int?,
    val downloadedAtMillis: Long,
    val leftPath: String?,
    val rightPath: String?,
    val casePath: String?,
    val devicePath: String?,
)

internal object HeadsetArtworkCache {
    private const val CACHE_DIRECTORY = "headset-artwork"
    private const val METADATA_FILE = "active.json"
    private const val MAX_CACHE_BYTES = 24L * 1024L * 1024L

    fun read(context: Context, deviceName: String?): CachedArtworkRecord? = runCatching {
        val normalized = HeadsetArtworkCatalog.normalizeDeviceName(deviceName)
        if (normalized.isBlank()) return null
        val modelDirectory = modelDirectory(context, normalized)
        val atomicFile = AtomicFile(File(modelDirectory, METADATA_FILE))
        if (!atomicFile.baseFile.isFile) return null
        val json = atomicFile.openRead().bufferedReader().use { JSONObject(it.readText()) }
        if (HeadsetArtworkCatalog.normalizeDeviceName(json.getString("modelName")) != normalized) return null
        fun existingPath(key: String): String? = json.optString(key)
            .takeIf(String::isNotBlank)
            ?.let { File(modelDirectory, it) }
            ?.takeIf(File::isFile)
            ?.absolutePath
        val record = CachedArtworkRecord(
            modelName = json.getString("modelName"),
            colorId = json.getInt("colorId"),
            requestedColorId = json.optInt("requestedColorId", 0).takeIf { it > 0 },
            downloadedAtMillis = json.getLong("downloadedAtMillis"),
            leftPath = existingPath(ArtworkRole.LEFT.jsonKey),
            rightPath = existingPath(ArtworkRole.RIGHT.jsonKey),
            casePath = existingPath(ArtworkRole.CASE.jsonKey),
            devicePath = existingPath(ArtworkRole.DEVICE.jsonKey),
        )
        if (listOf(record.leftPath, record.rightPath, record.casePath, record.devicePath).all { it == null }) {
            return null
        }
        modelDirectory.setLastModified(System.currentTimeMillis())
        record
    }.getOrNull()

    fun isFresh(record: CachedArtworkRecord, nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis - record.downloadedAtMillis in 0..CACHE_MAX_AGE_MILLIS

    fun modelDirectory(context: Context, deviceName: String): File {
        val normalized = HeadsetArtworkCatalog.normalizeDeviceName(deviceName)
        return File(File(context.filesDir, CACHE_DIRECTORY), sha256(normalized)).apply { mkdirs() }
    }

    fun commit(
        context: Context,
        deviceName: String,
        colorId: Int,
        requestedColorId: Int?,
        stagedFiles: Map<ArtworkRole, File>,
    ): CachedArtworkRecord {
        require(stagedFiles.isNotEmpty()) { "No artwork files were downloaded" }
        val directory = modelDirectory(context, deviceName)
        val version = System.currentTimeMillis()
        val committed = linkedMapOf<ArtworkRole, File>()
        stagedFiles.forEach { (role, staged) ->
            val destination = File(directory, "$version-${role.jsonKey}.img")
            check(staged.renameTo(destination)) { "Could not commit ${role.jsonKey} artwork" }
            committed[role] = destination
        }
        val metadata = JSONObject().apply {
            put("modelName", deviceName.trim())
            put("colorId", colorId)
            requestedColorId?.let { put("requestedColorId", it) }
            put("downloadedAtMillis", version)
            ArtworkRole.entries.forEach { role -> put(role.jsonKey, committed[role]?.name ?: "") }
        }
        val atomicFile = AtomicFile(File(directory, METADATA_FILE))
        val output = atomicFile.startWrite()
        try {
            output.write(metadata.toString().toByteArray(Charsets.UTF_8))
            output.flush()
            atomicFile.finishWrite(output)
        } catch (error: Throwable) {
            atomicFile.failWrite(output)
            throw error
        }
        val activeNames = committed.values.mapTo(mutableSetOf()) { it.name }
        directory.listFiles().orEmpty().forEach { file ->
            if (file.isFile && file.name != METADATA_FILE && file.name !in activeNames) file.delete()
        }
        trim(context, directory)
        return checkNotNull(read(context, deviceName)) { "Committed artwork metadata could not be read" }
    }

    private fun trim(context: Context, protectedDirectory: File) {
        val root = File(context.filesDir, CACHE_DIRECTORY)
        val directories = root.listFiles().orEmpty().filter(File::isDirectory)
        var size = directories.sumOf(::directorySize)
        directories.sortedBy(File::lastModified).forEach { directory ->
            if (size <= MAX_CACHE_BYTES) return
            if (directory == protectedDirectory) return@forEach
            val directoryBytes = directorySize(directory)
            if (directory.deleteRecursively()) size -= directoryBytes
        }
    }

    private fun directorySize(directory: File): Long =
        directory.walkTopDown().filter(File::isFile).sumOf(File::length)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    const val CACHE_MAX_AGE_MILLIS = 7L * 24L * 60L * 60L * 1_000L
}
