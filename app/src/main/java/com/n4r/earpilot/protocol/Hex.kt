package com.n4r.earpilot.protocol

fun ByteArray.toHex(separator: String = ""): String = joinToString(separator) { "%02X".format(it.toInt() and 0xFF) }

fun String.hexToBytes(): ByteArray {
    val clean = replace(Regex("[^0-9A-Fa-f]"), "")
    require(clean.length % 2 == 0) { "Hex must contain complete bytes" }
    return clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
