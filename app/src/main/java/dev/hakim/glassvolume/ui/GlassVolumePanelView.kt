package dev.hakim.glassvolume.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import dev.hakim.glassvolume.config.PanelSide
import dev.hakim.glassvolume.config.VolumeConfig
import java.util.Locale

data class AppVolumeItem(
    val packageName: String,
    val label: String,
    val level: Int,
    val maxLevel: Int = 100
)

/**
 * Outer Liquid Glass Volume Panel matching the reference video:
 * - Rounded dark frosted glass container with bright specular top-to-bottom white rim stroke
 * - 4 tall glass capsules side-by-side: Media, Ring, Notification, Alarm with labels underneath
 * - Optional quick controls row (Ringer mode, DND, Expand per-app sliders)
 * - Smooth spring entrance/exit from Right or Left edge
 */
class GlassVolumePanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var config: VolumeConfig = VolumeConfig()
        set(value) {
            field = value
            applyConfig()
        }

    var onStreamVolumeChange: ((streamType: Int, level: Int) -> Unit)? = null
    var onRingerModeChange: ((mode: Int) -> Unit)? = null
    var onDndToggle: (() -> Unit)? = null
    var onAppVolumeChange: ((packageName: String, level: Int) -> Unit)? = null
    var onRequestDismiss: (() -> Unit)? = null

    private var isExpanded = true
    private var showExtras = false
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL
    private var dndEnabled = false
    private var interacting = false

    private val handler = Handler(Looper.getMainLooper())
    private val dismissRunnable = Runnable {
        if (!interacting) {
            animateOut { onRequestDismiss?.invoke() }
        }
    }

    private val cardContainer = GlassOuterCard(context)
    private val slidersRow = LinearLayout(context)
    private val appsRow = LinearLayout(context)
    private val appsHeader = TextView(context)
    private val bottomControlsRow = LinearLayout(context)

    private val mediaPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.MEDIA }
    private val ringPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.RING }
    private val notifPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.NOTIF }
    private val alarmPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.ALARM }

    private val ringerButton = TextView(context)
    private val dndButton = TextView(context)
    private val expandButton = TextView(context)

    private val slideSpring = SpringAnimation(this, DynamicAnimation.TRANSLATION_X).apply {
        spring = SpringForce(0f).apply {
            stiffness = config.stiffness
            dampingRatio = config.dampingRatio
        }
    }
    private val scaleXSpring = SpringAnimation(this, DynamicAnimation.SCALE_X).apply {
        spring = SpringForce(1f).apply {
            stiffness = config.stiffness
            dampingRatio = config.dampingRatio
        }
    }
    private val scaleYSpring = SpringAnimation(this, DynamicAnimation.SCALE_Y).apply {
        spring = SpringForce(1f).apply {
            stiffness = config.stiffness
            dampingRatio = config.dampingRatio
        }
    }

    private val appPills = mutableListOf<SpringVolumePill>()

    init {
        clipChildren = false
        clipToPadding = false
        buildLayout()
        applyConfig()
        bindListeners()
    }

    private fun buildLayout() {
        cardContainer.orientation = LinearLayout.VERTICAL
        cardContainer.gravity = Gravity.CENTER_HORIZONTAL
        cardContainer.clipChildren = false
        cardContainer.clipToPadding = false
        cardContainer.setPadding(dp(14), dp(14), dp(14), dp(14))

        slidersRow.orientation = LinearLayout.HORIZONTAL
        slidersRow.gravity = Gravity.CENTER
        slidersRow.clipChildren = false
        slidersRow.clipToPadding = false

        val isAr = Locale.getDefault().language.equals("ar", ignoreCase = true)
        val columns = listOf(
            mediaPill to if (isAr) "الوسائط" else "Media",
            ringPill to if (isAr) "الرنين" else "Ring",
            notifPill to if (isAr) "التنبيهات" else "Notif.",
            alarmPill to if (isAr) "المنبه" else "Alarm"
        )

        columns.forEach { (pill, labelText) ->
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            col.addView(
                pill,
                LinearLayout.LayoutParams(dp(54), dp(196)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
            col.addView(TextView(context).apply {
                text = labelText
                textSize = 12f
                setTextColor(Color.argb(242, 255, 255, 255))
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(2), dp(8), dp(2), 0)
            }, LinearLayout.LayoutParams(dp(62), LayoutParams.WRAP_CONTENT))

            slidersRow.addView(col)
        }

        cardContainer.addView(slidersRow)

        // Optional per-app volume section (revealed when tapping extra pill)
        appsHeader.text = if (isAr) "التطبيقات النشطة" else "Active Apps"
        appsHeader.textSize = 10.5f
        appsHeader.letterSpacing = 0.08f
        appsHeader.setTextColor(Color.argb(180, 240, 240, 245))
        appsHeader.gravity = Gravity.CENTER
        appsHeader.setPadding(0, dp(10), 0, dp(4))
        appsHeader.visibility = View.GONE
        cardContainer.addView(appsHeader)

        appsRow.orientation = LinearLayout.HORIZONTAL
        appsRow.gravity = Gravity.CENTER
        appsRow.clipChildren = false
        appsRow.visibility = View.GONE
        cardContainer.addView(appsRow)

        // Compact quick controls tucked gently underneath when expanded
        bottomControlsRow.orientation = LinearLayout.HORIZONTAL
        bottomControlsRow.gravity = Gravity.CENTER
        bottomControlsRow.setPadding(0, dp(10), 0, 0)
        bottomControlsRow.visibility = View.GONE

        styleCircleButton(ringerButton, "🔔", active = false)
        styleCircleButton(dndButton, "☾", active = false)
        styleCircleButton(expandButton, "⋯", active = false)

        val btnLp = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        }
        bottomControlsRow.addView(ringerButton, btnLp)
        bottomControlsRow.addView(dndButton, LinearLayout.LayoutParams(btnLp))
        bottomControlsRow.addView(expandButton, LinearLayout.LayoutParams(btnLp))

        cardContainer.addView(bottomControlsRow)

        addView(
            cardContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    private fun styleCircleButton(button: TextView, symbol: String, active: Boolean) {
        button.text = symbol
        button.textSize = 15f
        button.gravity = Gravity.CENTER
        button.setTextColor(if (active) Color.rgb(20, 20, 24) else Color.WHITE)
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (active) {
                setColor(Color.WHITE)
            } else {
                setColor(Color.argb(72, 42, 42, 48))
                setStroke(dp(1), Color.argb(115, 255, 255, 255))
            }
        }
        button.isClickable = true
        button.isFocusable = true
    }

    private fun bindListeners() {
        val pills = listOf(
            mediaPill to AudioManager.STREAM_MUSIC,
            ringPill to AudioManager.STREAM_RING,
            notifPill to AudioManager.STREAM_NOTIFICATION,
            alarmPill to AudioManager.STREAM_ALARM
        )
        pills.forEach { (pill, streamType) ->
            pill.onLevelChanged = { level, fromUser ->
                if (fromUser) {
                    scheduleDismiss()
                    onStreamVolumeChange?.invoke(streamType, level)
                }
            }
            pill.onInteractionChanged = { active ->
                interacting = active
                if (active) cancelDismiss() else scheduleDismiss()
            }
        }

        ringerButton.setOnClickListener {
            bounceView(it)
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val nextMode = when (ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            setRingerMode(nextMode)
            onRingerModeChange?.invoke(nextMode)
            scheduleDismiss()
        }

        dndButton.setOnClickListener {
            bounceView(it)
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setDndEnabled(!dndEnabled)
            onDndToggle?.invoke()
            scheduleDismiss()
        }

        expandButton.setOnClickListener {
            bounceView(it)
            toggleExpanded()
        }
    }

    fun applyConfig() {
        val c = config
        cardContainer.opacityPercent = c.opacityPercent
        cardContainer.invalidate()

        listOf(slideSpring, scaleXSpring, scaleYSpring).forEach { springAnim ->
            springAnim.spring?.apply {
                stiffness = c.stiffness
                dampingRatio = c.dampingRatio
            }
        }

        (listOf(mediaPill, ringPill, notifPill, alarmPill) + appPills).forEach { pill ->
            pill.springStiffness = c.stiffness
            pill.springDamping = c.dampingRatio
            pill.elasticStretchEnabled = c.elasticStretch
            pill.specularShimmerEnabled = c.specularShimmer
            pill.hapticsEnabled = c.hapticsEnabled
            pill.glassOpacityPercent = c.opacityPercent
        }
    }

    fun setStreamLevels(
        media: Int, mediaMax: Int,
        ring: Int, ringMax: Int,
        notif: Int, notifMax: Int,
        alarm: Int, alarmMax: Int
    ) {
        mediaPill.maxLevel = mediaMax
        mediaPill.setLevel(media, animate = true)
        ringPill.maxLevel = ringMax
        ringPill.setLevel(ring, animate = true)
        notifPill.maxLevel = notifMax
        notifPill.setLevel(notif, animate = true)
        alarmPill.maxLevel = alarmMax
        alarmPill.setLevel(alarm, animate = true)
    }

    fun setRingerMode(mode: Int) {
        ringerMode = mode
        val symbol = when (mode) {
            AudioManager.RINGER_MODE_VIBRATE -> "〰"
            AudioManager.RINGER_MODE_SILENT -> "🔕"
            else -> "🔔"
        }
        styleCircleButton(ringerButton, symbol, active = mode != AudioManager.RINGER_MODE_NORMAL)
    }

    fun setDndEnabled(enabled: Boolean) {
        dndEnabled = enabled
        styleCircleButton(dndButton, "☾", active = enabled)
    }

    fun setActiveApps(apps: List<AppVolumeItem>) {
        appsRow.removeAllViews()
        appPills.clear()
        val capped = if (config.perAppVolume) apps.take(4) else emptyList()
        if (capped.isEmpty()) {
            appsHeader.visibility = View.GONE
            appsRow.visibility = View.GONE
            return
        }
        capped.forEach { app ->
            val pill = SpringVolumePill(context).apply {
                iconType = SpringVolumePill.IconType.APP
                badgeText = app.label.take(4).uppercase()
                maxLevel = app.maxLevel
                springStiffness = config.stiffness
                springDamping = config.dampingRatio
                elasticStretchEnabled = config.elasticStretch
                specularShimmerEnabled = config.specularShimmer
                hapticsEnabled = config.hapticsEnabled
                glassOpacityPercent = config.opacityPercent
                setLevel(app.level, animate = false)
                onLevelChanged = { level, fromUser ->
                    if (fromUser) {
                        scheduleDismiss()
                        onAppVolumeChange?.invoke(app.packageName, level)
                    }
                }
                onInteractionChanged = { active ->
                    interacting = active
                    if (active) cancelDismiss() else scheduleDismiss()
                }
            }
            appsRow.addView(
                pill,
                LinearLayout.LayoutParams(dp(48), dp(104)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
            appPills.add(pill)
        }
    }

    fun toggleExpanded(forceShowExtras: Boolean? = null) {
        val next = forceShowExtras ?: !showExtras
        showExtras = next
        if (showExtras) {
            bottomControlsRow.visibility = View.VISIBLE
            bounceView(bottomControlsRow)
            if (appPills.isNotEmpty() && config.perAppVolume) {
                appsHeader.visibility = View.VISIBLE
                appsRow.visibility = View.VISIBLE
                appPills.forEachIndexed { i, p ->
                    p.postDelayed({ p.playEntrancePulse() }, (i * 55).toLong())
                }
            }
        } else {
            bottomControlsRow.visibility = View.GONE
            appsHeader.visibility = View.GONE
            appsRow.visibility = View.GONE
        }
        cardContainer.scaleX = 0.96f
        cardContainer.scaleY = 0.96f
        cardContainer.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
    }

    fun animateIn() {
        cancelDismiss()
        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        alpha = 0f
        translationX = direction * dp(110)
        scaleX = 0.90f
        scaleY = 0.92f

        animate().alpha(1f).setDuration(170).start()
        slideSpring.animateToFinalPosition(0f)
        scaleXSpring.animateToFinalPosition(1f)
        scaleYSpring.animateToFinalPosition(1f)

        listOf(mediaPill, ringPill, notifPill, alarmPill).forEachIndexed { i, pill ->
            pill.postDelayed({ pill.playEntrancePulse() }, (i * 32).toLong())
        }
        scheduleDismiss()
    }

    fun animateOut(onDone: (() -> Unit)? = null) {
        cancelDismiss()
        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        animate()
            .alpha(0f)
            .translationX(direction * dp(96))
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(180)
            .withEndAction { onDone?.invoke() }
            .start()
    }

    fun scheduleDismiss() {
        handler.removeCallbacks(dismissRunnable)
        handler.postDelayed(dismissRunnable, config.timeoutMs.toLong())
    }

    fun cancelDismiss() {
        handler.removeCallbacks(dismissRunnable)
    }

    private fun bounceView(view: View) {
        val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.88f, 1.08f, 1f)
        val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.88f, 1.08f, 1f)
        AnimatorSet().apply {
            playTogether(sx, sy)
            duration = 220
            start()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * Liquid Glass outer container with bright white top-left/top rim refraction
     * matching the reference video.
     */
    private class GlassOuterCard(context: Context) : LinearLayout(context) {
        var opacityPercent: Int = 78

        private val rect = RectF()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.35f * resources.displayMetrics.density
        }

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            val inset = rimPaint.strokeWidth / 2f + 1f
            rect.set(inset, inset, width - inset, height - inset)
            val corner = 34f * resources.displayMetrics.density
            val alpha = (opacityPercent * 1.95f).toInt().coerceIn(85, 225)

            fillPaint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                intArrayOf(
                    Color.argb((alpha * 0.62f).toInt(), 92, 92, 98),
                    Color.argb((alpha * 0.72f).toInt(), 38, 38, 42),
                    Color.argb(alpha, 10, 10, 12)
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, corner, corner, fillPaint)

            // Crisp bright white specular glass rim border
            rimPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(235, 255, 255, 255),
                    Color.argb(120, 255, 255, 255),
                    Color.argb(72, 255, 255, 255),
                    Color.argb(185, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.32f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, corner, corner, rimPaint)
            super.onDraw(canvas)
        }
    }
}
