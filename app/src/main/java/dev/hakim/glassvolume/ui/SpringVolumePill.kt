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

/**
 * Custom liquid-glass vertical volume slider with genuine spring physics:
 * - Damped SpringAnimation for level changes (button presses or programmatic updates)
 * - Elastic rubber-band squash & stretch when dragged past 0% or 100%
 * - Dynamic icon contrast inversion as the white liquid fill rises behind the glyph
 * - Specular glass edge highlight tracking the user's touch position
 */
class SpringVolumePill @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class IconType { MEDIA, RING, NOTIF, ALARM, APP }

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

    var currentLevel: Int = 8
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
    var specularShimmerEnabled: Boolean = true
    var hapticsEnabled: Boolean = true
    var glassOpacityPercent: Int = 78
        set(value) {
            field = value.coerceIn(30, 100)
            invalidate()
        }

    var onLevelChanged: ((level: Int, fromUser: Boolean) -> Unit)? = null
    var onInteractionChanged: ((interacting: Boolean) -> Unit)? = null

    private var visualProgress: Float = 0.55f // 0..1 animated
    private var stretchY: Float = 0f          // -1..1 elastic overscroll
    private var touchY: Float = -1f
    private var touchAlpha: Float = 0f
    private var isDragging = false
    private var lastHapticStep = -1

    private val trackRect = RectF()
    private val clipPath = Path()
    private val fillPath = Path()
    private val tmpRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaintLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconPaintDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 16, 34)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val progressProperty = object : FloatPropertyCompat<SpringVolumePill>("visualProgress") {
        override fun getValue(view: SpringVolumePill): Float = view.visualProgress
        override fun setValue(view: SpringVolumePill, value: Float) {
            view.visualProgress = value.coerceIn(0f, 1.03f)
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
        currentLevel = clamped
        val target = clamped.toFloat() / maxLevel.toFloat()
        if (animate) {
            progressSpring.animateToFinalPosition(target)
            if (elasticStretchEnabled && (clamped == maxLevel || clamped == 0)) {
                val impulse = if (clamped == maxLevel) 0.35f else -0.35f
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

    fun playEntrancePulse() {
        scaleX = 0.88f
        scaleY = 0.84f
        alpha = 0f
        animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(260)
            .start()
        val target = currentLevel.toFloat() / maxLevel.toFloat()
        progressSpring.cancel()
        visualProgress = (target - 0.10f).coerceAtLeast(0f)
        progressSpring.animateToFinalPosition(target)
    }

    private fun applyElasticTransform() {
        if (!elasticStretchEnabled) {
            scaleX = 1f
            scaleY = 1f
            translationY = 0f
            return
        }
        val mag = abs(stretchY)
        scaleY = 1f + mag * 0.085f
        scaleX = 1f - mag * 0.045f
        translationY = -stretchY * dp(11f)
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
                isDragging = true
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
                isDragging = false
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

        // Elastic overscroll beyond 0 or 1
        if (elasticStretchEnabled) {
            stretchY = when {
                raw > 1f -> ((raw - 1f) * 1.4f).coerceAtMost(0.95f)
                raw < 0f -> (raw * 1.4f).coerceAtLeast(-0.95f)
                else -> 0f
            }
            applyElasticTransform()
        }

        // Smooth drag tracking through spring for liquid feel
        progressSpring.animateToFinalPosition(clamped)

        val newLevel = (clamped * maxLevel).roundToInt().coerceIn(0, maxLevel)
        if (newLevel != currentLevel) {
            currentLevel = newLevel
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
        val inset = dp(2f)
        trackRect.set(inset, inset, w - inset, h - inset)
        val corner = min(trackRect.width(), trackRect.height()) * 0.44f

        // 1. Frosted glass track body
        val bgAlpha = (glassOpacityPercent * 2.1f).toInt().coerceIn(70, 220)
        trackPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(bgAlpha, 34, 30, 52),
                Color.argb((bgAlpha * 0.88f).toInt(), 20, 18, 32)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        clipPath.reset()
        clipPath.addRoundRect(trackRect, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRoundRect(trackRect, corner, corner, trackPaint)

        // 2. White liquid fill with smooth spring height
        val fillTop = trackRect.bottom - (trackRect.height() * visualProgress.coerceIn(0f, 1f))
        if (fillTop < trackRect.bottom) {
            tmpRect.set(trackRect.left, fillTop, trackRect.right, trackRect.bottom)
            fillPath.reset()
            fillPath.addRect(tmpRect, Path.Direction.CW)
            canvas.drawPath(fillPath, fillPaint)
        }

        // 3. Touch-tracking specular shimmer highlight
        if (specularShimmerEnabled && touchAlpha > 0.01f && touchY >= 0f) {
            val shimmerRadius = trackRect.width() * 1.45f
            shimmerPaint.shader = RadialGradient(
                w * 0.5f, touchY, shimmerRadius,
                intArrayOf(
                    Color.argb((touchAlpha * 95).toInt(), 185, 165, 255),
                    Color.argb(0, 185, 165, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(trackRect, shimmerPaint)
        }

        // 4. Optional top percentage or app badge
        val label = badgeText ?: if (trackRect.width() >= dp(52f)) {
            "${((visualProgress.coerceIn(0f, 1f)) * 100).roundToInt()}"
        } else null
        if (label != null) {
            badgePaint.textSize = dp(11.5f)
            val labelY = trackRect.top + dp(21f)
            badgePaint.color = if (fillTop <= labelY) Color.rgb(26, 22, 42) else Color.argb(200, 245, 243, 255)
            canvas.drawText(label, w / 2f, labelY, badgePaint)
        }

        // 5. Dynamic contrast-inverted icon (light above fill, dark inside fill)
        val cx = w / 2f
        val cy = trackRect.bottom - dp(24f)
        val iconSize = dp(10.5f)

        // Draw white icon over full track
        drawGlyph(canvas, cx, cy, iconSize, iconPaintLight)

        // Clip to liquid fill area and draw dark icon on top for seamless inversion
        if (fillTop < cy + iconSize * 1.4f) {
            canvas.save()
            canvas.clipRect(trackRect.left, fillTop, trackRect.right, trackRect.bottom)
            drawGlyph(canvas, cx, cy, iconSize, iconPaintDark)
            canvas.restore()
        }

        canvas.restore()

        // 6. Specular glass rim stroke
        borderPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(120, 255, 255, 255),
                Color.argb(45, 155, 123, 255),
                Color.argb(85, 255, 255, 255)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(trackRect, corner, corner, borderPaint)
    }

    private fun drawGlyph(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        when (iconType) {
            IconType.MEDIA -> {
                paint.style = Paint.Style.FILL
                val speaker = Path().apply {
                    moveTo(cx - r * 0.85f, cy - r * 0.35f)
                    lineTo(cx - r * 0.35f, cy - r * 0.35f)
                    lineTo(cx + r * 0.2f, cy - r * 0.85f)
                    lineTo(cx + r * 0.2f, cy + r * 0.85f)
                    lineTo(cx - r * 0.35f, cy + r * 0.35f)
                    lineTo(cx - r * 0.85f, cy + r * 0.35f)
                    close()
                }
                canvas.drawPath(speaker, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.8f)
                if (visualProgress > 0.05f) {
                    val arc1 = RectF(cx + r * 0.28f, cy - r * 0.42f, cx + r * 0.72f, cy + r * 0.42f)
                    canvas.drawArc(arc1, -55f, 110f, false, paint)
                }
                if (visualProgress > 0.55f) {
                    val arc2 = RectF(cx + r * 0.25f, cy - r * 0.78f, cx + r * 1.05f, cy + r * 0.78f)
                    canvas.drawArc(arc2, -55f, 110f, false, paint)
                }
                if (visualProgress <= 0.02f) {
                    canvas.drawLine(cx + r * 0.42f, cy - r * 0.32f, cx + r * 0.92f, cy + r * 0.32f, paint)
                    canvas.drawLine(cx + r * 0.92f, cy - r * 0.32f, cx + r * 0.42f, cy + r * 0.32f, paint)
                }
            }

            IconType.RING -> {
                paint.style = Paint.Style.FILL
                val bell = Path().apply {
                    moveTo(cx, cy - r * 0.82f)
                    cubicTo(cx - r * 0.65f, cy - r * 0.75f, cx - r * 0.65f, cy + r * 0.2f, cx - r * 0.85f, cy + r * 0.48f)
                    lineTo(cx + r * 0.85f, cy + r * 0.48f)
                    cubicTo(cx + r * 0.65f, cy + r * 0.2f, cx + r * 0.65f, cy - r * 0.75f, cx, cy - r * 0.82f)
                    close()
                }
                canvas.drawPath(bell, paint)
                canvas.drawCircle(cx, cy + r * 0.7f, r * 0.22f, paint)
            }

            IconType.NOTIF -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.9f)
                val rect = RectF(cx - r * 0.78f, cy - r * 0.58f, cx + r * 0.78f, cy + r * 0.46f)
                canvas.drawRoundRect(rect, r * 0.32f, r * 0.32f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx + r * 0.58f, cy - r * 0.52f, r * 0.28f, paint)
            }

            IconType.ALARM -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.9f)
                canvas.drawCircle(cx, cy + r * 0.08f, r * 0.68f, paint)
                canvas.drawLine(cx, cy - r * 0.28f, cx, cy + r * 0.08f, paint)
                canvas.drawLine(cx, cy + r * 0.08f, cx + r * 0.32f, cy + r * 0.24f, paint)
                canvas.drawLine(cx - r * 0.76f, cy - r * 0.58f, cx - r * 0.42f, cy - r * 0.84f, paint)
                canvas.drawLine(cx + r * 0.76f, cy - r * 0.58f, cx + r * 0.42f, cy - r * 0.84f, paint)
            }

            IconType.APP -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.9f)
                val box = RectF(cx - r * 0.68f, cy - r * 0.68f, cx + r * 0.68f, cy + r * 0.68f)
                canvas.drawRoundRect(box, r * 0.32f, r * 0.32f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, r * 0.26f, paint)
            }
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
