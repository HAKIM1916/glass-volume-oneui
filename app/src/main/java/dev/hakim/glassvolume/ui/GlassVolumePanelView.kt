package dev.hakim.glassvolume.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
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
 * Liquid Glass Volume Panel with two states matching the user's reference:
 * 1. Compact state (default on open):
 *    - Single tall glass capsule for the currently active stream
 *    - 3 stacked frosted-glass pill buttons underneath: More (...), Ringer mode, DND (moon)
 * 2. Expanded state (tapping ...):
 *    - Outer dark frosted glass card with bright specular rim
 *    - 4 tall glass capsules side-by-side: Media, Ring, Notification, Alarm with labels
 *    - Optional per-app volume sliders and quick controls underneath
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
    private var activeStream = AudioManager.STREAM_MUSIC
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL
    private var dndEnabled = false
    private var interacting = false

    fun isUserInteracting(): Boolean = interacting

    private val handler = Handler(Looper.getMainLooper())
    private val dismissRunnable = Runnable {
        if (!interacting) {
            animateOut { onRequestDismiss?.invoke() }
        }
    }

    // Stream cache so compact pill stays in sync with expanded pills
    private val streamLevels = mutableMapOf(
        AudioManager.STREAM_MUSIC to 7,
        AudioManager.STREAM_RING to 8,
        AudioManager.STREAM_NOTIFICATION to 6,
        AudioManager.STREAM_ALARM to 10
    )
    private val streamMaxes = mutableMapOf(
        AudioManager.STREAM_MUSIC to 15,
        AudioManager.STREAM_RING to 15,
        AudioManager.STREAM_NOTIFICATION to 15,
        AudioManager.STREAM_ALARM to 15
    )

    // Compact container (default)
    private val compactColumn = LinearLayout(context)
    private val compactPill = SpringVolumePill(context).apply {
        iconType = SpringVolumePill.IconType.MEDIA
    }
    private val compactMoreBtn = GlassActionButton(context, GlassActionButton.Icon.MORE)
    private val compactRingerBtn = GlassActionButton(context, GlassActionButton.Icon.BELL)
    private val compactDndBtn = GlassActionButton(context, GlassActionButton.Icon.MOON)

    // Expanded container (4-pill card)
    private val cardContainer = GlassOuterCard(context)
    private val slidersRow = LinearLayout(context)
    private val appsRow = LinearLayout(context)
    private val appsHeader = TextView(context)
    private val bottomControlsRow = LinearLayout(context)

    private val mediaPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.MEDIA }
    private val ringPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.RING }
    private val notifPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.NOTIF }
    private val alarmPill = SpringVolumePill(context).apply { iconType = SpringVolumePill.IconType.ALARM }

    private val expandedRingerBtn = GlassActionButton(context, GlassActionButton.Icon.BELL)
    private val expandedDndBtn = GlassActionButton(context, GlassActionButton.Icon.MOON)
    private val collapseBtn = GlassActionButton(context, GlassActionButton.Icon.COLLAPSE)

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
        buildCompactLayout()
        buildExpandedLayout()
        applyConfig()
        bindListeners()
        syncCompactFromActiveStream(animate = false)
        updateModeVisibility(animate = false)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (!interacting) {
                animateOut { onRequestDismiss?.invoke() }
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun buildCompactLayout() {
        compactColumn.orientation = LinearLayout.VERTICAL
        compactColumn.gravity = Gravity.CENTER_HORIZONTAL
        compactColumn.clipChildren = false
        compactColumn.clipToPadding = false
        compactColumn.setPadding(dp(4), dp(4), dp(4), dp(4))

        compactColumn.addView(
            compactPill,
            LinearLayout.LayoutParams(dp(54), dp(192)).apply {
                bottomMargin = dp(10)
            }
        )

        val btnLp = {
            LinearLayout.LayoutParams(dp(50), dp(36)).apply {
                bottomMargin = dp(9)
            }
        }
        compactColumn.addView(compactMoreBtn, btnLp())
        compactColumn.addView(compactRingerBtn, btnLp())
        compactColumn.addView(
            compactDndBtn,
            LinearLayout.LayoutParams(dp(50), dp(36))
        )

        addView(
            compactColumn,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    private fun buildExpandedLayout() {
        cardContainer.orientation = LinearLayout.VERTICAL
        cardContainer.gravity = Gravity.CENTER_HORIZONTAL
        cardContainer.clipChildren = false
        cardContainer.clipToPadding = false
        cardContainer.setPadding(dp(14), dp(14), dp(14), dp(12))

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

        // Optional per-app volume section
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

        // Quick controls row in expanded card
        bottomControlsRow.orientation = LinearLayout.HORIZONTAL
        bottomControlsRow.gravity = Gravity.CENTER
        bottomControlsRow.setPadding(0, dp(12), 0, 0)

        val btnLp = LinearLayout.LayoutParams(dp(48), dp(34)).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        }
        bottomControlsRow.addView(expandedRingerBtn, btnLp)
        bottomControlsRow.addView(expandedDndBtn, LinearLayout.LayoutParams(btnLp))
        bottomControlsRow.addView(collapseBtn, LinearLayout.LayoutParams(btnLp))

        cardContainer.addView(bottomControlsRow)
        cardContainer.visibility = View.GONE

        addView(
            cardContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
    }

    private fun bindListeners() {
        compactPill.onLevelChanged = { level, fromUser ->
            if (fromUser) {
                streamLevels[activeStream] = level
                pillForStream(activeStream).setLevel(level, animate = false)
                scheduleDismiss()
                onStreamVolumeChange?.invoke(activeStream, level)
            }
        }
        compactPill.onInteractionChanged = { active ->
            interacting = active
            if (active) cancelDismiss() else scheduleDismiss()
        }

        val pills = listOf(
            mediaPill to AudioManager.STREAM_MUSIC,
            ringPill to AudioManager.STREAM_RING,
            notifPill to AudioManager.STREAM_NOTIFICATION,
            alarmPill to AudioManager.STREAM_ALARM
        )
        pills.forEach { (pill, streamType) ->
            pill.onLevelChanged = { level, fromUser ->
                if (fromUser) {
                    streamLevels[streamType] = level
                    if (streamType == activeStream) {
                        compactPill.setLevel(level, animate = false)
                    }
                    scheduleDismiss()
                    onStreamVolumeChange?.invoke(streamType, level)
                }
            }
            pill.onInteractionChanged = { active ->
                interacting = active
                if (active) cancelDismiss() else scheduleDismiss()
            }
        }

        val ringerClick = OnClickListener { v ->
            bounceView(v)
            if (config.hapticsEnabled) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val nextMode = when (ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            setRingerMode(nextMode)
            onRingerModeChange?.invoke(nextMode)
            scheduleDismiss()
        }
        compactRingerBtn.setOnClickListener(ringerClick)
        expandedRingerBtn.setOnClickListener(ringerClick)

        val dndClick = OnClickListener { v ->
            bounceView(v)
            if (config.hapticsEnabled) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setDndEnabled(!dndEnabled)
            onDndToggle?.invoke()
            scheduleDismiss()
        }
        compactDndBtn.setOnClickListener(dndClick)
        expandedDndBtn.setOnClickListener(dndClick)

        compactMoreBtn.setOnClickListener {
            bounceView(it)
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            toggleExpanded(true)
        }
        collapseBtn.setOnClickListener {
            bounceView(it)
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            toggleExpanded(false)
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

        (listOf(compactPill, mediaPill, ringPill, notifPill, alarmPill) + appPills).forEach { pill ->
            pill.springStiffness = c.stiffness
            pill.springDamping = c.dampingRatio
            pill.elasticStretchEnabled = c.elasticStretch
            pill.specularShimmerEnabled = c.specularShimmer
            pill.hapticsEnabled = c.hapticsEnabled
            pill.glassOpacityPercent = c.opacityPercent
        }
        listOf(
            compactMoreBtn, compactRingerBtn, compactDndBtn,
            expandedRingerBtn, expandedDndBtn, collapseBtn
        ).forEach { btn ->
            btn.opacityPercent = c.opacityPercent
            btn.invalidate()
        }
    }

    fun setActiveStream(streamType: Int) {
        activeStream = when (streamType) {
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_MUSIC -> streamType
            else -> AudioManager.STREAM_MUSIC
        }
        syncCompactFromActiveStream(animate = true)
    }

    fun updateSingleStreamLevel(streamType: Int, level: Int, maxLevel: Int? = null, animate: Boolean = true) {
        val normalized = when (streamType) {
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_MUSIC -> streamType
            else -> return
        }
        if (maxLevel != null && maxLevel > 0) {
            streamMaxes[normalized] = maxLevel
        }
        streamLevels[normalized] = level
        val pill = pillForStream(normalized)
        maxLevel?.takeIf { it > 0 }?.let { pill.maxLevel = it }
        pill.setLevel(level, animate = animate)
        if (normalized == activeStream) {
            syncCompactFromActiveStream(animate = animate)
        }
    }

    fun setStreamLevels(
        media: Int, mediaMax: Int,
        ring: Int, ringMax: Int,
        notif: Int, notifMax: Int,
        alarm: Int, alarmMax: Int
    ) {
        streamLevels[AudioManager.STREAM_MUSIC] = media
        streamMaxes[AudioManager.STREAM_MUSIC] = mediaMax
        streamLevels[AudioManager.STREAM_RING] = ring
        streamMaxes[AudioManager.STREAM_RING] = ringMax
        streamLevels[AudioManager.STREAM_NOTIFICATION] = notif
        streamMaxes[AudioManager.STREAM_NOTIFICATION] = notifMax
        streamLevels[AudioManager.STREAM_ALARM] = alarm
        streamMaxes[AudioManager.STREAM_ALARM] = alarmMax

        mediaPill.maxLevel = mediaMax
        mediaPill.setLevel(media, animate = true)
        ringPill.maxLevel = ringMax
        ringPill.setLevel(ring, animate = true)
        notifPill.maxLevel = notifMax
        notifPill.setLevel(notif, animate = true)
        alarmPill.maxLevel = alarmMax
        alarmPill.setLevel(alarm, animate = true)

        syncCompactFromActiveStream(animate = true)
    }

    private fun syncCompactFromActiveStream(animate: Boolean) {
        compactPill.iconType = when (activeStream) {
            AudioManager.STREAM_RING -> SpringVolumePill.IconType.RING
            AudioManager.STREAM_NOTIFICATION -> SpringVolumePill.IconType.NOTIF
            AudioManager.STREAM_ALARM -> SpringVolumePill.IconType.ALARM
            else -> SpringVolumePill.IconType.MEDIA
        }
        compactPill.maxLevel = streamMaxes[activeStream] ?: 15
        compactPill.setLevel(streamLevels[activeStream] ?: 0, animate = animate)
    }

    private fun pillForStream(streamType: Int): SpringVolumePill = when (streamType) {
        AudioManager.STREAM_RING -> ringPill
        AudioManager.STREAM_NOTIFICATION -> notifPill
        AudioManager.STREAM_ALARM -> alarmPill
        else -> mediaPill
    }

    fun setRingerMode(mode: Int) {
        ringerMode = mode
        val icon = when (mode) {
            AudioManager.RINGER_MODE_VIBRATE -> GlassActionButton.Icon.VIBRATE
            AudioManager.RINGER_MODE_SILENT -> GlassActionButton.Icon.BELL_OFF
            else -> GlassActionButton.Icon.BELL
        }
        val active = mode != AudioManager.RINGER_MODE_NORMAL
        compactRingerBtn.setIconState(icon, active)
        expandedRingerBtn.setIconState(icon, active)
    }

    fun setDndEnabled(enabled: Boolean) {
        dndEnabled = enabled
        compactDndBtn.setIconState(GlassActionButton.Icon.MOON, enabled)
        expandedDndBtn.setIconState(GlassActionButton.Icon.MOON, enabled)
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
        if (isExpanded && appPills.isNotEmpty() && config.perAppVolume) {
            appsHeader.visibility = View.VISIBLE
            appsRow.visibility = View.VISIBLE
        }
    }

    fun toggleExpanded(forceExpanded: Boolean? = null) {
        val next = forceExpanded ?: !isExpanded
        if (next == isExpanded) return
        isExpanded = next
        updateModeVisibility(animate = true)
        scheduleDismiss()
    }

    fun resetToCompact() {
        isExpanded = false
        updateModeVisibility(animate = false)
    }

    // Balanced easing so expansion visibly glides open instead of jumping 90% in the first 100ms
    private val expandInterpolator = PathInterpolator(0.25f, 0.72f, 0.22f, 1.0f)
    private val collapseInterpolator = PathInterpolator(0.38f, 0.0f, 0.22f, 1.0f)

    private fun updateModeVisibility(animate: Boolean) {
        val showView: View = if (isExpanded) cardContainer else compactColumn
        val hideView: View = if (isExpanded) compactColumn else cardContainer
        val dir = if (config.side == PanelSide.RIGHT) 1f else -1f

        showView.animate().cancel()
        hideView.animate().cancel()

        if (isExpanded && appPills.isNotEmpty() && config.perAppVolume) {
            appsHeader.visibility = View.VISIBLE
            appsRow.visibility = View.VISIBLE
        } else {
            appsHeader.visibility = View.GONE
            appsRow.visibility = View.GONE
        }

        if (!animate) {
            hideView.visibility = View.GONE
            hideView.alpha = 1f
            hideView.translationX = 0f
            hideView.scaleX = 1f
            hideView.scaleY = 1f
            showView.visibility = View.VISIBLE
            showView.alpha = 1f
            showView.translationX = 0f
            showView.scaleX = 1f
            showView.scaleY = 1f
            return
        }

        val expandDuration = 620L
        val collapseDuration = 420L
        val outDuration = if (isExpanded) 240L else 220L
        val inDuration = if (isExpanded) expandDuration else collapseDuration
        val easing = if (isExpanded) expandInterpolator else collapseInterpolator

        // Smoothly glide and fade out the outgoing view
        hideView.pivotX = if (config.side == PanelSide.RIGHT) hideView.width.toFloat() else 0f
        hideView.pivotY = hideView.height * 0.5f
        hideView.animate()
            .withLayer()
            .alpha(0f)
            .scaleX(if (isExpanded) 0.85f else 0.72f)
            .scaleY(if (isExpanded) 0.94f else 0.90f)
            .translationX(dir * dp(if (isExpanded) 10 else 28))
            .setDuration(outDuration)
            .setInterpolator(collapseInterpolator)
            .withEndAction {
                hideView.visibility = View.GONE
                hideView.alpha = 1f
                hideView.translationX = 0f
                hideView.scaleX = 1f
                hideView.scaleY = 1f
            }
            .start()

        // Make incoming view INVISIBLE for 1 layout pass so width/height are measured and
        // pivotX anchors cleanly to the screen edge before starting the GPU-layered animation.
        showView.visibility = View.INVISIBLE
        showView.post {
            val targetW = showView.width.toFloat().takeIf { it > 0f }
                ?: showView.measuredWidth.toFloat()
            val targetH = showView.height.toFloat().takeIf { it > 0f }
                ?: showView.measuredHeight.toFloat()
            showView.pivotX = if (config.side == PanelSide.RIGHT) targetW else 0f
            showView.pivotY = targetH * 0.5f
            showView.alpha = 0f
            showView.translationX = dir * dp(if (isExpanded) 32 else 18)
            showView.scaleX = if (isExpanded) 0.58f else 0.88f
            showView.scaleY = if (isExpanded) 0.86f else 0.94f
            showView.visibility = View.VISIBLE
            showView.animate()
                .withLayer()
                .alpha(1f)
                .translationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(if (isExpanded) 30L else 20L)
                .setDuration(inDuration)
                .setInterpolator(easing)
                .start()

            if (isExpanded) {
                listOf(mediaPill, ringPill, notifPill, alarmPill).forEachIndexed { i, pill ->
                    pill.postDelayed({ pill.playEntrancePulse() }, (80 + i * 60).toLong())
                }
            } else {
                compactPill.postDelayed({ compactPill.playEntrancePulse() }, 60L)
            }
        }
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

        if (isExpanded) {
            listOf(mediaPill, ringPill, notifPill, alarmPill).forEachIndexed { i, pill ->
                pill.postDelayed({ pill.playEntrancePulse() }, (i * 32).toLong())
            }
        } else {
            compactPill.postDelayed({ compactPill.playEntrancePulse() }, 24L)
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
     * Rounded glass pill action button with crisp vector-drawn icons
     * matching the reference compact screenshot.
     */
    private class GlassActionButton(
        context: Context,
        private var icon: Icon
    ) : View(context) {

        enum class Icon { MORE, COLLAPSE, BELL, BELL_OFF, VIBRATE, MOON }

        var opacityPercent: Int = 78
        private var active: Boolean = false

        private val rect = RectF()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * resources.displayMetrics.density
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        init {
            isClickable = true
            isFocusable = true
        }

        fun setIconState(nextIcon: Icon, isActive: Boolean) {
            icon = nextIcon
            active = isActive
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val inset = rimPaint.strokeWidth / 2f + 0.5f
            rect.set(inset, inset, width - inset, height - inset)
            val corner = rect.height() / 2f

            if (active && icon == Icon.MOON) {
                fillPaint.shader = null
                fillPaint.color = Color.argb(245, 250, 250, 255)
            } else {
                val alpha = (opacityPercent * 1.9f).toInt().coerceIn(85, 220)
                fillPaint.shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    intArrayOf(
                        Color.argb((alpha * 0.65f).toInt(), 90, 90, 96),
                        Color.argb((alpha * 0.85f).toInt(), 28, 28, 32),
                        Color.argb(alpha, 10, 10, 12)
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, corner, corner, fillPaint)

            rimPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(230, 255, 255, 255),
                    Color.argb(110, 255, 255, 255),
                    Color.argb(65, 255, 255, 255),
                    Color.argb(175, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.35f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, corner, corner, rimPaint)

            val cx = width / 2f
            val cy = height / 2f
            val fg = if (active && icon == Icon.MOON) Color.rgb(20, 20, 24) else Color.WHITE
            iconPaint.color = fg

            when (icon) {
                Icon.MORE -> {
                    iconPaint.style = Paint.Style.FILL
                    val r = 1.9f * d
                    val gap = 6.2f * d
                    canvas.drawCircle(cx - gap, cy, r, iconPaint)
                    canvas.drawCircle(cx, cy, r, iconPaint)
                    canvas.drawCircle(cx + gap, cy, r, iconPaint)
                }
                Icon.COLLAPSE -> {
                    iconPaint.style = Paint.Style.STROKE
                    iconPaint.strokeWidth = 2f * d
                    val s = 4.5f * d
                    path.reset()
                    path.moveTo(cx - s * 0.5f, cy - s)
                    path.lineTo(cx + s * 0.6f, cy)
                    path.lineTo(cx - s * 0.5f, cy + s)
                    canvas.drawPath(path, iconPaint)
                }
                Icon.BELL, Icon.BELL_OFF, Icon.VIBRATE -> {
                    iconPaint.style = Paint.Style.FILL
                    path.reset()
                    path.moveTo(cx - 6.5f * d, cy + 3.5f * d)
                    path.lineTo(cx - 4.8f * d, cy - 1.2f * d)
                    path.quadTo(cx - 4.4f * d, cy - 6.5f * d, cx, cy - 6.5f * d)
                    path.quadTo(cx + 4.4f * d, cy - 6.5f * d, cx + 4.8f * d, cy - 1.2f * d)
                    path.lineTo(cx + 6.5f * d, cy + 3.5f * d)
                    path.close()
                    canvas.drawPath(path, iconPaint)
                    canvas.drawCircle(cx, cy + 5.6f * d, 1.9f * d, iconPaint)

                    if (icon == Icon.BELL_OFF) {
                        iconPaint.style = Paint.Style.STROKE
                        iconPaint.strokeWidth = 1.9f * d
                        canvas.drawLine(cx - 7.5f * d, cy - 6.5f * d, cx + 7.5f * d, cy + 6.5f * d, iconPaint)
                    } else if (icon == Icon.VIBRATE) {
                        iconPaint.style = Paint.Style.STROKE
                        iconPaint.strokeWidth = 1.6f * d
                        canvas.drawLine(cx - 8.5f * d, cy - 3.5f * d, cx - 8.5f * d, cy + 2.5f * d, iconPaint)
                        canvas.drawLine(cx + 8.5f * d, cy - 3.5f * d, cx + 8.5f * d, cy + 2.5f * d, iconPaint)
                    }
                }
                Icon.MOON -> {
                    iconPaint.style = Paint.Style.FILL
                    val outerR = 7.2f * d
                    val innerR = 6.1f * d
                    path.reset()
                    path.fillType = Path.FillType.EVEN_ODD
                    path.addCircle(cx, cy, outerR, Path.Direction.CW)
                    path.addCircle(cx + 3.4f * d, cy - 2.3f * d, innerR, Path.Direction.CW)
                    canvas.drawPath(path, iconPaint)
                }
            }
        }
    }

    /**
     * Liquid Glass outer container with bright white top-left/top rim refraction.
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
