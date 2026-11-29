package com.fluxplayer.app.settings.screens.storage

import java.util.Locale

/**
 * Produces stable visual shares for the storage cylinder. Positive categories retain a thin
 * visible layer while the exact byte values remain authoritative in the adjacent labels.
 */
internal fun storageSegmentFractions(bytes: List<Long>): List<Float> {
    val safeBytes = bytes.map { it.coerceAtLeast(0L) }
    val total = safeBytes.sum()
    if (total <= 0L) return List(bytes.size) { 0f }

    val minimumVisibleFraction = 0.018f
    val adjusted = safeBytes.map { value ->
        if (value == 0L) 0f else (value.toDouble() / total.toDouble()).toFloat().coerceAtLeast(minimumVisibleFraction)
    }
    val adjustedTotal = adjusted.sum()
    return adjusted.map { it / adjustedTotal }
}

/** Keeps zero-byte categories present as hairline layers without changing their displayed value. */
internal fun storageDisplayFractions(
    fractions: List<Float>,
    zeroFraction: Float = 0.008f,
): List<Float> {
    if (fractions.isEmpty()) return emptyList()
    val safeFractions = fractions.map { it.coerceAtLeast(0f) }
    val positiveTotal = safeFractions.sum()
    val zeroCount = safeFractions.count { it == 0f }
    val reservedForZero = (zeroFraction.coerceAtLeast(0f) * zeroCount).coerceAtMost(1f)
    if (positiveTotal == 0f) {
        return safeFractions.map { zeroFraction.coerceAtLeast(0f) }
    }
    val positiveBudget = 1f - reservedForZero
    return safeFractions.map { fraction ->
        if (fraction == 0f) {
            zeroFraction.coerceAtLeast(0f)
        } else {
            fraction / positiveTotal * positiveBudget
        }
    }
}

internal fun storageLerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction.coerceIn(0f, 1f)

internal fun storageStaggeredProgress(progress: Float, index: Int, count: Int): Float {
    if (count <= 1) return progress.coerceIn(0f, 1f)
    val start = (index.toFloat() / (count - 1).toFloat()) * 0.64f
    val duration = 0.36f
    return ((progress - start) / duration).coerceIn(0f, 1f)
}

internal fun storageLayerVisibleHeight(
    targetHeight: Float,
    seedHeight: Float,
    settleProgress: Float,
    fillProgress: Float,
): Float {
    if (targetHeight <= 0f) return 0f
    val initialHeight = seedHeight.coerceIn(0f, targetHeight)
    return storageLerp(initialHeight, targetHeight, fillProgress) * settleProgress.coerceIn(0f, 1f)
}

internal fun formatStorageSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> "${safe / 1024L} KB"
        safe < 1024L * 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.getDefault(), "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}
