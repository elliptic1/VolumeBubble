package com.tbse.volumebubble

import android.content.Context
import android.os.Build
import android.provider.Settings
import kotlin.math.roundToInt

internal object BubblePreferences {
    const val ENABLED = "enabled"
    const val LOCKED = "locked"
    const val SIZE = "size_dp"
    const val OPACITY = "opacity_percent"
    const val COLOR = "color"
    const val X = "position_x"
    const val Y = "position_y"
    const val PREVIOUS_VOLUME = "previous_media_volume"
    const val SHOW_LEVEL = "show_volume_level"

    val sizeRange = 32..128
    val opacityRange = 20..100
    const val DEFAULT_SIZE = 70
    const val DEFAULT_OPACITY = 100

    fun open(context: Context) = context.getSharedPreferences("volume_bubble", Context.MODE_PRIVATE)

    fun canDraw(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun shouldRestore(enabled: Boolean, canDraw: Boolean) = enabled && canDraw

    fun alpha(percent: Int) = percent.coerceIn(opacityRange) / 100f

    /** Readout text scales with the bubble so it stays legible without covering a small bubble. */
    fun levelTextSp(sizeDp: Int): Float = (sizeDp.coerceIn(sizeRange) * 11f / DEFAULT_SIZE).coerceIn(8f, 16f)

    /** Media volume as 0..100; a stream with no steps reports 0. */
    fun volumePercent(current: Int, max: Int): Int =
        if (max <= 0) 0 else (current.coerceIn(0, max) * 100f / max).roundToInt()

    fun offset(fraction: Float, available: Int): Int =
        (fraction.coerceIn(0f, 1f) * available.coerceAtLeast(0)).roundToInt()

    fun fraction(offset: Int, available: Int, previous: Float): Float =
        if (available > 0) offset.coerceIn(0, available).toFloat() / available else previous
}
