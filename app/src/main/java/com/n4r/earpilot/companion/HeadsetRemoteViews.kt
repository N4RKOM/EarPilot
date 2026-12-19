package com.n4r.earpilot.companion

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.util.LruCache
import android.widget.RemoteViews
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.ArtworkFraming
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetArtworkBitmapDecoder
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EarbudPlacement
import java.io.File
import kotlin.math.roundToInt

/** Shared RemoteViews rendering primitives used by the widget and notification. */
internal object HeadsetRemoteViews {
    private val artworkBitmaps = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun bindArtwork(
        context: Context,
        views: RemoteViews,
        artwork: HeadsetArtwork?,
        leftImageId: Int,
        caseImageId: Int,
        rightImageId: Int,
        deviceImageId: Int? = null,
    ) {
        if (artwork == null) return
        // Left, case and right sit inside battery rings; the compact device image does not.
        bindArtworkImage(context, views, leftImageId, artwork.leftEarbud, ArtworkFraming.RING)
        bindArtworkImage(context, views, caseImageId, artwork.closedCase, ArtworkFraming.RING)
        bindArtworkImage(context, views, rightImageId, artwork.rightEarbud, ArtworkFraming.RING)
        deviceImageId?.let {
            bindArtworkImage(context, views, it, artwork.compactDevice, ArtworkFraming.CONTENT)
        }
    }

    /**
     * The whole-device photo for the card-style notification; keeps the layout's icon when none.
     * Uses the full image: the compact one is sized for the widget and looks soft at 84dp.
     */
    fun bindDeviceArtwork(context: Context, views: RemoteViews, imageId: Int, artwork: HeadsetArtwork?) {
        bindArtworkImage(
            context, views, imageId, artwork?.device ?: artwork?.compactDevice, ArtworkFraming.CONTENT,
            targetSizeDp = DEVICE_ARTWORK_SIZE_DP,
        )
    }

    /**
     * Battery as a horizontal bar, drawn as a bitmap so it takes the same tone colours as
     * the rings on every API level. The ImageView stretches it to the row width.
     */
    fun bindBatteryBar(
        context: Context,
        views: RemoteViews,
        barId: Int,
        battery: CompanionBattery?,
        palette: CompanionPalette,
    ) {
        views.setImageViewBitmap(barId, batteryBar(context, battery, palette))
    }

    private fun batteryBar(context: Context, battery: CompanionBattery?, palette: CompanionPalette): Bitmap {
        val density = context.resources.displayMetrics.density
        val height = (6 * density).roundToInt().coerceAtLeast(2)
        val width = (BAR_WIDTH_DP * density).roundToInt().coerceAtLeast(height * 2)
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        val radius = height / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.outlineVariant }
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, paint)
        if (battery == null) return bitmap
        val level = battery.level.coerceIn(0, 100)
        if (level == 0) return bitmap
        paint.color = palette.ringColor(batteryRingTone(battery.level, battery.charging))
        val filled = (width * level / 100f).coerceAtLeast(height.toFloat())
        canvas.drawRoundRect(RectF(0f, 0f, filled, height.toFloat()), radius, radius, paint)
        return bitmap
    }

    private fun bindArtworkImage(
        context: Context,
        views: RemoteViews,
        imageId: Int,
        source: HeadsetImageSource?,
        framing: ArtworkFraming,
        targetSizeDp: Int = RING_ARTWORK_SIZE_DP,
    ) {
        if (source == null) return
        val file = source.cachedFilePath?.let(::File)?.takeIf(File::isFile)
        val bitmap = file?.let { decodeArtworkBitmap(context, it, framing, targetSizeDp) }
            ?: source.drawableRes?.let { decodeArtworkResource(context, it, framing, targetSizeDp) }
        when {
            bitmap != null -> views.setImageViewBitmap(imageId, bitmap)
            source.drawableRes != null -> views.setImageViewResource(imageId, source.drawableRes)
        }
    }

    private fun decodeArtworkBitmap(context: Context, file: File, framing: ArtworkFraming, targetSizeDp: Int): Bitmap? {
        val targetSize = (targetSizeDp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(48)
        val cacheKey = "v3:$framing:${file.absolutePath}:${file.length()}:${file.lastModified()}:$targetSize"
        artworkBitmaps.get(cacheKey)?.let { return it }
        return HeadsetArtworkBitmapDecoder.decode(
            filePath = file.absolutePath,
            maxCanvasSizePx = (targetSize * 4).coerceAtMost(1024),
            framing = framing,
        )?.also { artworkBitmaps.put(cacheKey, it) }
    }

    /** Bundled artwork is centred the same way as downloaded artwork. */
    private fun decodeArtworkResource(context: Context, resId: Int, framing: ArtworkFraming, targetSizeDp: Int): Bitmap? {
        val targetSize = (targetSizeDp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(48)
        val cacheKey = "v3:$framing:res:$resId:$targetSize"
        artworkBitmaps.get(cacheKey)?.let { return it }
        return HeadsetArtworkBitmapDecoder.decodeResource(
            resources = context.resources,
            resId = resId,
            maxCanvasSizePx = (targetSize * 4).coerceAtMost(1024),
            framing = framing,
        )?.also { artworkBitmaps.put(cacheKey, it) }
    }

    /**
     * Charging is shown by the ring itself (colour and badge), so the value is only the
     * percentage; [labelId] carries the component name as a separate, smaller line.
     */
    fun bindBattery(
        context: Context,
        views: RemoteViews,
        ringId: Int,
        valueId: Int,
        containerId: Int,
        label: String,
        battery: CompanionBattery?,
        ringSizeDp: Int,
        palette: CompanionPalette,
        labelId: Int? = null,
        /** Placement or lid state; read out together with the level. */
        status: String? = null,
    ) {
        views.setImageViewBitmap(ringId, batteryRing(context, battery, ringSizeDp, palette))
        views.setTextViewText(valueId, battery?.percentText ?: "—")
        labelId?.let { views.setTextViewText(it, label) }
        val level = battery?.let {
            context.getString(R.string.companion_battery_description, label, it.displayText)
        } ?: context.getString(R.string.battery_unknown_description, label)
        views.setContentDescription(containerId, listOfNotNull(level, status).joinToString(", "))
    }

    /**
     * The widget has no room for a status line, so placement is a small icon next to the
     * level. An earbud lying outside the case has no icon.
     */
    fun bindPlacementIcon(views: RemoteViews, valueId: Int, placement: EarbudPlacement?) {
        val icon = when (placement) {
            EarbudPlacement.IN_EAR -> R.drawable.ic_placement_in_ear
            EarbudPlacement.IN_CASE -> R.drawable.ic_placement_in_case
            EarbudPlacement.OUT_OF_CASE, null -> 0
        }
        views.setTextViewCompoundDrawablesRelative(valueId, icon, 0, 0, 0)
    }

    fun bindMode(
        context: Context,
        views: RemoteViews,
        containerId: Int,
        buttonId: Int,
        iconId: Int,
        mode: AncMode,
        selectedMode: AncMode?,
        /** Null in the Settings preview, where the buttons only show the selection. */
        pendingIntent: PendingIntent?,
        palettes: ThemedPalettes? = null,
    ) {
        val selected = mode == selectedMode
        if (palettes != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Tinting a neutral shape lets the buttons take dynamic Material You colours;
            // both variants are sent so the system switches them with the theme.
            fun container(palette: CompanionPalette) = ColorStateList.valueOf(
                if (selected) palette.primaryContainer else palette.surfaceContainerHighest,
            )
            views.setInt(buttonId, "setBackgroundResource", R.drawable.notification_mode_background)
            views.setColorStateList(
                buttonId,
                "setBackgroundTintList",
                container(palettes.light),
                container(palettes.dark),
            )
            setThemedColor(views, iconId, "setColorFilter", palettes) {
                if (selected) it.onPrimaryContainer else it.onSurfaceVariant
            }
        } else {
            views.setInt(
                buttonId,
                "setBackgroundResource",
                if (selected) R.drawable.widget_mode_selected else R.drawable.widget_mode_unselected,
            )
            val contentColor = resolveColor(
                context,
                if (selected) R.color.widget_on_primary_container else R.color.widget_on_surface_variant,
            )
            views.setInt(iconId, "setColorFilter", contentColor)
        }
        pendingIntent?.let { views.setOnClickPendingIntent(containerId, it) }
        views.setContentDescription(
            containerId,
            context.getString(
                if (selected) R.string.companion_mode_selected else R.string.companion_mode_not_selected,
                context.localizedAncModeTitle(mode),
            ),
        )
    }

    /**
     * Sets a colour for both themes on Android 12+, resolved by the system at render time,
     * so text stays readable right after a light/dark switch. Older versions get the colour
     * for the current theme and rely on the service rebuilding the views.
     */
    fun setThemedColor(
        views: RemoteViews,
        viewId: Int,
        method: String,
        palettes: ThemedPalettes,
        role: (CompanionPalette) -> Int,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorInt(viewId, method, role(palettes.light), role(palettes.dark))
        } else {
            views.setInt(viewId, method, role(palettes.current))
        }
    }

    /** Shared PendingIntent for the ANC buttons of the widget and the notification. */
    fun ancModeIntent(context: Context, mode: AncMode): PendingIntent = PendingIntent.getBroadcast(
        context,
        ANC_REQUEST_CODE_BASE + mode.ordinal,
        Intent(context, HeadsetWidgetActionReceiver::class.java)
            .setAction(HeadsetWidgetActionReceiver.ACTION_WIDGET_ANC)
            .putExtra(HeadsetCompanionService.EXTRA_ANC_MODE, mode.name),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun batteryRing(
        context: Context,
        battery: CompanionBattery?,
        sizeDp: Int,
        palette: CompanionPalette,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (sizeDp * density).roundToInt().coerceAtLeast(1)
        val stroke = 4f * density
        val inset = stroke / 2f + density
        val bounds = RectF(inset, inset, size - inset, size - inset)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = palette.outlineVariant
        }
        canvas.drawArc(bounds, -90f, 360f, false, paint)
        if (battery == null) return bitmap
        val tone = batteryRingTone(battery.level, battery.charging)
        paint.color = palette.ringColor(tone)
        canvas.drawArc(bounds, -90f, battery.level.coerceIn(0, 100) * 3.6f, false, paint)
        when {
            tone == BatteryRingTone.CHARGING -> drawBadge(canvas, size.toFloat(), palette.ringColor(tone), ::boltPath)
            tone.showsWarning -> drawBadge(canvas, size.toFloat(), palette.ringColor(tone), ::exclamationPath)
        }
        return bitmap
    }

    /** Filled status badge in the lower-right corner of the ring, glyph in a contrasting colour. */
    private fun drawBadge(
        canvas: Canvas,
        size: Float,
        @ColorInt badgeColor: Int,
        glyph: (left: Float, top: Float, span: Float) -> Path,
    ) {
        val radius = size * 0.17f
        val centerX = size - radius
        val centerY = size - radius
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = badgeColor
        }
        canvas.drawCircle(centerX, centerY, radius, fill)
        fill.color = if (ColorUtils.calculateLuminance(badgeColor) > 0.5) BADGE_GLYPH_DARK else BADGE_GLYPH_LIGHT
        canvas.drawPath(glyph(centerX - radius, centerY - radius, radius * 2f), fill)
    }

    private fun boltPath(left: Float, top: Float, span: Float) = Path().apply {
        moveTo(left + span * 0.58f, top + span * 0.16f)
        lineTo(left + span * 0.30f, top + span * 0.56f)
        lineTo(left + span * 0.49f, top + span * 0.56f)
        lineTo(left + span * 0.42f, top + span * 0.86f)
        lineTo(left + span * 0.72f, top + span * 0.44f)
        lineTo(left + span * 0.53f, top + span * 0.44f)
        close()
    }

    /** Warning "!": a rounded bar with a dot below it. */
    private fun exclamationPath(left: Float, top: Float, span: Float) = Path().apply {
        val barWidth = span * 0.14f
        val centerX = left + span / 2f
        addRoundRect(
            RectF(centerX - barWidth / 2f, top + span * 0.2f, centerX + barWidth / 2f, top + span * 0.6f),
            barWidth / 2f,
            barWidth / 2f,
            Path.Direction.CW,
        )
        addCircle(centerX, top + span * 0.75f, barWidth * 0.62f, Path.Direction.CW)
    }

    private const val BADGE_GLYPH_DARK = 0xFF1C1B1F.toInt()
    private const val BADGE_GLYPH_LIGHT = 0xFFFFFFFF.toInt()

    private const val ANC_REQUEST_CODE_BASE = 100

    private const val RING_ARTWORK_SIZE_DP = 48
    private const val DEVICE_ARTWORK_SIZE_DP = 84

    /** Close to the real row width, so stretching barely changes the rounded ends. */
    private const val BAR_WIDTH_DP = 220

    private fun resolveColor(context: Context, @ColorRes color: Int): Int =
        ContextCompat.getColor(context, color)
}
