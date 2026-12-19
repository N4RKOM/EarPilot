package com.n4r.earpilot.ui

/**
 * Plain-text details a user can paste into a bug report. Labels stay in English so reports
 * read the same whatever the app language is.
 */
internal data class AboutReport(
    val appName: String,
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val androidRelease: String,
    val sdkInt: Int,
    val phoneManufacturer: String,
    val phoneModel: String,
    val headsetName: String? = null,
    val headsetFirmware: String? = null,
    val protocol: String? = null,
) {
    fun format(): String = buildList {
        add("$appName $versionName ($versionCode, $buildType)")
        add("Android $androidRelease (API $sdkInt)")
        add("Phone: ${phoneName()}")
        headsetName?.takeIf(String::isNotBlank)?.let { add("Headset: $it") }
        headsetFirmware?.takeIf(String::isNotBlank)?.let { add("Firmware: $it") }
        protocol?.takeIf(String::isNotBlank)?.let { add("Protocol: $it") }
    }.joinToString("\n")

    // Many vendors already start the model with the brand ("Xiaomi 2304FPN6DG").
    private fun phoneName(): String =
        if (phoneModel.startsWith(phoneManufacturer, ignoreCase = true)) {
            phoneModel
        } else {
            "${phoneManufacturer.replaceFirstChar(Char::uppercaseChar)} $phoneModel"
        }
}
