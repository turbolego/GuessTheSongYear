package com.turbolego.songguesser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sakuga-style VFX overlay, drawn in code on a single canvas: shock rings,
 * particle bursts and a floating manga-style score pop. It is non-clickable and
 * removed from accessibility, so the game stays fully playable underneath.
 */
class VfxOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val handler = Handler(Looper.getMainLooper())

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val textFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        textSize = 58f
    }
    private val starburstPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }
    private var starburst = false
    private var starburstStart = 0L
    private val starburstSpokes = 18
    private var textColor = Color.parseColor("#e8a020")

    private class Particle {
        var x: Float
        var y: Float
        var vx: Float
        var vy: Float
        var life: Float
        val maxLife: Float
        val size: Float
        val color: Int

        constructor(
            x: Float, y: Float, vx: Float, vy: Float,
            life: Float, maxLife: Float, size: Float, color: Int
        ) {
            this.x = x; this.y = y; this.vx = vx; this.vy = vy
            this.life = life; this.maxLife = maxLife; this.size = size; this.color = color
        }
    }

    private class Ring(
        val x: Float,
        val y: Float,
        val startRadius: Float,
        val maxRadius: Float,
        var life: Float,
        val maxLife: Float,
        val color: Int
    )

    private val particles = ArrayList<Particle>()
    private val rings = ArrayList<Ring>()
    private var floatingText: String? = null
    private var textStart = 0L
    private var textLife = 1100f
    private var lastFrame = 0L
    private var running = false

    private val tick = Runnable { tickLoop() }

    /** Fired once when the current animation (result or transition) returns to idle. */
    var onAnimationEnd: (() -> Unit)? = null

    /** True when no particles, rings, floating text or starburst are active. */
    val isIdle: Boolean
        get() = !running && particles.isEmpty() && rings.isEmpty() &&
            floatingText == null && !starburst

    private fun tickLoop() {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16f else ((now - lastFrame).coerceAtMost(64L)).toFloat()
        lastFrame = now
        update(dt)
        invalidate()
        if (particles.isNotEmpty() || rings.isNotEmpty() || floatingText != null || starburst) {
            handler.postDelayed(::tickLoop, 16)
        } else {
            running = false
            lastFrame = 0L
            onAnimationEnd?.invoke()
        }
    }

    fun playResult(correct: Boolean, partial: Boolean, points: Int) {
        val color = when {
            partial -> Color.parseColor("#e8a020")
            correct -> Color.parseColor("#3fb950")
            else -> Color.parseColor("#f85149")
        }
        textColor = color
        val cx = width / 2f
        val cy = height * 0.72f
        rings.clear()
        particles.clear()
        floatingText = null

        repeat(3) { i ->
            rings.add(Ring(cx, cy, 40f + i * 40f, 460f, 0f, 900f, color))
        }
        val rnd = Random.Default
        repeat(38) {
            val angle = rnd.nextFloat() * 2f * Math.PI.toFloat()
            val speed = 220f + rnd.nextFloat() * 460f
            particles.add(
                Particle(
                    x = cx, y = cy,
                    vx = cos(angle.toDouble()).toFloat() * speed,
                    vy = sin(angle.toDouble()).toFloat() * speed - 120f,
                    life = 0f,
                    maxLife = 700f + rnd.nextFloat() * 650f,
                    size = 4f + rnd.nextFloat() * 7f,
                    color = if (rnd.nextInt(3) == 0) Color.parseColor("#e8a020") else color
                )
            )
        }
        floatingText = when {
            points > 0 -> "+$points"
            correct -> "POW!"
            else -> "ZAP!"
        }
        textStart = SystemClock.uptimeMillis()
        textLife = 1100f
        starburst = true
        starburstStart = SystemClock.uptimeMillis()
        start()
    }

    fun playTransition() {
        val cx = width / 2f
        val cy = height * 0.3f
        rings.clear()
        particles.clear()
        floatingText = null
        starburst = false
        repeat(2) {
            rings.add(Ring(cx, cy, 20f, 560f, 0f, 520f, Color.parseColor("#e8a020")))
        }
        repeat(16) {
            val angle = Random.nextFloat() * 2f * Math.PI.toFloat()
            val speed = 140f + Random.nextFloat() * 280f
            particles.add(
                Particle(
                    x = cx, y = cy,
                    vx = cos(angle.toDouble()).toFloat() * speed,
                    vy = sin(angle.toDouble()).toFloat() * speed,
                    life = 0f,
                    maxLife = 480f + Random.nextFloat() * 220f,
                    size = 3f + Random.nextFloat() * 4f,
                    color = Color.parseColor("#e8a020")
                )
            )
        }
        start()
    }

    fun clear() {
        handler.removeCallbacks(tick)
        running = false
        lastFrame = 0L
        particles.clear()
        rings.clear()
        floatingText = null
        starburst = false
        invalidate()
    }

    private fun start() {
        if (!running) {
            running = true
            lastFrame = 0L
            handler.post(tick)
        }
    }

    private fun update(dt: Float) {
        val now = SystemClock.uptimeMillis()
        for (i in rings.indices.reversed()) {
            val ring = rings[i]
            ring.life += dt
            if (ring.life >= ring.maxLife) rings.removeAt(i)
        }
        for (i in particles.indices.reversed()) {
            val p = particles[i]
            p.life += dt
            if (p.life >= p.maxLife) {
                particles.removeAt(i)
                continue
            }
            p.x += p.vx * dt / 1000f
            p.y += p.vy * dt / 1000f
            p.vy += 900f * dt / 1000f
            p.vx *= 0.99f
        }
        if (floatingText != null && now - textStart > textLife) floatingText = null
        if (starburst && now - starburstStart >= 700f) starburst = false
    }

    override fun onDetachedFromWindow() {
        clear()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()

        for (ring in rings) {
            val progress = (ring.life / ring.maxLife).coerceIn(0f, 1f)
            val radius = ring.startRadius + (ring.maxRadius - ring.startRadius) * progress
            ringPaint.color = withAlpha(ring.color, 1f - progress)
            ringPaint.strokeWidth = 8f * (1f - progress) + 2f
            canvas.drawCircle(ring.x, ring.y, radius, ringPaint)
        }

        for (p in particles) {
            val progress = (p.life / p.maxLife).coerceIn(0f, 1f)
            particlePaint.color = withAlpha(p.color, 1f - progress)
            val size = p.size * (1f - progress * 0.5f)
            canvas.drawCircle(p.x, p.y, size, particlePaint)
        }

        if (starburst) {
            val progress = ((now - starburstStart) / 700f).coerceIn(0f, 1f)
            if (progress >= 1f) {
                starburst = false
            } else {
                val cx = width / 2f
                val cy = height * 0.72f
                starburstPaint.color = withAlpha(Color.WHITE, (1f - progress) * 0.9f)
                starburstPaint.strokeWidth = 4f * (1f - progress) + 1f
                for (i in 0 until starburstSpokes) {
                    val angle = i * 2f * Math.PI.toFloat() / starburstSpokes
                    val len = (140f + (i % 3) * 90f) * (1f - progress * 0.4f)
                    canvas.drawLine(
                        cx, cy,
                        cx + cos(angle.toDouble()).toFloat() * len,
                        cy + sin(angle.toDouble()).toFloat() * len,
                        starburstPaint
                    )
                }
            }
        }

        floatingText?.let { text ->
            val elapsed = now - textStart
            val progress = (elapsed / textLife).coerceIn(0f, 1f)
            if (progress < 1f) {
                val y = height * 0.72f - progress * 170f
                val alpha = if (progress < 0.15f) progress / 0.15f else 1f - (progress - 0.15f) / 0.85f
                textOutline.textSize = 76f
                textFill.textSize = 64f
                // afterimages: translucent copies offset from the main float
                val afterimages = listOf(-10f to -8f, 10f to 8f, -18f to -14f, 18f to 14f)
                for ((dx, dy) in afterimages) {
                    textOutline.color = withAlpha(Color.BLACK, alpha * 0.35f)
                    textFill.color = withAlpha(textColor, alpha * 0.35f)
                    canvas.drawText(text, width / 2f + dx, y + dy, textOutline)
                    canvas.drawText(text, width / 2f + dx, y + dy, textFill)
                }
                textOutline.color = withAlpha(Color.BLACK, alpha)
                textFill.color = withAlpha(textColor, alpha)
                canvas.drawText(text, width / 2f, y, textOutline)
                canvas.drawText(text, width / 2f, y, textFill)
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}