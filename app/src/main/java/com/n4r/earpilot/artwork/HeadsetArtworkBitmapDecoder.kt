package com.n4r.earpilot.artwork

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decodes Realme artwork and places the visible product optically in the middle.
 *
 * Earbud images are asymmetric: the stem and the bud shift the visual mass away from
 * the bounding-box centre by about a tenth of the image. Centring on the alpha-weighted
 * centroid instead keeps an earbud visually centred inside its battery ring.
 */
/** How artwork is framed for the place it is shown in. */
internal enum class ArtworkFraming {
    /** The whole product, optically centred: device cards, find and fit screens. */
    CONTENT,

    /**
     * Inside a battery ring: centred on the earbud body and enlarged, cut to a circle so
     * the stem disappears under the ring.
     */
    RING,
}

internal object HeadsetArtworkBitmapDecoder {
    private const val ALPHA_THRESHOLD = 12
    private const val CONTENT_PADDING_FRACTION = 0.04f

    /** Share of the ring image taken by the earbud body's largest inscribed circle. */
    private const val RING_BODY_FILL = 0.5f
    private const val FOCUS_MASK_SIZE_PX = 160
    private const val MAX_RING_OUTPUT_PX = 512

    fun decode(
        filePath: String,
        maxCanvasSizePx: Int,
        framing: ArtworkFraming = ArtworkFraming.CONTENT,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val decoded = BitmapFactory.decodeFile(
            filePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, maxCanvasSizePx) },
        ) ?: return null
        return frame(decoded, framing)
    }

    /** Bundled raster artwork gets the same centring; vector drawables return null. */
    fun decodeResource(
        resources: Resources,
        @DrawableRes resId: Int,
        maxCanvasSizePx: Int,
        framing: ArtworkFraming = ArtworkFraming.CONTENT,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resId, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val decoded = BitmapFactory.decodeResource(
            resources,
            resId,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds, maxCanvasSizePx)
                inScaled = false
            },
        ) ?: return null
        return frame(decoded, framing)
    }

    private fun frame(bitmap: Bitmap, framing: ArtworkFraming): Bitmap = when (framing) {
        ArtworkFraming.CONTENT -> centerOnContent(bitmap)
        ArtworkFraming.RING -> frameForRing(bitmap) ?: centerOnContent(bitmap)
    }

    private fun frameForRing(bitmap: Bitmap): Bitmap? {
        val scale = minOf(1f, FOCUS_MASK_SIZE_PX.toFloat() / max(bitmap.width, bitmap.height))
        val maskWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val maskHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val small = bitmap.scale(maskWidth, maskHeight)
        val pixels = IntArray(maskWidth * maskHeight)
        small.getPixels(pixels, 0, maskWidth, 0, 0, maskWidth, maskHeight)
        if (small !== bitmap) small.recycle()
        val opaque = BooleanArray(pixels.size) { (pixels[it] ushr 24) >= FOCUS_ALPHA_THRESHOLD }
        val focus = findArtworkFocus(opaque, maskWidth, maskHeight) ?: return null

        val centerX = focus.x / scale
        val centerY = focus.y / scale
        val side = (2f * focus.radius / scale / RING_BODY_FILL).coerceAtLeast(1f)
        val outputSize = side.roundToInt().coerceIn(1, MAX_RING_OUTPUT_PX)
        val outputScale = outputSize / side

        // Place the source so the body centre lands in the middle, then cut to a circle.
        val square = createBitmap(outputSize, outputSize)
        Canvas(square).apply {
            translate(outputSize / 2f, outputSize / 2f)
            scale(outputScale, outputScale)
            translate(-centerX, -centerY)
            drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val output = createBitmap(outputSize, outputSize)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(output).drawCircle(outputSize / 2f, outputSize / 2f, outputSize / 2f, paint)
        square.recycle()
        return output
    }

    private const val FOCUS_ALPHA_THRESHOLD = 128

    private fun sampleSize(bounds: BitmapFactory.Options, maxCanvasSizePx: Int): Int {
        var sampleSize = 1
        while (
            bounds.outWidth / (sampleSize * 2) >= maxCanvasSizePx ||
            bounds.outHeight / (sampleSize * 2) >= maxCanvasSizePx
        ) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun centerOnContent(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var left = width
        var top = height
        var right = -1
        var bottom = -1
        var weightedX = 0.0
        var weightedY = 0.0
        var totalAlpha = 0.0
        pixels.forEachIndexed { index, color ->
            val alpha = color ushr 24
            if (alpha >= ALPHA_THRESHOLD) {
                val x = index % width
                val y = index / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                // Pixel centres, so a single-pixel image has its centroid in its middle.
                weightedX += (x + 0.5) * alpha
                weightedY += (y + 0.5) * alpha
                totalAlpha += alpha
            }
        }
        if (right < left || bottom < top || totalAlpha <= 0.0) return bitmap

        val padding = (max(right - left + 1, bottom - top + 1) * CONTENT_PADDING_FRACTION)
            .roundToInt()
            .coerceAtLeast(1)
        val layout = opticalCanvas(
            left = left,
            top = top,
            right = right + 1,
            bottom = bottom + 1,
            centroidX = (weightedX / totalAlpha).toFloat(),
            centroidY = (weightedY / totalAlpha).toFloat(),
            padding = padding,
        )
        val output = createBitmap(layout.width, layout.height)
        Canvas(output).drawBitmap(
            bitmap,
            Rect(left, top, right + 1, bottom + 1),
            Rect(
                layout.offsetX,
                layout.offsetY,
                layout.offsetX + right + 1 - left,
                layout.offsetY + bottom + 1 - top,
            ),
            null,
        )
        return output
    }
}

/** Centre and radius of the largest circle that fits inside the opaque shape, in mask pixels. */
internal data class ArtworkFocus(val x: Float, val y: Float, val radius: Float)

/**
 * Finds the earbud body: the thin stem cannot hold a large inscribed circle, so the
 * deepest point of a chamfer (3-4) distance transform always lies in the body. Pixels
 * outside the image count as transparent.
 */
internal fun findArtworkFocus(opaque: BooleanArray, width: Int, height: Int): ArtworkFocus? {
    if (width <= 0 || height <= 0 || opaque.size != width * height) return null
    val far = Int.MAX_VALUE / 2
    val distance = IntArray(opaque.size) { if (opaque[it]) far else 0 }
    fun at(x: Int, y: Int): Int = if (x in 0 until width && y in 0 until height) distance[y * width + x] else 0
    for (y in 0 until height) {
        for (x in 0 until width) {
            val index = y * width + x
            if (distance[index] == 0) continue
            distance[index] = minOf(
                distance[index],
                at(x - 1, y) + 3,
                at(x, y - 1) + 3,
                at(x - 1, y - 1) + 4,
                at(x + 1, y - 1) + 4,
            )
        }
    }
    for (y in height - 1 downTo 0) {
        for (x in width - 1 downTo 0) {
            val index = y * width + x
            if (distance[index] == 0) continue
            distance[index] = minOf(
                distance[index],
                at(x + 1, y) + 3,
                at(x, y + 1) + 3,
                at(x + 1, y + 1) + 4,
                at(x - 1, y + 1) + 4,
            )
        }
    }
    val deepest = distance.maxOrNull()?.takeIf { it > 0 } ?: return null
    // Several pixels can share the maximum; their mean keeps the centre stable.
    var sumX = 0.0
    var sumY = 0.0
    var count = 0
    distance.forEachIndexed { index, value ->
        if (value == deepest) {
            sumX += index % width + 0.5
            sumY += index / width + 0.5
            count++
        }
    }
    return ArtworkFocus((sumX / count).toFloat(), (sumY / count).toFloat(), deepest / 3f)
}

/** Canvas size and where the content box lands so that the centroid is in its middle. */
internal data class OpticalCanvas(
    val width: Int,
    val height: Int,
    val offsetX: Int,
    val offsetY: Int,
)

/**
 * [left]/[top] are inclusive and [right]/[bottom] exclusive content bounds. The canvas
 * extends each axis symmetrically around the centroid by the farther content edge plus
 * [padding], so nothing is cropped and the centroid ends up in the middle.
 */
internal fun opticalCanvas(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    centroidX: Float,
    centroidY: Float,
    padding: Int,
): OpticalCanvas {
    val halfWidth = max(centroidX - left, right - centroidX) + padding
    val halfHeight = max(centroidY - top, bottom - centroidY) + padding
    val width = ceil(halfWidth * 2f).toInt().coerceAtLeast(1)
    val height = ceil(halfHeight * 2f).toInt().coerceAtLeast(1)
    return OpticalCanvas(
        width = width,
        height = height,
        offsetX = (width / 2f - (centroidX - left)).roundToInt(),
        offsetY = (height / 2f - (centroidY - top)).roundToInt(),
    )
}
