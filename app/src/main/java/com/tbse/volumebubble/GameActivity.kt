package com.tbse.volumebubble

import android.content.Context
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.hypot
import kotlin.random.Random

class GameActivity : AppCompatActivity(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private val frameRunnable = object : Runnable {
        override fun run() {
            updatePhysics()
            handler.postDelayed(this, 16L)
        }
    }

    private lateinit var sensorManager: SensorManager
    private lateinit var container: FrameLayout
    private var running = false

    private val bubbles = mutableListOf<PhysicsBubble>()
    private var gravityX = 0f
    private var gravityY = 9.8f
    private var screenWidth = 0
    private var screenHeight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        container = findViewById(R.id.game_container)
        container.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            screenWidth = right - left
            screenHeight = bottom - top
            if (running && bubbles.isEmpty() && screenWidth > 0 && screenHeight > 0) createBubbles()
        }
    }

    override fun onResume() {
        super.onResume()
        running = true
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensor ->
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        if (screenWidth > 0 && screenHeight > 0) createBubbles()
        handler.post(frameRunnable)
    }

    override fun onPause() {
        running = false
        handler.removeCallbacks(frameRunnable)
        sensorManager.unregisterListener(this)
        container.removeAllViews()
        bubbles.clear()
        super.onPause()
    }

    private fun createBubbles() {
        val random = Random(System.currentTimeMillis())
        repeat(20) {
            val view = layoutInflater.inflate(R.layout.bubble_layout, container, false) as ImageView
            view.setColorFilter(Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)))
            val size = minOf(view.layoutParams.width, screenWidth, screenHeight)
            val radius = size / 2f
            val x = random.nextFloat() * (screenWidth - size) + radius
            val y = random.nextFloat() * (screenHeight - size) + radius
            container.addView(view, size, size)
            view.x = x - radius
            view.y = y - radius
            val bubble = PhysicsBubble(view, x, y, radius)
            setupTouch(bubble)
            bubbles.add(bubble)
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupTouch(bubble: PhysicsBubble) {
        bubble.view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    bubble.dragging = true
                    bubble.vx = 0f
                    bubble.vy = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    val elapsed = (event.eventTime - bubble.lastTouchTime) / 1000f
                    val dx = event.rawX - bubble.lastTouchX
                    val dy = event.rawY - bubble.lastTouchY
                    if (elapsed > 0f) {
                        bubble.vx = dx / elapsed
                        bubble.vy = dy / elapsed
                    }
                    bubble.x += dx
                    bubble.y += dy
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> bubble.dragging = false
            }
            bubble.lastTouchX = event.rawX
            bubble.lastTouchY = event.rawY
            bubble.lastTouchTime = event.eventTime
            true
        }
    }

    private fun updatePhysics() {
        val dt = 0.016f
        val gScale = 5f
        for (i in bubbles.indices) {
            val b = bubbles[i]
            if (!b.dragging) {
                b.vx += gravityX * gScale * dt
                b.vy += gravityY * gScale * dt
                b.x += b.vx * dt
                b.y += b.vy * dt
            }
            if (b.x - b.radius < 0) {
                b.x = b.radius
                b.vx = -b.vx * 0.8f
            } else if (b.x + b.radius > screenWidth) {
                b.x = screenWidth - b.radius
                b.vx = -b.vx * 0.8f
            }
            if (b.y - b.radius < 0) {
                b.y = b.radius
                b.vy = -b.vy * 0.8f
            } else if (b.y + b.radius > screenHeight) {
                b.y = screenHeight - b.radius
                b.vy = -b.vy * 0.8f
            }
        }
        for (i in 0 until bubbles.size) {
            val b1 = bubbles[i]
            for (j in i + 1 until bubbles.size) {
                val b2 = bubbles[j]
                val dx = b2.x - b1.x
                val dy = b2.y - b1.y
                val dist = hypot(dx, dy)
                val minDist = b1.radius + b2.radius
                if (dist < minDist && dist > 0f) {
                    val overlap = 0.5f * (minDist - dist)
                    val nx = dx / dist
                    val ny = dy / dist
                    b1.x -= overlap * nx
                    b1.y -= overlap * ny
                    b2.x += overlap * nx
                    b2.y += overlap * ny
                    val kx = b1.vx - b2.vx
                    val ky = b1.vy - b2.vy
                    val p = kx * nx + ky * ny
                    b1.vx -= p * nx
                    b1.vy -= p * ny
                    b2.vx += p * nx
                    b2.vy += p * ny
                }
            }
        }
        bubbles.forEach {
            it.view.x = it.x - it.radius
            it.view.y = it.y - it.radius
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        gravityX = -event.values[0]
        gravityY = event.values[1]
    }

    private data class PhysicsBubble(
        val view: ImageView,
        var x: Float,
        var y: Float,
        val radius: Float,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var dragging: Boolean = false,
        var lastTouchX: Float = 0f,
        var lastTouchY: Float = 0f,
        var lastTouchTime: Long = 0L
    )
}
