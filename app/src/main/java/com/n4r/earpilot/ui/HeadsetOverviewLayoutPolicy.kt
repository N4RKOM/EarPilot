package com.n4r.earpilot.ui

internal fun usesCompactHeadsetOverview(
    widthDp: Float,
    heightDp: Float,
    fontScale: Float,
): Boolean = widthDp < 375f || heightDp < 560f || fontScale >= 1.2f

internal fun headsetOverviewHorizontalPadding(widthDp: Float): Float =
    if (widthDp >= 600f) 24f else 16f
