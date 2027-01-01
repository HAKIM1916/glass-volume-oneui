package dev.hakim.glassvolume.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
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
import dev.hakim.glassvolume.config.ExpandAnimationStyle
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
    private var isAnimatingOut = false
    private var activeStream = AudioManager.STREAM_MUSIC
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL
    private var dndEnabled = false
    private val interactingViews = mutableSetOf<View>()
    private var morphAnimator: ValueAnimator? = null
    private var transitionGeneration = 0

    fun isUserInteracting(): Boolean = interactingViews.isNotEmpty()

    private val handler = Handler(Looper.getMainLooper())
    private val dismissRunnable = Runnable {
        if (!isAnimatingOut && interactingViews.isEmpty()) {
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

    // Silky fluid curves: immediate organic response on expand, crisp continuous settle on collapse & exit
    // Declared BEFORE init {} because init calls updateModeVisibility(animate = false).
    private val morphExpandInterpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val morphCollapseInterpolator = PathInterpolator(0.32f, 0.0f, 0.15f, 1.0f)
    private val liquidSpringExpandInterpolator = PathInterpolator(0.18f, 1.32f, 0.34f, 1.0f)
    private val bloomExpandInterpolator = PathInterpolator(0.16f, 1.0f, 0.30f, 1.0f)
    private val silkSlideInterpolator = PathInterpolator(0.25f, 1.0f, 0.50f, 1.0f)
    private val itemEntranceInterpolator = PathInterpolator(0.20f, 0.90f, 0.25f, 1.0f)
    private val dismissInterpolator = PathInterpolator(0.38f, 0.0f, 0.78f, 0.18f)
    private val pendingTransitionRunnables = mutableListOf<Runnable>()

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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateEdgePivot()
    }

    private fun updateEdgePivot() {
        pivotX = if (config.side == PanelSide.RIGHT) width.toFloat() else 0f
        pivotY = height * 0.5f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (!isAnimatingOut && interactingViews.isEmpty()) {
                animateOut { onRequestDismiss?.invoke() }
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun edgeGravity(): Int =
        (if (config.side == PanelSide.RIGHT) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL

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
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, edgeGravity())
        )
    }

    private fun buildExpandedLayout() {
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
        val pillDescriptions = listOf(
            mediaPill to if (isAr) "الوسائط" else "Media",
            ringPill to if (isAr) "الرنين" else "Ring",
            notifPill to if (isAr) "التنبيهات" else "Notifications",
            alarmPill to if (isAr) "المنبه" else "Alarm"
        )

        // Icon-only liquid glass capsules (labels under pills intentionally removed for clean look)
        pillDescriptions.forEach { (pill, desc) ->
            pill.contentDescription = desc
            slidersRow.addView(
                pill,
                LinearLayout.LayoutParams(dp(54), dp(200)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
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
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, edgeGravity())
        )
    }

    private fun setViewInteracting(view: View, active: Boolean) {
        if (active) {
            interactingViews.add(view)
            cancelDismiss()
        } else {
            interactingViews.remove(view)
            if (interactingViews.isEmpty()) scheduleDismiss()
        }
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
            setViewInteracting(compactPill, active)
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
                setViewInteracting(pill, active)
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
        val g = edgeGravity()
        (compactColumn.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.gravity != g) {
                lp.gravity = g
                compactColumn.layoutParams = lp
            }
        }
        (cardContainer.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.gravity != g) {
                lp.gravity = g
                cardContainer.layoutParams = lp
            }
        }

        cardContainer.opacityPercent = c.opacityPercent
        cardContainer.anchorRight = (c.side == PanelSide.RIGHT)
        cardContainer.invalidate()

        val showApps = isExpanded && appPills.isNotEmpty() && c.perAppVolume
        appsHeader.visibility = if (showApps) View.VISIBLE else View.GONE
        appsRow.visibility = if (showApps) View.VISIBLE else View.GONE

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

    fun setActiveStream(streamType: Int, animate: Boolean = true) {
        activeStream = when (streamType) {
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_MUSIC -> streamType
            else -> AudioManager.STREAM_MUSIC
        }
        syncCompactFromActiveStream(animate = animate)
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
        alarm: Int, alarmMax: Int,
        animate: Boolean = true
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
        mediaPill.setLevel(media, animate = animate)
        ringPill.maxLevel = ringMax
        ringPill.setLevel(ring, animate = animate)
        notifPill.maxLevel = notifMax
        notifPill.setLevel(notif, animate = animate)
        alarmPill.maxLevel = alarmMax
        alarmPill.setLevel(alarm, animate = animate)

        syncCompactFromActiveStream(animate = animate)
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
                    setViewInteracting(this, active)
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
        val showApps = isExpanded && appPills.isNotEmpty() && config.perAppVolume
        appsHeader.visibility = if (showApps) View.VISIBLE else View.GONE
        appsRow.visibility = if (showApps) View.VISIBLE else View.GONE
    }

    fun toggleExpanded(forceExpanded: Boolean? = null) {
        val next = forceExpanded ?: !isExpanded
        if (next == isExpanded) return
        isExpanded = next
        updateModeVisibility(animate = true)
        scheduleDismiss()
    }

    fun resetToCompact() {
        transitionGeneration++
        isExpanded = false
        isAnimatingOut = false
        interactingViews.clear()
        updateModeVisibility(animate = false)
    }

    private fun postTransition(delayMs: Long, gen: Int, action: () -> Unit) {
        val r = object : Runnable {
            override fun run() {
                pendingTransitionRunnables.remove(this)
                if (gen == transitionGeneration) {
                    action()
                }
            }
        }
        pendingTransitionRunnables.add(r)
        if (delayMs <= 0L) {
            handler.post(r)
        } else {
            handler.postDelayed(r, delayMs)
        }
    }

    private fun clearPendingTransitions() {
        for (r in pendingTransitionRunnables) {
            handler.removeCallbacks(r)
        }
        pendingTransitionRunnables.clear()
    }

    private fun compactCascadeItems(): List<View> =
        listOf(compactPill, compactMoreBtn, compactRingerBtn, compactDndBtn)

    private fun cancelChildAnimations() {
        clearPendingTransitions()
        morphAnimator?.cancel()
        morphAnimator = null
        compactColumn.animate().cancel()
        compactCascadeItems().forEach { it.animate().cancel() }
        cardContainer.animate().cancel()
        bottomControlsRow.animate().cancel()
        appsHeader.animate().cancel()
        appsRow.animate().cancel()
        listOf(mediaPill, ringPill, notifPill, alarmPill).forEach { it.animate().cancel() }
        appPills.forEach { it.animate().cancel() }
    }

    fun cancelPanelAnimations() {
        transitionGeneration++
        cancelDismiss()
        cancelChildAnimations()
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
    }

    override fun onDetachedFromWindow() {
        cancelPanelAnimations()
        interactingViews.clear()
        super.onDetachedFromWindow()
    }

    private fun resetChildTransforms() {
        val all = listOf(mediaPill, ringPill, notifPill, alarmPill, bottomControlsRow, appsHeader, appsRow) + appPills
        all.forEach { v ->
            v.animate().cancel()
            v.alpha = 1f
            v.translationX = 0f
            v.scaleX = 1f
            v.scaleY = 1f
        }
    }

    private fun resetCompactTransforms() {
        compactColumn.animate().cancel()
        compactColumn.alpha = 1f
        compactColumn.translationX = 0f
        compactColumn.scaleX = 1f
        compactColumn.scaleY = 1f
        compactCascadeItems().forEach { v ->
            v.animate().cancel()
            v.alpha = 1f
            v.translationX = 0f
            v.scaleX = 1f
            v.scaleY = 1f
        }
    }

    private fun updateModeVisibility(animate: Boolean) {
        val gen = ++transitionGeneration
        cancelChildAnimations()

        val dir = if (config.side == PanelSide.RIGHT) 1f else -1f
        val showApps = isExpanded && appPills.isNotEmpty() && config.perAppVolume
        appsHeader.visibility = if (showApps) View.VISIBLE else View.GONE
        appsRow.visibility = if (showApps) View.VISIBLE else View.GONE

        cardContainer.anchorRight = (config.side == PanelSide.RIGHT)

        if (!animate) {
            resetCompactTransforms()
            compactColumn.visibility = if (isExpanded) View.GONE else View.VISIBLE

            cardContainer.alpha = 1f
            cardContainer.translationX = 0f
            cardContainer.scaleX = 1f
            cardContainer.scaleY = 1f
            cardContainer.morphFraction = 1f
            cardContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE
            resetChildTransforms()
            return
        }

        val orderedPills = if (config.side == PanelSide.RIGHT) {
            listOf(alarmPill, notifPill, ringPill, mediaPill)
        } else {
            listOf(mediaPill, ringPill, notifPill, alarmPill)
        }

        if (isExpanded) {
            val fromW = compactColumn.width.toFloat().takeIf { it > 0f } ?: dp(62).toFloat()
            val style = config.expandStyle
            val cardAlreadyLive = cardContainer.visibility == View.VISIBLE &&
                cardContainer.width > 0 &&
                cardContainer.height > 0 &&
                cardContainer.alpha > 0.05f

            if (cardAlreadyLive) {
                // Smooth in-place reversal when re-expanded mid-collapse (no reset/jump)
                compactColumn.animate()
                    .alpha(0f)
                    .scaleX(0.92f)
                    .scaleY(0.86f)
                    .translationX(dir * dp(8))
                    .setDuration(75L)
                    .setInterpolator(morphCollapseInterpolator)
                    .withEndAction {
                        if (gen != transitionGeneration) return@withEndAction
                        compactColumn.visibility = View.GONE
                        resetCompactTransforms()
                    }
                    .start()

                val remaining = (1f - cardContainer.morphFraction).coerceIn(0f, 1f)
                val dur = (remaining * 340f).toLong().coerceIn(140L, 380L)
                cardContainer.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(140L)
                    .setInterpolator(morphExpandInterpolator)
                    .start()
                morphAnimator = ValueAnimator.ofFloat(cardContainer.morphFraction, 1f).apply {
                    duration = dur
                    interpolator = if (style == ExpandAnimationStyle.LIQUID_SPRING) {
                        liquidSpringExpandInterpolator
                    } else {
                        morphExpandInterpolator
                    }
                    addUpdateListener { va ->
                        if (gen != transitionGeneration) return@addUpdateListener
                        cardContainer.morphFraction = va.animatedValue as Float
                    }
                    start()
                }
                animateExpandedContentsIn(gen, orderedPills, showApps, baseDelayMs = 20L)
                return
            }

            // Dismiss compact column immediately so all styles feel responsive with ZERO blank gap
            compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
            compactColumn.pivotY = compactColumn.height * 0.5f
            compactColumn.animate()
                .alpha(0f)
                .scaleX(0.94f)
                .scaleY(0.90f)
                .translationX(dir * dp(4))
                .setDuration(90L)
                .setInterpolator(morphCollapseInterpolator)
                .withEndAction {
                    if (gen != transitionGeneration) return@withEndAction
                    compactColumn.visibility = View.GONE
                    resetCompactTransforms()
                }
                .start()

            // Anchor card pivot to screen edge for Bloom / Spring / Slide styles
            cardContainer.pivotX = if (config.side == PanelSide.RIGHT) cardContainer.width.toFloat() else 0f
            cardContainer.pivotY = cardContainer.height * 0.5f
            cardContainer.morphFromWidthPx = fromW
            cardContainer.visibility = View.VISIBLE

            when (style) {
                ExpandAnimationStyle.GLASS_MORPH, ExpandAnimationStyle.LIQUID_SPRING -> {
                    val isSpring = style == ExpandAnimationStyle.LIQUID_SPRING
                    cardContainer.morphFraction = 0f
                    cardContainer.alpha = 1f
                    cardContainer.translationX = 0f
                    cardContainer.scaleX = if (isSpring) 0.96f else 1f
                    cardContainer.scaleY = if (isSpring) 0.94f else 1f

                    orderedPills.forEach { pill ->
                        pill.alpha = 0f
                        pill.translationX = dir * dp(if (isSpring) 16 else 12)
                        pill.scaleX = if (isSpring) 0.86f else 0.92f
                        pill.scaleY = if (isSpring) 0.86f else 0.94f
                    }
                    bottomControlsRow.alpha = 0f
                    bottomControlsRow.translationX = dir * dp(10)
                    bottomControlsRow.scaleX = if (isSpring) 0.88f else 0.95f
                    bottomControlsRow.scaleY = if (isSpring) 0.88f else 0.95f
                    if (showApps) {
                        appsHeader.alpha = 0f
                        appsRow.alpha = 0f
                        appsRow.translationX = dir * dp(10)
                    }

                    if (isSpring) {
                        cardContainer.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(400L)
                            .setInterpolator(liquidSpringExpandInterpolator)
                            .start()
                    }
                    morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = if (isSpring) 420L else 360L
                        interpolator = if (isSpring) liquidSpringExpandInterpolator else morphExpandInterpolator
                        addUpdateListener { va ->
                            if (gen != transitionGeneration) return@addUpdateListener
                            cardContainer.morphFraction = (va.animatedValue as Float).coerceIn(0f, 1f)
                        }
                        start()
                    }
                    animateExpandedContentsIn(gen, orderedPills, showApps, baseDelayMs = if (isSpring) 45L else 55L)
                }

                ExpandAnimationStyle.WATERFALL -> {
                    // Instant crisp card shell fade + domino pill cascade from the screen edge
                    cardContainer.morphFraction = 1f
                    cardContainer.alpha = 0f
                    cardContainer.translationX = dir * dp(10)
                    cardContainer.scaleX = 1f
                    cardContainer.scaleY = 1f
                    cardContainer.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(150L)
                        .setInterpolator(morphExpandInterpolator)
                        .start()

                    orderedPills.forEachIndexed { i, pill ->
                        pill.alpha = 0f
                        pill.translationX = dir * dp(38)
                        pill.scaleX = 0.88f
                        pill.scaleY = 0.94f
                        val delay = i * 52L
                        pill.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setStartDelay(delay)
                            .setDuration(290L)
                            .setInterpolator(morphExpandInterpolator)
                            .start()
                        postTransition(delay + 75L, gen) {
                            if (isExpanded) pill.playLiquidRipple()
                        }
                    }
                    bottomControlsRow.alpha = 0f
                    bottomControlsRow.translationX = dir * dp(24)
                    bottomControlsRow.scaleX = 0.92f
                    bottomControlsRow.scaleY = 0.92f
                    bottomControlsRow.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(110L)
                        .setDuration(260L)
                        .setInterpolator(morphExpandInterpolator)
                        .start()
                    if (showApps) {
                        appsHeader.alpha = 0f
                        appsRow.alpha = 0f
                        appsRow.translationX = dir * dp(20)
                        appsHeader.animate().alpha(1f).setStartDelay(140L).setDuration(220L).start()
                        appsRow.animate().alpha(1f).translationX(0f).setStartDelay(155L).setDuration(250L).start()
                    }
                }

                ExpandAnimationStyle.SCALE_BLOOM -> {
                    // Graceful edge-anchored bloom (scale + fade) with zero horizontal drag
                    cardContainer.morphFraction = 1f
                    cardContainer.alpha = 0f
                    cardContainer.translationX = 0f
                    cardContainer.scaleX = 0.72f
                    cardContainer.scaleY = 0.78f
                    resetChildTransforms()
                    cardContainer.animate()
                        .withLayer()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(320L)
                        .setInterpolator(bloomExpandInterpolator)
                        .start()
                    orderedPills.forEachIndexed { i, pill ->
                        postTransition((70 + i * 26).toLong(), gen) {
                            if (isExpanded) pill.playLiquidRipple()
                        }
                    }
                }

                ExpandAnimationStyle.SILK_SLIDE -> {
                    // Ultra-clean 120Hz One UI / iOS edge slide at full card dimensions
                    cardContainer.morphFraction = 1f
                    cardContainer.alpha = 0f
                    cardContainer.translationX = dir * dp(48)
                    cardContainer.scaleX = 1f
                    cardContainer.scaleY = 1f
                    resetChildTransforms()
                    cardContainer.animate()
                        .withLayer()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(260L)
                        .setInterpolator(silkSlideInterpolator)
                        .start()
                    orderedPills.forEachIndexed { i, pill ->
                        postTransition((55 + i * 22).toLong(), gen) {
                            if (isExpanded) pill.playLiquidRipple()
                        }
                    }
                }
            }
        } else {
            // Collapse from expanded back to compact:
            val style = config.expandStyle
            val targetCompactW = compactColumn.width.toFloat().takeIf { it > 0f } ?: dp(62).toFloat()
            val cardVisible = cardContainer.visibility == View.VISIBLE && cardContainer.alpha > 0.05f

            if (!cardVisible) {
                cardContainer.visibility = View.GONE
                cardContainer.alpha = 1f
                cardContainer.morphFraction = 1f
                resetChildTransforms()
                compactColumn.visibility = View.VISIBLE
                compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
                compactColumn.pivotY = compactColumn.height * 0.5f
                compactColumn.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160L)
                    .setInterpolator(itemEntranceInterpolator)
                    .start()
                return
            }

            // Keep compact column ready underneath during handoff (no blank flash!)
            compactColumn.visibility = View.INVISIBLE
            cardContainer.morphFromWidthPx = targetCompactW
            cardContainer.pivotX = if (config.side == PanelSide.RIGHT) cardContainer.width.toFloat() else 0f
            cardContainer.pivotY = cardContainer.height * 0.5f

            val handoffDelay: Long
            when (style) {
                ExpandAnimationStyle.SCALE_BLOOM -> {
                    val dur = 220L
                    handoffDelay = 115L
                    cardContainer.animate()
                        .withLayer()
                        .alpha(0f)
                        .scaleX(0.74f)
                        .scaleY(0.80f)
                        .setDuration(dur)
                        .setInterpolator(dismissInterpolator)
                        .withEndAction {
                            if (gen != transitionGeneration) return@withEndAction
                            cardContainer.visibility = View.GONE
                            cardContainer.alpha = 1f
                            cardContainer.scaleX = 1f
                            cardContainer.scaleY = 1f
                            cardContainer.morphFraction = 1f
                            resetChildTransforms()
                        }
                        .start()
                }

                ExpandAnimationStyle.SILK_SLIDE -> {
                    val dur = 210L
                    handoffDelay = 105L
                    cardContainer.animate()
                        .withLayer()
                        .alpha(0f)
                        .translationX(dir * dp(44))
                        .setDuration(dur)
                        .setInterpolator(dismissInterpolator)
                        .withEndAction {
                            if (gen != transitionGeneration) return@withEndAction
                            cardContainer.visibility = View.GONE
                            cardContainer.alpha = 1f
                            cardContainer.translationX = 0f
                            cardContainer.morphFraction = 1f
                            resetChildTransforms()
                        }
                        .start()
                }

                ExpandAnimationStyle.WATERFALL -> {
                    val reversePills = orderedPills.asReversed()
                    reversePills.forEachIndexed { i, pill ->
                        pill.animate()
                            .alpha(0f)
                            .translationX(dir * dp(32))
                            .scaleX(0.90f)
                            .scaleY(0.94f)
                            .setStartDelay(i * 34L)
                            .setDuration(150L)
                            .setInterpolator(dismissInterpolator)
                            .start()
                    }
                    bottomControlsRow.animate()
                        .alpha(0f)
                        .translationX(dir * dp(20))
                        .setDuration(120L)
                        .setInterpolator(dismissInterpolator)
                        .start()
                    if (appsHeader.visibility == View.VISIBLE) {
                        appsHeader.animate().alpha(0f).setDuration(100L).start()
                        appsRow.animate().alpha(0f).translationX(dir * dp(18)).setDuration(120L).start()
                    }
                    handoffDelay = 140L
                    cardContainer.animate()
                        .alpha(0f)
                        .translationX(dir * dp(10))
                        .setStartDelay(80L)
                        .setDuration(165L)
                        .setInterpolator(dismissInterpolator)
                        .withEndAction {
                            if (gen != transitionGeneration) return@withEndAction
                            cardContainer.visibility = View.GONE
                            cardContainer.alpha = 1f
                            cardContainer.translationX = 0f
                            cardContainer.morphFraction = 1f
                            resetChildTransforms()
                        }
                        .start()
                }

                ExpandAnimationStyle.GLASS_MORPH, ExpandAnimationStyle.LIQUID_SPRING -> {
                    val reversePills = orderedPills.asReversed()
                    reversePills.forEachIndexed { i, pill ->
                        pill.animate()
                            .alpha(0f)
                            .translationX(dir * dp(10))
                            .scaleX(0.92f)
                            .scaleY(0.94f)
                            .setStartDelay(i * 12L)
                            .setDuration(95L)
                            .setInterpolator(morphCollapseInterpolator)
                            .start()
                    }
                    bottomControlsRow.animate()
                        .alpha(0f)
                        .translationX(dir * dp(8))
                        .setStartDelay(0L)
                        .setDuration(90L)
                        .setInterpolator(morphCollapseInterpolator)
                        .start()
                    if (appsHeader.visibility == View.VISIBLE) {
                        appsHeader.animate().alpha(0f).setDuration(85L).start()
                        appsRow.animate().alpha(0f).translationX(dir * dp(8)).setDuration(90L).start()
                    }

                    val baseDur = if (style == ExpandAnimationStyle.LIQUID_SPRING) 280f else 260f
                    val collapseDur = (cardContainer.morphFraction * baseDur).toLong().coerceIn(130L, 280L)
                    handoffDelay = (collapseDur - 125L).coerceAtLeast(60L)
                    morphAnimator = ValueAnimator.ofFloat(cardContainer.morphFraction, 0f).apply {
                        duration = collapseDur
                        interpolator = morphCollapseInterpolator
                        addUpdateListener { va ->
                            if (gen != transitionGeneration) return@addUpdateListener
                            cardContainer.morphFraction = va.animatedValue as Float
                        }
                        withEndActionCompat {
                            if (gen != transitionGeneration) return@withEndActionCompat
                            cardContainer.visibility = View.GONE
                            cardContainer.alpha = 1f
                            cardContainer.morphFraction = 1f
                            resetChildTransforms()
                        }
                        start()
                    }
                    postTransition(handoffDelay, gen) {
                        if (isExpanded) return@postTransition
                        cardContainer.animate()
                            .alpha(0f)
                            .setDuration(125L)
                            .setInterpolator(morphCollapseInterpolator)
                            .start()
                    }
                }
            }

            // Cross-fade compact column IN during handoff so there is NEVER a blank gap
            postTransition(handoffDelay, gen) {
                if (isExpanded) return@postTransition
                compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
                compactColumn.pivotY = compactColumn.height * 0.5f
                compactColumn.alpha = 0f
                compactColumn.translationX = dir * dp(4)
                compactColumn.scaleX = 0.94f
                compactColumn.scaleY = 0.92f
                compactColumn.visibility = View.VISIBLE
                compactColumn.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(155L)
                    .setInterpolator(itemEntranceInterpolator)
                    .start()
                postTransition(75L, gen) {
                    if (!isExpanded) {
                        compactPill.playLiquidRipple()
                    }
                }
            }
        }
    }

    private fun animateExpandedContentsIn(
        gen: Int,
        orderedPills: List<SpringVolumePill>,
        showApps: Boolean,
        baseDelayMs: Long
    ) {
        orderedPills.forEachIndexed { i, pill ->
            val delay = baseDelayMs + i * 28L
            pill.animate()
                .alpha(1f)
                .translationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(delay)
                .setDuration(250L)
                .setInterpolator(itemEntranceInterpolator)
                .start()
            postTransition(delay + 75L, gen) {
                if (isExpanded) {
                    pill.playLiquidRipple()
                }
            }
        }

        bottomControlsRow.animate()
            .alpha(1f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(baseDelayMs + 45L)
            .setDuration(230L)
            .setInterpolator(itemEntranceInterpolator)
            .start()

        if (showApps) {
            appsHeader.animate()
                .alpha(1f)
                .setStartDelay(baseDelayMs + 75L)
                .setDuration(220L)
                .setInterpolator(itemEntranceInterpolator)
                .start()
            appsRow.animate()
                .alpha(1f)
                .translationX(0f)
                .setStartDelay(baseDelayMs + 95L)
                .setDuration(240L)
                .setInterpolator(itemEntranceInterpolator)
                .start()
        }
    }

    private fun ValueAnimator.withEndActionCompat(action: () -> Unit) {
        addListener(object : android.animation.AnimatorListenerAdapter() {
            private var canceled = false
            override fun onAnimationCancel(animation: android.animation.Animator) {
                canceled = true
            }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!canceled) action()
            }
        })
    }

    fun cancelDismissAndShow() {
        cancelDismiss()
        val items = compactCascadeItems()
        val itemNeedsRestore = items.any { it.alpha < 0.98f || it.translationX != 0f || it.scaleX < 0.98f }
        if (isAnimatingOut || alpha < 0.98f || translationX != 0f || scaleX < 0.98f || itemNeedsRestore) {
            isAnimatingOut = false
            updateEdgePivot()
            animate().cancel()
            animate()
                .alpha(1f)
                .setDuration(140L)
                .start()
            slideSpring.animateToFinalPosition(0f)
            scaleXSpring.animateToFinalPosition(1f)
            scaleYSpring.animateToFinalPosition(1f)
            items.forEachIndexed { i, item ->
                item.animate().cancel()
                item.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(i * 22L)
                    .setDuration(190L)
                    .setInterpolator(morphExpandInterpolator)
                    .start()
            }
        }
        scheduleDismiss()
    }

    fun animateIn() {
        cancelDismiss()
        isAnimatingOut = false
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
        updateEdgePivot()

        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        val gen = transitionGeneration

        if (!isExpanded) {
            // Reset parent container so each compact item cascades individually from the edge
            alpha = 1f
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            compactColumn.animate().cancel()
            compactColumn.alpha = 1f
            compactColumn.translationX = 0f
            compactColumn.scaleX = 1f
            compactColumn.scaleY = 1f

            val items = compactCascadeItems()
            items.forEachIndexed { i, item ->
                item.animate().cancel()
                item.alpha = 0f
                item.translationX = direction * dp(44)
                item.scaleX = 0.90f
                item.scaleY = 0.94f
                item.animate()
                    .withLayer()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(i * 38L)
                    .setDuration(280L)
                    .setInterpolator(morphExpandInterpolator)
                    .start()
            }
            postTransition(55L, gen) {
                if (!isAnimatingOut) {
                    compactPill.playLiquidRipple()
                }
            }
        } else {
            alpha = 0f
            translationX = direction * dp(26)
            scaleX = 0.86f
            scaleY = 0.92f

            animate()
                .alpha(1f)
                .setDuration(175L)
                .setInterpolator(itemEntranceInterpolator)
                .start()
            slideSpring.animateToFinalPosition(0f)
            scaleXSpring.animateToFinalPosition(1f)
            scaleYSpring.animateToFinalPosition(1f)

            listOf(mediaPill, ringPill, notifPill, alarmPill).forEachIndexed { i, pill ->
                postTransition((60 + i * 32).toLong(), gen) {
                    if (!isAnimatingOut) {
                        pill.playLiquidRipple()
                    }
                }
            }
        }
        scheduleDismiss()
    }

    fun animateOut(onDone: (() -> Unit)? = null) {
        if (isAnimatingOut) return
        cancelDismiss()
        isAnimatingOut = true
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
        updateEdgePivot()

        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f

        if (!isExpanded) {
            val items = compactCascadeItems()
            items.forEachIndexed { i, item ->
                item.animate().cancel()
                val anim = item.animate()
                    .withLayer()
                    .alpha(0f)
                    .translationX(direction * dp(44))
                    .scaleX(0.90f)
                    .scaleY(0.94f)
                    .setStartDelay(i * 34L)
                    .setDuration(200L)
                    .setInterpolator(dismissInterpolator)
                if (i == items.lastIndex) {
                    anim.withEndAction {
                        isAnimatingOut = false
                        onDone?.invoke()
                    }
                }
                anim.start()
            }
        } else {
            animate()
                .withLayer()
                .alpha(0f)
                .translationX(direction * dp(32))
                .scaleX(0.84f)
                .scaleY(0.90f)
                .setDuration(230L)
                .setInterpolator(dismissInterpolator)
                .withEndAction {
                    isAnimatingOut = false
                    onDone?.invoke()
                }
                .start()
        }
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
     * Liquid Glass outer container with bright white top-left/top rim refraction,
     * smooth edge-anchored morphing bounds, and strict dispatchDraw clipping so no
     * pill or control can ever poke outside the card border during expand/collapse.
     */
    private class GlassOuterCard(context: Context) : LinearLayout(context) {
        var opacityPercent: Int = 78
        var anchorRight: Boolean = true
        var morphFromWidthPx: Float = 0f
        var morphFraction: Float = 1f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }

        private val rect = RectF()
        private val clipPath = Path()
        private var cornerPx: Float = 0f
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.35f * resources.displayMetrics.density
        }

        init {
            setWillNotDraw(false)
        }

        private fun updateCardGeometry() {
            val d = resources.displayMetrics.density
            val inset = rimPaint.strokeWidth / 2f + 1f
            val fullW = (width - inset * 2f).coerceAtLeast(1f)
            val fullH = (height - inset * 2f).coerceAtLeast(1f)
            val startW = (if (morphFromWidthPx > 0f) morphFromWidthPx else 62f * d)
                .coerceIn(48f * d, fullW)
            val curW = startW + (fullW - startW) * morphFraction
            val curH = fullH * (0.86f + 0.14f * morphFraction)
            val top = inset + (fullH - curH) * 0.5f
            val bottom = top + curH
            val left = if (anchorRight) width - inset - curW else inset
            val right = if (anchorRight) width - inset else inset + curW

            rect.set(left, top, right, bottom)
            cornerPx = (31f * d + 3f * d * morphFraction).coerceAtMost(minOf(curW, curH) * 0.5f)
        }

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            updateCardGeometry()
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
            canvas.drawRoundRect(rect, cornerPx, cornerPx, fillPaint)
        }

        override fun dispatchDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) {
                super.dispatchDraw(canvas)
                return
            }
            updateCardGeometry()
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerPx, cornerPx, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)

            // Draw crisp specular glass rim on top so clipped children never cover the border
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
            canvas.drawRoundRect(rect, cornerPx, cornerPx, rimPaint)
        }
    }
}
