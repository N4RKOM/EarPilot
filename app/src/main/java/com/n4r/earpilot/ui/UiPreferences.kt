package com.n4r.earpilot.ui

import android.os.Build
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UiPreferencesState(
    val onboardingComplete: Boolean = false,
    val onboardingStep: Int = 0,
    val advancedMode: Boolean = false,
    val dynamicColor: Boolean = DYNAMIC_COLOR_DEFAULT,
    val fastDiscovery: Boolean = true,
    val lostEarbudReminder: Boolean = true,
    val quickTileHoldToSwitch: Boolean = true,
    /** Keeps the companion service, its notification and headset alerts running in background. */
    val backgroundService: Boolean = true,
    /** Shows the overview headset like the devices list: one photo and battery bars instead of rings. */
    val headsetCardStyle: Boolean = false,
    /** The same choice for the status notification, set apart from the main screen. */
    val notificationCardStyle: Boolean = false,
)

/** Small process-wide preference store for presentation-only settings. */
object UiPreferences {
    private const val PREFERENCES = "ui_preferences"
    private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"

    /** Last resumable onboarding step: welcome 0, Bluetooth 1, headset 2, images 3, setup 4. */
    private const val MAX_ONBOARDING_STEP = 4
    private const val KEY_ADVANCED_MODE = "advanced_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_FAST_DISCOVERY = "fast_discovery"
    private const val KEY_LOST_EARBUD_REMINDER = "lost_earbud_reminder"
    private const val KEY_QUICK_TILE_HOLD_TO_SWITCH = "quick_tile_hold_to_switch"
    private const val KEY_BACKGROUND_SERVICE = "background_service"
    private const val KEY_HEADSET_CARD_STYLE = "headset_card_style"
    private const val KEY_NOTIFICATION_CARD_STYLE = "notification_card_style"
    private const val LEGACY_KEY_QUICK_TILE_CONTROL_MODE = "quick_tile_control_mode"

    private val _state = MutableStateFlow(UiPreferencesState())
    val state = _state.asStateFlow()

    private var appContext: Context? = null

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        _state.value = UiPreferencesState(
            onboardingComplete = preferences.getBoolean(KEY_ONBOARDING_COMPLETE, false),
            onboardingStep = preferences.getInt("onboarding_step", 0).coerceIn(0, MAX_ONBOARDING_STEP),
            advancedMode = preferences.getBoolean(KEY_ADVANCED_MODE, false),
            dynamicColor = preferences.getBoolean(KEY_DYNAMIC_COLOR, DYNAMIC_COLOR_DEFAULT),
            fastDiscovery = preferences.getBoolean(KEY_FAST_DISCOVERY, true),
            lostEarbudReminder = preferences.getBoolean(KEY_LOST_EARBUD_REMINDER, true),
            quickTileHoldToSwitch = preferences.getBoolean(
                KEY_QUICK_TILE_HOLD_TO_SWITCH,
                legacyQuickTileHoldToSwitch(
                    preferences.getString(LEGACY_KEY_QUICK_TILE_CONTROL_MODE, null),
                ),
            ),
            backgroundService = preferences.getBoolean(KEY_BACKGROUND_SERVICE, true),
            headsetCardStyle = preferences.getBoolean(KEY_HEADSET_CARD_STYLE, false),
            // Until chosen on its own, the notification keeps following the main screen as before.
            notificationCardStyle = preferences.getBoolean(
                KEY_NOTIFICATION_CARD_STYLE,
                preferences.getBoolean(KEY_HEADSET_CARD_STYLE, false),
            ),
        )
    }

    fun setOnboardingStep(step: Int) {
        val value = step.coerceIn(0, MAX_ONBOARDING_STEP)
        checkNotNull(appContext).getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putInt("onboarding_step", value)
        }
        _state.value = _state.value.copy(onboardingStep = value)
    }

    fun completeOnboarding() = update(KEY_ONBOARDING_COMPLETE, true) {
        copy(onboardingComplete = true)
    }

    fun setAdvancedMode(enabled: Boolean) = update(KEY_ADVANCED_MODE, enabled) {
        copy(advancedMode = enabled)
    }

    fun setDynamicColor(enabled: Boolean) = update(KEY_DYNAMIC_COLOR, enabled) {
        copy(dynamicColor = enabled)
    }

    fun setFastDiscovery(enabled: Boolean) = update(KEY_FAST_DISCOVERY, enabled) {
        copy(fastDiscovery = enabled)
    }

    fun setLostEarbudReminder(enabled: Boolean) = update(KEY_LOST_EARBUD_REMINDER, enabled) {
        copy(lostEarbudReminder = enabled)
    }

    fun setQuickTileHoldToSwitch(enabled: Boolean) = update(KEY_QUICK_TILE_HOLD_TO_SWITCH, enabled) {
        copy(quickTileHoldToSwitch = enabled)
    }

    fun setBackgroundService(enabled: Boolean) = update(KEY_BACKGROUND_SERVICE, enabled) {
        copy(backgroundService = enabled)
    }

    fun setHeadsetCardStyle(enabled: Boolean) = update(KEY_HEADSET_CARD_STYLE, enabled) {
        copy(headsetCardStyle = enabled)
    }

    fun setNotificationCardStyle(enabled: Boolean) = update(KEY_NOTIFICATION_CARD_STYLE, enabled) {
        copy(notificationCardStyle = enabled)
    }

    private inline fun update(
        key: String,
        value: Boolean,
        transform: UiPreferencesState.() -> UiPreferencesState,
    ) {
        val context = checkNotNull(appContext) { "UiPreferences is not initialized" }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(key, value)
        }
        _state.value = _state.value.transform()
    }
}

internal fun legacyQuickTileHoldToSwitch(storedMode: String?): Boolean =
    storedMode != "TAP_TO_CYCLE"

/** Wallpaper colours like other apps on Android 12+; the brand palette before that. */
private val DYNAMIC_COLOR_DEFAULT = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
