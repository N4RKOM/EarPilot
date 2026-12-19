package com.n4r.earpilot.protocol

/**
 * TL feature IDs used by the original realme application with commands
 * 0x010D (read) and 0x0403 (write).
 *
 * User-facing names live in string resources (see `FeatureSwitch.titleRes` in the UI layer);
 * logs and diagnostics use the enum [name].
 */
enum class FeatureSwitch(
    val id: Int,
    val writable: Boolean = true,
) {
    PARTY_MODE(7),
    GAME_MODE(6),
    WEAR_DETECTION(4),
    POWER_SAVING(5),
    PERSONALIZED_HEARING(11),
    AUTO_ANSWER(8),
    DUAL_CONNECTION(17),
    AI_MIC_STATE(19, writable = false),
    HI_RES_AUDIO(24),
    ENHANCE_VOICE(9),
    ANTI_WIND_NOISE(26),
    PERSONALIZED_NOISE(12),
    DYNAMIC_BASS(29),
    SPATIAL_AUDIO(27),
    VIRTUAL_BASS(54),
    FIND_PHONE(38),
    ;

    companion object {
        /** Exact query order used by the original TL implementation. */
        val queryOrder: List<FeatureSwitch> = entries

        fun fromId(id: Int): FeatureSwitch? = entries.firstOrNull { it.id == id }
    }
}
