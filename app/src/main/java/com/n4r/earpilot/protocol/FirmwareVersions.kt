package com.n4r.earpilot.protocol

/** What a firmware query entry describes, as the original realme app reads the version type. */
enum class FirmwareVersionKind { HARDWARE, FIRMWARE, VENDOR }

val FirmwareVersion.kind: FirmwareVersionKind?
    get() = when (versionType) {
        1 -> FirmwareVersionKind.HARDWARE
        // Two firmware entries per part; the original app treats both as the software version.
        2, 3 -> FirmwareVersionKind.FIRMWARE
        4 -> FirmwareVersionKind.VENDOR
        else -> null
    }

/** Device types 1 and 2 are the earbuds, 3 is the case. */
val FirmwareVersion.isEarbud: Boolean get() = deviceType == 1 || deviceType == 2

/**
 * Some parts report firmware as bare digits ("026" on the case); the original app shows
 * them dotted ("0.2.6"). Values that already have dots are kept.
 */
val FirmwareVersion.displayValue: String
    get() = if (kind == FirmwareVersionKind.FIRMWARE && value.isNotEmpty() && value.all(Char::isDigit)) {
        dottedVersion(value)
    } else {
        value
    }

internal fun dottedVersion(raw: String): String = when {
    raw.length > 2 -> raw.dropLast(2) + "." + raw[raw.length - 2] + "." + raw.last()
    raw.length == 2 -> "0." + raw[0] + "." + raw[1]
    else -> "0.0.$raw"
}

/** Compares dotted versions numerically, segment by segment ("1.10" is newer than "1.9"). */
fun compareVersions(a: String, b: String): Int {
    val left = a.split('.')
    val right = b.split('.')
    for (index in 0 until maxOf(left.size, right.size)) {
        val l = left.getOrNull(index)
        val r = right.getOrNull(index)
        val result = when {
            l == null -> -1
            r == null -> 1
            else -> {
                val ln = l.toIntOrNull()
                val rn = r.toIntOrNull()
                if (ln != null && rn != null) ln.compareTo(rn) else l.compareTo(r)
            }
        }
        if (result != 0) return result
    }
    return 0
}

data class ComponentVersions(
    val deviceType: Int,
    val firmware: String?,
    val hardware: String?,
    val vendor: String?,
)

/** One entry per part. As in the original app, the lower of a part's firmware entries counts. */
fun List<FirmwareVersion>.byComponent(): List<ComponentVersions> =
    groupBy { it.deviceType }
        .toSortedMap()
        .map { (deviceType, versions) ->
            ComponentVersions(
                deviceType = deviceType,
                firmware = versions.filter { it.kind == FirmwareVersionKind.FIRMWARE }
                    .map { it.displayValue }
                    .minWithOrNull(::compareVersions),
                hardware = versions.firstOrNull { it.kind == FirmwareVersionKind.HARDWARE }?.value,
                vendor = versions.firstOrNull { it.kind == FirmwareVersionKind.VENDOR }?.value,
            )
        }

/** The headset's firmware as the original app reports it: the lowest earbud firmware. */
fun List<FirmwareVersion>.headsetFirmware(): String? =
    filter { it.isEarbud && it.kind == FirmwareVersionKind.FIRMWARE }
        .map { it.displayValue }
        .minWithOrNull(::compareVersions)
