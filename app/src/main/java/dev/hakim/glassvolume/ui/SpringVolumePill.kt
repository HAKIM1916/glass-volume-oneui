package dev.hakim.glassvolume.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Liquid-glass vertical volume capsule matching the reference design & animation:
 * - Frosted top-lit capsule with bright specular white rim border
 * - Organic undulating liquid wave meniscus at the top of the pure white fill
 * - Soft luminous mist glow directly above the wave surface
 * - Rising micro-sparkle particles emitted while adjusting volume
 * - Dynamic split-tone icon inversion (dim white + slash when muted, crisp dark inside fill)
 * - Elastic rubber-band squash & stretch + damped spring physics
 */
class SpringVolumePill @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class IconType { MEDIA, RING, NOTIF, ALARM, APP }

    private data class SparkleParticle(
        var xNorm: Float,
        var yPx: Float,
        var vyPxPerSec: Float,
        var vxPxPerSec: Float,
        var radiusPx: Float,
        var alpha: Float,
        var life: Float,
        var maxLife: Float
    )

    var iconType: IconType = IconType.MEDIA
        set(value) {
            field = value
            invalidate()
        }

    var badgeText: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var maxLevel: Int = 15
        set(value) {
            field = value.coerceAtLeast(1)
            invalidate()
        }

    var currentLevel: Int = 0
        private set

    var springStiffness: Float = 380f
        set(value) {
            field = value.coerceIn(180f, 1200f)
            updateSpringParams()
        }

    var springDamping: Float = 0.72f
        set(value) {
            field = value.coerceIn(0.35f, 1.0f)
            updateSpringParams()
        }

    var elasticStretchEnabled: Boolean = true
    var elasticStrength: Float = 1.0f
    var liquidWaveEnabled: Boolean = true
    var sparklesEnabled: Boolean = true
    var specularShimmerEnabled: Boolean = true
    var hapticsEnabled: Boolean = true
    var glassOpacityPercent: Int = 78
        set(value) {
            field = value.coerceIn(30, 100)
            invalidate()
        }

    var onLevelChanged: ((level: Int, fromUser: Boolean) -> Unit)? = null
    var onInteractionChanged: ((interacting: Boolean) -> Unit)? = null

    private var visualProgress: Float = 0f // 0..1 animated
    private var prevProgress: Float = 0f
    private var stretchY: Float = 0f       // -1..1 elastic overscroll
    private var touchY: Float = -1f
    private var touchAlpha: Float = 0f
    private var lastHapticStep = -1

    // Liquid wave & particle state
    private var wavePhase: Float = Random.nextFloat() * 6.28f
    private var waveEnergy: Float = 0f
    private var mistAlpha: Float = 0f
    private var lastFrameMs: Long = 0L
    private var animScheduled = false
    private val particles = mutableListOf<SparkleParticle>()

    private val trackRect = RectF()
    private val clipPath = Path()
    private val wavePath = Path()
    private val glyphPath = Path()
    private val glyphArc1 = RectF()
    private val glyphArc2 = RectF()
    private val glyphBox = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topMistPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val waveGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaintLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconPaintDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(66, 66, 70)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val shaderMatrix = android.graphics.Matrix()
    private var trackShader: LinearGradient? = null
    private var topMistShader: LinearGradient? = null
    private var borderShader: LinearGradient? = null
    private var lastOpacityForShader: Int = -1

    private fun ensureStaticShaders() {
        if (trackShader == null || lastOpacityForShader != glassOpacityPercent) {
            lastOpacityForShader = glassOpacityPercent
            val bgAlpha = (glassOpacityPercent * 1.75f).toInt().coerceIn(55, 195)
            trackShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(
                    Color.argb((bgAlpha * 0.68f).toInt(), 92, 92, 98),
                    Color.argb((bgAlpha * 0.78f).toInt(), 36, 36, 40),
                    Color.argb(bgAlpha, 12, 12, 14)
                ),
                floatArrayOf(0f, 0.38f, 1f),
                Shader.TileMode.CLAMP
            )
            trackPaint.shader = trackShader
        }
        if (topMistShader == null) {
            topMistShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(
                    Color.argb(95, 255, 255, 255),
                    Color.argb(28, 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            topMistPaint.shader = topMistShader
        }
        if (borderShader == null) {
            borderShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(
                    Color.argb(220, 255, 255, 255),
                    Color.argb(105, 255, 255, 255),
                    Color.argb(55, 255, 255, 255),
                    Color.argb(145, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.25f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            borderPaint.shader = borderShader
        }
    }

    private val progressProperty = object : FloatPropertyCompat<SpringVolumePill>("visualProgress") {
        override fun getValue(view: SpringVolumePill): Float = view.visualProgress
        override fun setValue(view: SpringVolumePill, value: Float) {
            val delta = value - view.visualProgress
            view.prevProgress = view.visualProgress
            view.visualProgress = value.coerceIn(0f, 1.03f)
            if (abs(delta) > 0.0015f) {
                view.exciteWave(abs(delta) * 16f)
            }
            view.invalidate()
        }
    }

    private val stretchProperty = object : FloatPropertyCompat<SpringVolumePill>("stretchY") {
        override fun getValue(view: SpringVolumePill): Float = view.stretchY
        override fun setValue(view: SpringVolumePill, value: Float) {
            view.stretchY = value.coerceIn(-1f, 1f)
            view.applyElasticTransform()
            view.invalidate()
        }
    }

    private val progressSpring = SpringAnimation(this, progressProperty).apply {
        spring = SpringForce(visualProgress).apply {
            stiffness = springStiffness
            dampingRatio = springDamping
        }
    }

    private val stretchSpring = SpringAnimation(this, stretchProperty).apply {
        spring = SpringForce(0f).apply {
            stiffness = 420f
            dampingRatio = 0.56f
        }
    }

    private val touchGlowProperty = object : FloatPropertyCompat<SpringVolumePill>("touchAlpha") {
        override fun getValue(view: SpringVolumePill): Float = view.touchAlpha
        override fun setValue(view: SpringVolumePill, value: Float) {
            view.touchAlpha = value.coerceIn(0f, 1f)
            view.invalidate()
        }
    }

    private val touchGlowSpring = SpringAnimation(this, touchGlowProperty).apply {
        spring = SpringForce(0f).apply {
            stiffness = 500f
            dampingRatio = 0.9f
        }
    }

    private val frameTick = Runnable {
        animScheduled = false
        stepLiquidSimulation()
    }

    init {
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        clipToOutline = false
    }

    private fun updateSpringParams() {
        progressSpring.spring?.apply {
            stiffness = springStiffness
            dampingRatio = springDamping
        }
    }

    fun setLevel(level: Int, animate: Boolean = true) {
        val clamped = level.coerceIn(0, maxLevel)
        val changed = clamped != currentLevel
        currentLevel = clamped
        val target = clamped.toFloat() / maxLevel.toFloat()
        if (animate) {
            progressSpring.animateToFinalPosition(target)
            if (changed) {
                exciteWave(0.85f)
                spawnSparkles(count = if (clamped > 0) 6 else 3)
            }
            if (elasticStretchEnabled && (clamped == maxLevel || clamped == 0) && changed) {
                val impulse = if (clamped == maxLevel) 0.30f else -0.30f
                stretchY = impulse
                applyElasticTransform()
                stretchSpring.animateToFinalPosition(0f)
            }
        } else {
            progressSpring.cancel()
            visualProgress = target
            invalidate()
        }
    }

    fun playLiquidRipple() {
        val target = currentLevel.toFloat() / maxLevel.toFloat()
        if (target > 0.02f) {
            exciteWave(0.68f)
            spawnSparkles(count = 5)
        } else {
            exciteWave(0.32f)
        }
    }

    fun playEntrancePulse() {
        playLiquidRipple()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        animScheduled = false
        lastFrameMs = 0L
        animate().cancel()
        progressSpring.cancel()
        stretchSpring.cancel()
        touchGlowSpring.cancel()
        super.onDetachedFromWindow()
    }

    private fun exciteWave(amount: Float) {
        if (!liquidWaveEnabled) return
        waveEnergy = (waveEnergy + amount).coerceAtMost(1.35f)
        mistAlpha = (mistAlpha + amount * 0.85f).coerceAtMost(1f)
        scheduleFrame()
    }

    private fun spawnSparkles(count: Int) {
        if (!sparklesEnabled || height <= 0 || width <= 0) return
        val topInset = dp(2f)
        val bottomInset = dp(2f)
        val fillTop = (height - bottomInset) - ((height - topInset - bottomInset) * visualProgress.coerceIn(0f, 1f))
        repeat(count) {
            if (particles.size > 26) particles.removeAt(0)
            val life = 0.55f + Random.nextFloat() * 0.75f
            particles.add(
                SparkleParticle(
                    xNorm = 0.14f + Random.nextFloat() * 0.72f,
                    yPx = fillTop - Random.nextFloat() * dp(18f),
                    vyPxPerSec = dp(38f + Random.nextFloat() * 58f),
                    vxPxPerSec = (Random.nextFloat() - 0.5f) * dp(18f),
                    radiusPx = dp(0.9f + Random.nextFloat() * 1.4f),
                    alpha = 0.45f + Random.nextFloat() * 0.50f,
                    life = 0f,
                    maxLife = life
                )
            )
        }
        scheduleFrame()
    }

    private fun scheduleFrame() {
        if (!animScheduled) {
            animScheduled = true
            lastFrameMs = if (lastFrameMs == 0L) SystemClock.uptimeMillis() else lastFrameMs
            postOnAnimation(frameTick)
        }
    }

    private fun stepLiquidSimulation() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 48L)) / 1000f
        lastFrameMs = now

        wavePhase += dt * (7.5f + waveEnergy * 6f)
        waveEnergy *= (1f - dt * 2.4f).coerceAtLeast(0f)
        mistAlpha *= (1f - dt * 1.8f).coerceAtLeast(0f)

        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life += dt
            p.yPx -= p.vyPxPerSec * dt
            p.xNorm += (p.vxPxPerSec * dt) / width.coerceAtLeast(1)
            if (p.life >= p.maxLife || p.yPx < dp(8f)) {
                it.remove()
            }
        }

        invalidate()
        if (waveEnergy > 0.02f || mistAlpha > 0.02f || particles.isNotEmpty()) {
            scheduleFrame()
        } else {
            lastFrameMs = 0L
        }
    }

    private fun applyElasticTransform() {
        if (!elasticStretchEnabled) {
            scaleX = 1f
            scaleY = 1f
            translationY = 0f
            return
        }
        val mag = abs(stretchY) * elasticStrength.coerceIn(0.2f, 2.0f)
        scaleY = 1f + mag * 0.055f
        scaleX = 1f - mag * 0.028f
        translationY = -stretchY * elasticStrength.coerceIn(0.2f, 2.0f) * dp(6f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w / 2f
        pivotY = h / 2f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val topPad = dp(6f)
        val bottomPad = dp(6f)
        val usableH = (height - topPad - bottomPad).coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastHapticStep = -1
                touchY = event.y
                touchGlowSpring.animateToFinalPosition(1f)
                onInteractionChanged?.invoke(true)
                handleTouchProgress(event.y, topPad, usableH)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                touchY = event.y
                handleTouchProgress(event.y, topPad, usableH)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touchGlowSpring.animateToFinalPosition(0f)
                stretchSpring.animateToFinalPosition(0f)
                val snapped = currentLevel.toFloat() / maxLevel.toFloat()
                progressSpring.animateToFinalPosition(snapped)
                onInteractionChanged?.invoke(false)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleTouchProgress(y: Float, topPad: Float, usableH: Float) {
        val raw = 1f - ((y - topPad) / usableH)
        val clamped = raw.coerceIn(0f, 1f)

        if (elasticStretchEnabled) {
            stretchY = when {
                raw > 1f -> ((raw - 1f) * 1.25f).coerceAtMost(0.90f)
                raw < 0f -> (raw * 1.25f).coerceAtLeast(-0.90f)
                else -> 0f
            }
            applyElasticTransform()
        }

        progressSpring.animateToFinalPosition(clamped)
        exciteWave(0.32f)
        if (Random.nextFloat() < 0.65f) {
            spawnSparkles(count = 2)
        }

        val newLevel = (clamped * maxLevel).roundToInt().coerceIn(0, maxLevel)
        if (newLevel != currentLevel) {
            currentLevel = newLevel
            spawnSparkles(count = 4)
            if (hapticsEnabled && newLevel != lastHapticStep) {
                lastHapticStep = newLevel
                val feedback = if (newLevel == 0 || newLevel == maxLevel) {
                    HapticFeedbackConstants.LONG_PRESS
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
                performHapticFeedback(feedback)
            }
            onLevelChanged?.invoke(newLevel, true)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val inset = dp(1.5f)
        trackRect.set(inset, inset, w - inset, h - inset)
        val corner = min(trackRect.width(), trackRect.height()) * 0.5f

        clipPath.reset()
        clipPath.addRoundRect(trackRect, corner, corner, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // 1. Dark smoky frosted glass body (cached shader via Matrix)
        ensureStaticShaders()
        val trackH = trackRect.height().coerceAtLeast(1f)
        shaderMatrix.setScale(1f, trackH)
        shaderMatrix.postTranslate(0f, trackRect.top)
        trackShader?.setLocalMatrix(shaderMatrix)
        canvas.drawRoundRect(trackRect, corner, corner, trackPaint)

        // 2. Soft top luminous frosted arch sheen (signature look from reference)
        val sheenEnd = trackRect.top + trackH * 0.40f
        shaderMatrix.setScale(1f, (sheenEnd - trackRect.top).coerceAtLeast(1f))
        shaderMatrix.postTranslate(0f, trackRect.top)
        topMistShader?.setLocalMatrix(shaderMatrix)
        canvas.drawRect(trackRect.left, trackRect.top, trackRect.right, sheenEnd, topMistPaint)

        // 3. Organic liquid wave fill rising from bottom
        val p = visualProgress.coerceIn(0f, 1f)
        val fillTop = trackRect.bottom - (trackRect.height() * p)
        // Smooth, restrained wave amplitude so it never creates jagged creases or black gaps
        val nearEdgeFade = (min(p, 1f - p) / 0.10f).coerceIn(0f, 1f)
        val waveAmp = if (liquidWaveEnabled && p > 0.01f && p < 0.99f) {
            (dp(0.8f) + waveEnergy * dp(2.4f)) * nearEdgeFade
        } else 0f

        if (p <= 0.005f) {
            wavePath.reset()
        } else {
            // Soft luminous mist halo drawn behind the white fill; bottom extends past wave trough
            // so there is never an exposed horizontal edge or dark seam.
            val glowHeight = dp(28f) + waveEnergy * dp(26f)
            val glowStrength = (58 + (mistAlpha * 78)).toInt().coerceIn(50, 150)
            val glowBottom = (fillTop + waveAmp + dp(10f)).coerceAtMost(trackRect.bottom)
            waveGlowPaint.shader = LinearGradient(
                0f, fillTop - glowHeight, 0f, glowBottom,
                intArrayOf(
                    Color.argb(0, 255, 255, 255),
                    Color.argb((glowStrength * 0.42f).toInt(), 255, 255, 255),
                    Color.argb(glowStrength, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(trackRect.left, fillTop - glowHeight, trackRect.right, glowBottom, waveGlowPaint)

            // Build smooth quadratic Bezier wave meniscus path (no sharp polyline kinks)
            wavePath.reset()
            val segments = 24
            val stepW = trackRect.width() / segments.toFloat()
            fun waveY(index: Int): Float {
                val frac = index.toFloat() / segments.toFloat()
                val offset = (sin(frac * 6.283185f + wavePhase) * waveAmp) +
                    (sin(frac * 12.56637f - wavePhase * 1.25f) * waveAmp * 0.22f)
                return (fillTop + offset).coerceIn(trackRect.top, trackRect.bottom)
            }

            wavePath.moveTo(trackRect.left, trackRect.bottom)
            var prevX = trackRect.left
            var prevY = waveY(0)
            wavePath.lineTo(prevX, prevY)
            for (i in 1..segments) {
                val curX = trackRect.left + i * stepW
                val curY = waveY(i)
                val midX = (prevX + curX) * 0.5f
                val midY = (prevY + curY) * 0.5f
                wavePath.quadTo(prevX, prevY, midX, midY)
                prevX = curX
                prevY = curY
            }
            wavePath.lineTo(prevX, prevY)
            wavePath.lineTo(trackRect.right, trackRect.bottom)
            wavePath.close()
            canvas.drawPath(wavePath, fillPaint)
        }

        // 4. Rising glowing sparkle particles inside the capsule
        if (sparklesEnabled) {
            for (pt in particles) {
                val fade = 1f - (pt.life / pt.maxLife)
                val a = (pt.alpha * fade * 255f).toInt().coerceIn(0, 255)
                particlePaint.color = Color.argb(a, 255, 255, 255)
                val px = trackRect.left + pt.xNorm * trackRect.width()
                canvas.drawCircle(px, pt.yPx, pt.radiusPx, particlePaint)
            }
        }

        // 5. Touch-tracking specular highlight
        if (specularShimmerEnabled && touchAlpha > 0.01f && touchY >= 0f) {
            shimmerPaint.shader = RadialGradient(
                w * 0.5f, touchY, trackRect.width() * 1.4f,
                intArrayOf(
                    Color.argb((touchAlpha * 68).toInt(), 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(trackRect, shimmerPaint)
        }

        // 6. Optional small app badge near top (for per-app sliders)
        badgeText?.let { label ->
            badgePaint.textSize = dp(10.5f)
            val labelY = trackRect.top + dp(20f)
            badgePaint.color = if (fillTop <= labelY) Color.rgb(34, 34, 38) else Color.argb(220, 255, 255, 255)
            canvas.drawText(label, w / 2f, labelY, badgePaint)
        }

        // 7. Split-tone icon near the bottom (dim grey when muted, white above wave, dark inside fill)
        val cx = w / 2f
        val cy = trackRect.bottom - dp(28f)
        val iconSize = dp(11.5f)
        val muted = visualProgress <= 0.02f

        iconPaintLight.color = if (muted) Color.argb(120, 235, 235, 240) else Color.argb(240, 255, 255, 255)
        drawGlyph(canvas, cx, cy, iconSize, iconPaintLight, muted, insideFill = false)

        if (p > 0.02f) {
            canvas.save()
            canvas.clipPath(wavePath)
            drawGlyph(canvas, cx, cy, iconSize, iconPaintDark, muted = false, insideFill = true)
            canvas.restore()
        }

        canvas.restore()

        // 8. Crisp specular glass rim stroke (cached shader via Matrix)
        shaderMatrix.setScale(1f, trackH)
        shaderMatrix.postTranslate(0f, trackRect.top)
        borderShader?.setLocalMatrix(shaderMatrix)
        canvas.drawRoundRect(trackRect, corner, corner, borderPaint)
    }

    private fun drawGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        paint: Paint,
        muted: Boolean,
        insideFill: Boolean
    ) {
        when (iconType) {
            IconType.MEDIA -> {
                paint.style = Paint.Style.FILL
                glyphPath.reset()
                glyphPath.moveTo(cx - r * 0.85f, cy - r * 0.34f)
                glyphPath.lineTo(cx - r * 0.32f, cy - r * 0.34f)
                glyphPath.lineTo(cx + r * 0.25f, cy - r * 0.88f)
                glyphPath.lineTo(cx + r * 0.25f, cy + r * 0.88f)
                glyphPath.lineTo(cx - r * 0.32f, cy + r * 0.34f)
                glyphPath.lineTo(cx - r * 0.85f, cy + r * 0.34f)
                glyphPath.close()
                canvas.drawPath(glyphPath, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.8f)
                if (!muted) {
                    glyphArc1.set(cx + r * 0.30f, cy - r * 0.42f, cx + r * 0.72f, cy + r * 0.42f)
                    canvas.drawArc(glyphArc1, -55f, 110f, false, paint)
                    if (visualProgress > 0.55f) {
                        glyphArc2.set(cx + r * 0.26f, cy - r * 0.78f, cx + r * 1.05f, cy + r * 0.78f)
                        canvas.drawArc(glyphArc2, -55f, 110f, false, paint)
                    }
                }
            }

            IconType.RING -> {
                // Music note icon matching the reference video
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.9f)
                canvas.drawLine(cx + r * 0.16f, cy - r * 0.78f, cx + r * 0.16f, cy + r * 0.46f, paint)
                canvas.drawLine(cx + r * 0.16f, cy - r * 0.78f, cx + r * 0.72f, cy - r * 0.56f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx - r * 0.18f, cy + r * 0.48f, r * 0.33f, paint)
            }

            IconType.NOTIF -> {
                paint.style = Paint.Style.FILL
                glyphPath.reset()
                glyphPath.moveTo(cx, cy - r * 0.84f)
                glyphPath.cubicTo(
                    cx - r * 0.62f, cy - r * 0.76f,
                    cx - r * 0.62f, cy + r * 0.18f,
                    cx - r * 0.86f, cy + r * 0.48f
                )
                glyphPath.lineTo(cx + r * 0.86f, cy + r * 0.48f)
                glyphPath.cubicTo(
                    cx + r * 0.62f, cy + r * 0.18f,
                    cx + r * 0.62f, cy - r * 0.76f,
                    cx, cy - r * 0.84f
                )
                glyphPath.close()
                canvas.drawPath(glyphPath, paint)
                canvas.drawCircle(cx, cy + r * 0.68f, r * 0.20f, paint)
            }

            IconType.ALARM -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy + r * 0.08f, r * 0.72f, paint)
                // Clock hands carved with accurate split-tone contrast
                val oldColor = paint.color
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.8f)
                paint.color = if (insideFill) Color.WHITE else Color.rgb(24, 24, 28)
                canvas.drawLine(cx, cy - r * 0.24f, cx, cy + r * 0.10f, paint)
                canvas.drawLine(cx, cy + r * 0.10f, cx + r * 0.30f, cy + r * 0.26f, paint)
                paint.color = oldColor
                canvas.drawLine(cx - r * 0.82f, cy - r * 0.56f, cx - r * 0.46f, cy - r * 0.86f, paint)
                canvas.drawLine(cx + r * 0.82f, cy - r * 0.56f, cx + r * 0.46f, cy - r * 0.86f, paint)
            }

            IconType.APP -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.9f)
                glyphBox.set(cx - r * 0.68f, cy - r * 0.68f, cx + r * 0.68f, cy + r * 0.68f)
                canvas.drawRoundRect(glyphBox, r * 0.32f, r * 0.32f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, r * 0.26f, paint)
            }
        }

        // Diagonal slash across icon when muted (matching reference video)
        if (muted) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.9f)
            canvas.drawLine(cx - r * 0.82f, cy - r * 0.82f, cx + r * 0.82f, cy + r * 0.82f, paint)
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
