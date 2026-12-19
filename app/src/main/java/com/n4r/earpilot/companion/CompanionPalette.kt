package com.n4r.earpilot.companion

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.n4r.earpilot.R
import com.n4r.earpilot.ui.UiPreferences

/** Material 3 colour roles used by the RemoteViews surfaces (notification and widget). */
internal data class CompanionPalette(
    @param:ColorInt val primary: Int,
    @param:ColorInt val onSurface: Int,
    @param:ColorInt val onSurfaceVariant: Int,
    @param:ColorInt val outlineVariant: Int,
    @param:ColorInt val primaryContainer: Int,
    @param:ColorInt val onPrimaryContainer: Int,
    @param:ColorInt val surfaceContainerHighest: Int,
    @param:ColorInt val batteryLow: Int,
    @param:ColorInt val batteryCritical: Int,
    @param:ColorInt val batteryCharging: Int,
) {
    /**
     * Level colours stay fixed (amber, red, blue) in every scheme: they carry meaning,
     * and a wallpaper palette could otherwise make a low earbud look like a full one.
     */
    @ColorInt
    fun ringColor(tone: BatteryRingTone): Int = when (tone) {
        BatteryRingTone.NORMAL -> primary
        BatteryRingTone.LOW -> batteryLow
        BatteryRingTone.CRITICAL -> batteryCritical
        BatteryRingTone.CHARGING -> batteryCharging
    }
}

/** Both theme variants, so a notification can switch colours without being rebuilt. */
internal data class ThemedPalettes(
    val light: CompanionPalette,
    val dark: CompanionPalette,
    /** The variant for the configuration the views are built in (used for bitmaps). */
    val current: CompanionPalette,
)

internal object CompanionPalettes {
    /**
     * Follows the app setting: wallpaper-based Material You colours on Android 12+,
     * or the fixed RLME brand scheme when "brand colours" is selected.
     */
    fun current(context: Context): CompanionPalette = forMode(context, isNight(context))

    fun themed(context: Context): ThemedPalettes {
        val light = forMode(context, night = false)
        val dark = forMode(context, night = true)
        return ThemedPalettes(light, dark, if (isNight(context)) dark else light)
    }

    /** Brand scheme for the current configuration (used by the widget's fixed background). */
    fun brand(context: Context): CompanionPalette = brand(context, isNight(context))

    private fun forMode(context: Context, night: Boolean): CompanionPalette =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && UiPreferences.state.value.dynamicColor) {
            dynamic(context, night)
        } else {
            brand(context, night)
        }

    private fun brand(context: Context, night: Boolean): CompanionPalette {
        val themed = themedContext(context, night)
        return CompanionPalette(
            primary = color(themed, R.color.widget_primary),
            onSurface = color(themed, R.color.widget_on_surface),
            onSurfaceVariant = color(themed, R.color.widget_on_surface_variant),
            outlineVariant = color(themed, R.color.widget_ring_track),
            primaryContainer = color(themed, R.color.widget_primary_container),
            onPrimaryContainer = color(themed, R.color.widget_on_primary_container),
            surfaceContainerHighest = color(themed, R.color.widget_surface_container),
            batteryLow = color(themed, R.color.widget_battery_low),
            batteryCritical = color(themed, R.color.widget_battery_critical),
            batteryCharging = color(themed, R.color.widget_battery_charging),
        )
    }

    /** Tonal-palette mapping of the Material 3 dynamic colour roles. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun dynamic(context: Context, night: Boolean): CompanionPalette {
        val themed = themedContext(context, night)
        fun pick(@ColorRes light: Int, @ColorRes dark: Int) = color(context, if (night) dark else light)
        return CompanionPalette(
            primary = pick(android.R.color.system_accent1_600, android.R.color.system_accent1_200),
            onSurface = pick(android.R.color.system_neutral1_900, android.R.color.system_neutral1_100),
            onSurfaceVariant = pick(android.R.color.system_neutral2_700, android.R.color.system_neutral2_200),
            outlineVariant = pick(android.R.color.system_neutral2_200, android.R.color.system_neutral2_700),
            primaryContainer = pick(android.R.color.system_accent1_100, android.R.color.system_accent1_700),
            onPrimaryContainer = pick(android.R.color.system_accent1_900, android.R.color.system_accent1_100),
            surfaceContainerHighest = pick(android.R.color.system_neutral1_100, android.R.color.system_neutral1_800),
            batteryLow = color(themed, R.color.widget_battery_low),
            batteryCritical = color(themed, R.color.widget_battery_critical),
            batteryCharging = color(themed, R.color.widget_battery_charging),
        )
    }

    fun isNight(context: Context): Boolean =
        context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Resolves day/night resource variants regardless of the current system theme. */
    private fun themedContext(context: Context, night: Boolean): Context {
        if (isNight(context) == night) return context
        val configuration = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        return context.createConfigurationContext(configuration)
    }

    /** Brand accent only when brand colours are chosen; otherwise the system colours the icon. */
    fun notificationAccent(context: Context): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && UiPreferences.state.value.dynamicColor) {
            null
        } else {
            color(context, R.color.widget_primary)
        }

    private fun color(context: Context, @ColorRes id: Int): Int = ContextCompat.getColor(context, id)
}
