package dev.hakim.glassvolume.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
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

data class AppVolumeItem(
    val packageName: String,
    val label: String,
    val level: Int,
    val maxLevel: Int = 100
)

/**
 * Full Glass Volume Panel combining:
 * - Compact floating pill mode (Media/System + Ringer/DND quick pill + Expand)
 * - Expanded spring-morph mode (Media, Ring, Alerts, Alarm + up to 4 active apps)
 * - Smooth spring entrance/exit from Right or Left edge
 * - Auto-dismiss timer cancelled while dragging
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

    private var isExpanded = false
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL
    private var dndEnabled = false
    private var interacting = false

    private val handler = Handler(Looper.getMainLooper())
    private val dismissRunnable = Runnable {
        if (!interacting) {
            animateOut { onRequestDismiss?.invoke() }
        }
    }

    private val cardContainer = LinearLayout(context)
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
        cardContainer.setPadding(dp(10), dp(10), dp(10), dp(10))

        slidersRow.orientation = LinearLayout.HORIZONTAL
        slidersRow.gravity = Gravity.CENTER
        slidersRow.clipChildren = false
        slidersRow.clipToPadding = false

        val pillLp = LinearLayout.LayoutParams(dp(58), dp(192)).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }
        slidersRow.addView(mediaPill, pillLp)
        slidersRow.addView(ringPill, LinearLayout.LayoutParams(pillLp))
        slidersRow.addView(notifPill, LinearLayout.LayoutParams(pillLp))
        slidersRow.addView(alarmPill, LinearLayout.LayoutParams(pillLp))

        ringPill.visibility = View.GONE
        notifPill.visibility = View.GONE
        alarmPill.visibility = View.GONE

        cardContainer.addView(slidersRow)

        // Per-app volume section (hidden until expanded and apps available)
        appsHeader.text = "APPS"
        appsHeader.textSize = 10f
        appsHeader.letterSpacing = 0.12f
        appsHeader.setTextColor(Color.argb(170, 235, 230, 255))
        appsHeader.gravity = Gravity.CENTER
        appsHeader.setPadding(0, dp(10), 0, dp(4))
        appsHeader.visibility = View.GONE
        cardContainer.addView(appsHeader)

        appsRow.orientation = LinearLayout.HORIZONTAL
        appsRow.gravity = Gravity.CENTER
        appsRow.clipChildren = false
        appsRow.visibility = View.GONE
        cardContainer.addView(appsRow)

        // Bottom quick-action buttons
        bottomControlsRow.orientation = LinearLayout.HORIZONTAL
        bottomControlsRow.gravity = Gravity.CENTER
        bottomControlsRow.setPadding(0, dp(10), 0, 0)

        styleCircleButton(ringerButton, "🔔", active = false)
        styleCircleButton(dndButton, "☾", active = false)
        styleCircleButton(expandButton, "⋯", active = false)

        val btnLp = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        }
        bottomControlsRow.addView(ringerButton, btnLp)
        bottomControlsRow.addView(dndButton, LinearLayout.LayoutParams(btnLp))
        bottomControlsRow.addView(expandButton, LinearLayout.LayoutParams(btnLp))

        dndButton.visibility = View.GONE

        cardContainer.addView(bottomControlsRow)

        addView(
            cardContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    private fun styleCircleButton(button: TextView, symbol: String, active: Boolean) {
        button.text = symbol
        button.textSize = 16f
        button.gravity = Gravity.CENTER
        button.setTextColor(if (active) Color.rgb(18, 14, 32) else Color.WHITE)
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (active) {
                setColor(Color.WHITE)
            } else {
                setColor(Color.argb(85, 42, 36, 66))
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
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
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            toggleExpanded()
            scheduleDismiss()
        }
    }

    fun applyConfig() {
        val c = config
        val alpha = (c.opacityPercent * 2.35f).toInt().coerceIn(70, 240)
        cardContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(32).toFloat()
            setColor(Color.argb(alpha, 20, 17, 32))
            setStroke(dp(1), Color.argb(95, 255, 255, 255))
        }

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

    fun setStreamLevels(media: Int, mediaMax: Int, ring: Int, ringMax: Int, notif: Int, notifMax: Int, alarm: Int, alarmMax: Int) {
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
        capped.forEachIndexed { idx, app ->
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
            val lp = LinearLayout.LayoutParams(dp(50), dp(110)).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            appsRow.addView(pill, lp)
            appPills.add(pill)
            if (isExpanded) {
                pill.postDelayed({ pill.playEntrancePulse() }, (idx * 55).toLong())
            }
        }
        if (isExpanded) {
            appsHeader.visibility = View.VISIBLE
            appsRow.visibility = View.VISIBLE
        }
    }

    fun toggleExpanded(forceExpanded: Boolean? = null) {
        val next = forceExpanded ?: !isExpanded
        if (next == isExpanded) return
        isExpanded = next

        val extras = listOf(ringPill, notifPill, alarmPill)
        if (isExpanded) {
            extras.forEachIndexed { i, v ->
                v.visibility = View.VISIBLE
                v.alpha = 0f
                v.scaleX = 0.72f
                v.scaleY = 0.78f
                v.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay((i * 45).toLong())
                    .setDuration(260)
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()
            }
            dndButton.visibility = View.VISIBLE
            bounceView(dndButton)
            expandButton.text = "‹"
            if (appPills.isNotEmpty() && config.perAppVolume) {
                appsHeader.visibility = View.VISIBLE
                appsRow.visibility = View.VISIBLE
                appPills.forEachIndexed { i, p ->
                    p.postDelayed({ p.playEntrancePulse() }, (60 + i * 50).toLong())
                }
            }
        } else {
            extras.forEach { v ->
                v.animate()
                    .alpha(0f)
                    .scaleX(0.75f)
                    .scaleY(0.82f)
                    .setDuration(150)
                    .withEndAction { v.visibility = View.GONE }
                    .start()
            }
            dndButton.visibility = View.GONE
            appsHeader.visibility = View.GONE
            appsRow.visibility = View.GONE
            expandButton.text = "⋯"
        }

        // Elastic morph pop on the whole container
        cardContainer.scaleX = 0.94f
        cardContainer.scaleY = 0.96f
        cardContainer.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
    }

    fun animateIn() {
        cancelDismiss()
        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        alpha = 0f
        translationX = direction * dp(88)
        scaleX = 0.88f
        scaleY = 0.88f

        animate().alpha(1f).setDuration(160).start()
        slideSpring.animateToFinalPosition(0f)
        scaleXSpring.animateToFinalPosition(1f)
        scaleYSpring.animateToFinalPosition(1f)
        mediaPill.playEntrancePulse()
        scheduleDismiss()
    }

    fun animateOut(onDone: (() -> Unit)? = null) {
        cancelDismiss()
        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        animate()
            .alpha(0f)
            .translationX(direction * dp(72))
            .scaleX(0.9f)
            .scaleY(0.9f)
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
        val sx = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.84f, 1.12f, 1f)
        val sy = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.84f, 1.12f, 1f)
        AnimatorSet().apply {
            playTogether(sx, sy)
            duration = 240
            start()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
