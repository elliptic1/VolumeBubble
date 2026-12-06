package com.tbse.volumebubble

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.LightingColorFilter
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.util.TypedValue
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Owns the two overlay windows and their touch handling on the service's main thread. */
// Taps dispatch through performClick(); overlay windows have no parent to inflate against.
@SuppressLint("ClickableViewAccessibility", "InflateParams")
internal class BubbleOverlay(
    service: Context,
    private val preferences: SharedPreferences,
    onTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onRemove: () -> Unit,
    private val onWindowLost: () -> Unit
) {
    @Suppress("DEPRECATION")
    private val windowType = if (Build.VERSION.SDK_INT >= 26) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        WindowManager.LayoutParams.TYPE_PHONE
    }
    private val context = if (Build.VERSION.SDK_INT >= 30) {
        // A Service has no display; createWindowContext() throws unless it starts from a display context.
        val displays = service.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displays.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) service.createDisplayContext(display).createWindowContext(windowType, null) else service
    } else {
        service
    }
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val bubble: View = LayoutInflater.from(context).inflate(R.layout.bubble_overlay, null)
    private val image: ImageView = bubble.findViewById(R.id.bubble_image)
    private val level: TextView = bubble.findViewById(R.id.bubble_level)
    private val trash = LayoutInflater.from(context).inflate(R.layout.bubble_trash_layout, null)
    private val bubbleParams = params(context.getString(R.string.volume_bubble))
    private val trashParams = params(context.getString(R.string.volume_bubble_trash_icon)).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        alpha = 0.8f
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var bounds = getBounds()
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var moved = false
    private var closing = false
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onSingleTapConfirmed(event: MotionEvent) = bubble.performClick()
        override fun onDoubleTap(event: MotionEvent) = true
        override fun onDoubleTapEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) onDoubleTap()
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    val isAttached: Boolean get() = bubble.isAttachedToWindow

    init {
        bubble.setOnClickListener { if (!closing) onTap() }
        bubble.setOnTouchListener { _, event -> handleTouch(event) }
    }

    fun show(onAttached: () -> Unit): Boolean {
        refresh()
        bubble.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (!closing) onAttached()
            }

            override fun onViewDetachedFromWindow(view: View) {
                if (!closing) onWindowLost()
            }
        })
        return withWindow { windows.addView(bubble, bubbleParams) }
    }

    fun refresh() {
        bounds = getBounds()
        if (dragging) {
            dragging = false
            removeWindow(trash)
        }
        val size = preferences.getInt(BubblePreferences.SIZE, BubblePreferences.DEFAULT_SIZE)
        val pixels = dp(size.coerceIn(BubblePreferences.sizeRange)).coerceAtMost(
            minOf(bounds.width(), bounds.height()).coerceAtLeast(1)
        )
        bubbleParams.width = pixels
        bubbleParams.height = pixels
        bubbleParams.x = bounds.left + BubblePreferences.offset(
            preferences.getFloat(BubblePreferences.X, 0f), availableX()
        )
        bubbleParams.y = bounds.top + BubblePreferences.offset(
            preferences.getFloat(BubblePreferences.Y, 0.20f), availableY()
        )
        val opacity = preferences.getInt(BubblePreferences.OPACITY, BubblePreferences.DEFAULT_OPACITY)
        bubble.alpha = BubblePreferences.alpha(opacity)
        val color = preferences.getInt(BubblePreferences.COLOR, 0)
        val tint = TINTS.getOrNull(color)
        if (tint == null || color == 0) {
            image.clearColorFilter()
        } else {
            image.colorFilter = LightingColorFilter(tint, 0)
        }
        level.visibility = if (preferences.getBoolean(BubblePreferences.SHOW_LEVEL, false)) View.VISIBLE else View.GONE
        level.setTextSize(TypedValue.COMPLEX_UNIT_SP, BubblePreferences.levelTextSp(size))
        if (bubble.parent != null) updateBubble()
    }

    /** Shows the media volume as a percentage; null means muted. */
    fun showLevel(percent: Int?) {
        level.text = if (percent == null) context.getString(R.string.volume_muted)
        else context.getString(R.string.volume_level, percent)
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        if (closing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = bubbleParams.x
                startY = bubbleParams.y
                moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!moved && hypot(dx, dy) > touchSlop) {
                    moved = true
                    cancelTap(event)
                    if (!preferences.getBoolean(BubblePreferences.LOCKED, false)) {
                        dragging = true
                        showTrash()
                    }
                }
                if (dragging) {
                    bubbleParams.x = (startX + dx.roundToInt()).coerceIn(bounds.left, bounds.left + availableX())
                    bubbleParams.y = (startY + dy.roundToInt()).coerceIn(bounds.top, bounds.top + availableY())
                    updateBubble()
                    trash.alpha = if (overTrash()) 1f else 0.65f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    val remove = event.actionMasked == MotionEvent.ACTION_UP && overTrash()
                    removeWindow(trash)
                    if (remove) onRemove() else savePosition()
                }
            }
        }
        if (!moved) taps.onTouchEvent(event)
        return true
    }

    private fun cancelTap(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        taps.onTouchEvent(cancel)
        cancel.recycle()
    }

    private fun showTrash() {
        if (trash.parent != null) return
        val size = dp(64).coerceAtMost(minOf(bounds.width(), bounds.height()).coerceAtLeast(1))
        trashParams.width = size
        trashParams.height = size
        trashParams.x = bounds.left + (bounds.width() - size) / 2
        trashParams.y = (bounds.bottom - size - dp(12)).coerceAtLeast(bounds.top)
        trash.alpha = 0.65f
        withWindow { windows.addView(trash, trashParams) }
    }

    private fun overTrash(): Boolean {
        if (trash.parent == null) return false
        val centerX = bubbleParams.x + bubbleParams.width / 2
        val centerY = bubbleParams.y + bubbleParams.height / 2
        return centerX in trashParams.x..(trashParams.x + trashParams.width) &&
            centerY in trashParams.y..(trashParams.y + trashParams.height)
    }

    private fun savePosition() {
        preferences.edit()
            .putFloat(BubblePreferences.X, BubblePreferences.fraction(
                bubbleParams.x - bounds.left, availableX(), preferences.getFloat(BubblePreferences.X, 0f)
            ))
            .putFloat(BubblePreferences.Y, BubblePreferences.fraction(
                bubbleParams.y - bounds.top, availableY(), preferences.getFloat(BubblePreferences.Y, 0.20f)
            ))
            .apply()
    }

    private fun availableX() = (bounds.width() - bubbleParams.width).coerceAtLeast(0)
    private fun availableY() = (bounds.height() - bubbleParams.height).coerceAtLeast(0)
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    @Suppress("DEPRECATION")
    private fun getBounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.maximumWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return Rect(insets.left, insets.top,
                metrics.bounds.width() - insets.right, metrics.bounds.height() - insets.bottom)
        }
        val size = Point()
        windows.defaultDisplay.getSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    @SuppressLint("RtlHardcoded") // Overlay coordinates are physical, not relative to layout direction.
    private fun params(title: String) = WindowManager.LayoutParams(
        1, 1, windowType, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply {
        // Raw touch deltas and saved x offsets are physical coordinates even in RTL locales.
        gravity = Gravity.TOP or Gravity.LEFT
        setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) {
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    private fun updateBubble() {
        withWindow { windows.updateViewLayout(bubble, bubbleParams) }
    }

    private fun withWindow(action: () -> Unit): Boolean = try {
        action()
        true
    } catch (exception: WindowManager.BadTokenException) {
        windowLost(exception)
    } catch (exception: WindowManager.InvalidDisplayException) {
        windowLost(exception)
    } catch (exception: SecurityException) {
        windowLost(exception)
    } catch (exception: IllegalArgumentException) {
        windowLost(exception)
    }

    private fun windowLost(exception: RuntimeException): Boolean {
        Log.w("BubbleOverlay", "Could not attach or update overlay", exception)
        onWindowLost()
        return false
    }

    private fun removeWindow(view: View) {
        if (view.parent == null) return
        try {
            windows.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // WindowManager can detach a window before the view's parent is cleared.
        }
    }

    fun close() {
        closing = true
        removeWindow(trash)
        removeWindow(bubble)
    }

    companion object {
        private val TINTS = intArrayOf(0, 0xff4e91ed.toInt(), 0xff26a678.toInt(), 0xffd76d39.toInt(), 0xffa16dde.toInt())
    }
}
