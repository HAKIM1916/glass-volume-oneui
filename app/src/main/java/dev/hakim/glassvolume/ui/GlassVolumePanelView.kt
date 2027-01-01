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
        if (interactingViews.isEmpty()) {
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
            if (interactingViews.isEmpty()) {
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

    fun cancelPanelAnimations() {
        transitionGeneration++
        cancelDismiss()
        morphAnimator?.cancel()
        morphAnimator = null
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
        compactColumn.animate().cancel()
        cardContainer.animate().cancel()
        bottomControlsRow.animate().cancel()
        appsHeader.animate().cancel()
        appsRow.animate().cancel()
        listOf(mediaPill, ringPill, notifPill, alarmPill, compactPill).forEach { it.animate().cancel() }
        appPills.forEach { it.animate().cancel() }
    }

    override fun onDetachedFromWindow() {
        cancelPanelAnimations()
        interactingViews.clear()
        super.onDetachedFromWindow()
    }

    // Silky ease-out curves: gradual organic launch, unhurried floating settle (no early jump)
    private val morphExpandInterpolator = PathInterpolator(0.22f, 0.0f, 0.06f, 1.0f)
    private val morphCollapseInterpolator = PathInterpolator(0.32f, 0.0f, 0.14f, 1.0f)
    private val itemEntranceInterpolator = PathInterpolator(0.18f, 0.86f, 0.24f, 1.0f)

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

    private fun updateModeVisibility(animate: Boolean) {
        val gen = ++transitionGeneration
        morphAnimator?.cancel()
        morphAnimator = null
        compactColumn.animate().cancel()
        cardContainer.animate().cancel()
        bottomControlsRow.animate().cancel()
        appsHeader.animate().cancel()
        appsRow.animate().cancel()
        listOf(mediaPill, ringPill, notifPill, alarmPill, compactPill).forEach { it.animate().cancel() }
        appPills.forEach { it.animate().cancel() }

        val dir = if (config.side == PanelSide.RIGHT) 1f else -1f
        val showApps = isExpanded && appPills.isNotEmpty() && config.perAppVolume
        appsHeader.visibility = if (showApps) View.VISIBLE else View.GONE
        appsRow.visibility = if (showApps) View.VISIBLE else View.GONE

        cardContainer.anchorRight = (config.side == PanelSide.RIGHT)

        if (!animate) {
            compactColumn.alpha = 1f
            compactColumn.translationX = 0f
            compactColumn.scaleX = 1f
            compactColumn.scaleY = 1f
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

            // Smoothly tuck & fade compact column into the anchored edge
            compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
            compactColumn.pivotY = compactColumn.height * 0.5f
            compactColumn.animate()
                .alpha(0f)
                .scaleX(0.90f)
                .scaleY(0.94f)
                .translationX(dir * dp(12))
                .setDuration(210L)
                .setInterpolator(morphCollapseInterpolator)
                .withEndAction {
                    if (gen != transitionGeneration) return@withEndAction
                    compactColumn.visibility = View.GONE
                    compactColumn.alpha = 1f
                    compactColumn.translationX = 0f
                    compactColumn.scaleX = 1f
                    compactColumn.scaleY = 1f
                }
                .start()

            // Prepare cardContainer as INVISIBLE for 1 layout pass so width/height are exact
            cardContainer.morphFromWidthPx = fromW
            cardContainer.morphFraction = 0f
            cardContainer.alpha = 1f
            cardContainer.translationX = 0f
            cardContainer.scaleX = 1f
            cardContainer.scaleY = 1f
            cardContainer.visibility = View.INVISIBLE

            // Stage inner items hidden before revealing so nothing flashes on frame 0
            orderedPills.forEach { pill ->
                pill.alpha = 0f
                pill.translationX = dir * dp(20)
                pill.scaleX = 0.86f
                pill.scaleY = 0.88f
            }
            bottomControlsRow.alpha = 0f
            bottomControlsRow.translationX = dir * dp(16)
            bottomControlsRow.scaleX = 0.90f
            bottomControlsRow.scaleY = 0.90f
            if (showApps) {
                appsHeader.alpha = 0f
                appsRow.alpha = 0f
                appsRow.translationX = dir * dp(14)
            }

            cardContainer.post {
                if (gen != transitionGeneration || !isExpanded) return@post
                cardContainer.visibility = View.VISIBLE

                // Animate the unbroken rounded glass card morphing smoothly out from the screen edge
                morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 680L
                    interpolator = morphExpandInterpolator
                    addUpdateListener { va ->
                        if (gen != transitionGeneration) return@addUpdateListener
                        cardContainer.morphFraction = va.animatedValue as Float
                    }
                    start()
                }

                // Stagger the 4 liquid capsules smoothly outward from the screen edge (no flicker)
                orderedPills.forEachIndexed { i, pill ->
                    val delay = 55L + i * 58L
                    pill.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(delay)
                        .setDuration(460L)
                        .setInterpolator(itemEntranceInterpolator)
                        .start()
                    pill.postDelayed({
                        if (gen == transitionGeneration && isExpanded) {
                            pill.playLiquidRipple()
                        }
                    }, delay + 110L)
                }

                // Gracefully fade in quick action buttons underneath
                bottomControlsRow.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(170L)
                    .setDuration(420L)
                    .setInterpolator(itemEntranceInterpolator)
                    .start()

                if (showApps) {
                    appsHeader.animate()
                        .alpha(1f)
                        .setStartDelay(210L)
                        .setDuration(380L)
                        .setInterpolator(itemEntranceInterpolator)
                        .start()
                    appsRow.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setStartDelay(230L)
                        .setDuration(440L)
                        .setInterpolator(itemEntranceInterpolator)
                        .start()
                }
            }
        } else {
            // Smooth collapse morph back into the compact pill edge footprint
            val targetCompactW = compactColumn.width.toFloat().takeIf { it > 0f } ?: dp(62).toFloat()
            cardContainer.morphFromWidthPx = targetCompactW

            // Softly tuck pills and controls back toward the edge
            val reversePills = orderedPills.asReversed()
            reversePills.forEachIndexed { i, pill ->
                pill.animate()
                    .alpha(0f)
                    .translationX(dir * dp(18))
                    .scaleX(0.88f)
                    .scaleY(0.90f)
                    .setStartDelay(i * 22L)
                    .setDuration(190L)
                    .setInterpolator(morphCollapseInterpolator)
                    .start()
            }
            bottomControlsRow.animate()
                .alpha(0f)
                .translationX(dir * dp(14))
                .setDuration(160L)
                .setInterpolator(morphCollapseInterpolator)
                .start()
            if (appsHeader.visibility == View.VISIBLE) {
                appsHeader.animate().alpha(0f).setDuration(140L).start()
                appsRow.animate().alpha(0f).translationX(dir * dp(14)).setDuration(150L).start()
            }

            morphAnimator = ValueAnimator.ofFloat(cardContainer.morphFraction, 0f).apply {
                duration = 460L
                interpolator = morphCollapseInterpolator
                addUpdateListener { va ->
                    if (gen != transitionGeneration) return@addUpdateListener
                    cardContainer.morphFraction = va.animatedValue as Float
                }
                withEndActionCompat {
                    if (gen != transitionGeneration) return@withEndActionCompat
                    cardContainer.visibility = View.GONE
                    cardContainer.morphFraction = 1f
                    resetChildTransforms()
                }
                start()
            }

            // Bring compact column gracefully into view as card finishes retracting
            compactColumn.visibility = View.INVISIBLE
            compactColumn.post {
                if (gen != transitionGeneration || isExpanded) return@post
                compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
                compactColumn.pivotY = compactColumn.height * 0.5f
                compactColumn.alpha = 0f
                compactColumn.translationX = dir * dp(12)
                compactColumn.scaleX = 0.90f
                compactColumn.scaleY = 0.94f
                compactColumn.visibility = View.VISIBLE
                compactColumn.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(120L)
                    .setDuration(420L)
                    .setInterpolator(itemEntranceInterpolator)
                    .start()
                compactPill.postDelayed({
                    if (gen == transitionGeneration && !isExpanded) {
                        compactPill.playLiquidRipple()
                    }
                }, 200L)
            }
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
        if (isAnimatingOut || alpha < 0.98f || translationX != 0f || scaleX < 0.98f) {
            isAnimatingOut = false
            animate().cancel()
            animate()
                .alpha(1f)
                .setDuration(140L)
                .start()
            slideSpring.animateToFinalPosition(0f)
            scaleXSpring.animateToFinalPosition(1f)
            scaleYSpring.animateToFinalPosition(1f)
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

        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        alpha = 0f
        translationX = direction * dp(110)
        scaleX = 0.90f
        scaleY = 0.92f

        animate().alpha(1f).setDuration(190L).start()
        slideSpring.animateToFinalPosition(0f)
        scaleXSpring.animateToFinalPosition(1f)
        scaleYSpring.animateToFinalPosition(1f)

        val gen = transitionGeneration
        if (isExpanded) {
            listOf(mediaPill, ringPill, notifPill, alarmPill).forEachIndexed { i, pill ->
                pill.postDelayed({
                    if (gen == transitionGeneration && !isAnimatingOut) {
                        pill.playLiquidRipple()
                    }
                }, (60 + i * 40).toLong())
            }
        } else {
            compactPill.postDelayed({
                if (gen == transitionGeneration && !isAnimatingOut) {
                    compactPill.playLiquidRipple()
                }
            }, 50L)
        }
        scheduleDismiss()
    }

    fun animateOut(onDone: (() -> Unit)? = null) {
        cancelDismiss()
        isAnimatingOut = true
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()

        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f
        animate()
            .alpha(0f)
            .translationX(direction * dp(96))
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(200L)
            .withEndAction {
                isAnimatingOut = false
                onDone?.invoke()
            }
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
     * Liquid Glass outer container with bright white top-left/top rim refraction
     * and smooth edge-anchored morphing bounds so the border never clips or jumps.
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
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.35f * resources.displayMetrics.density
        }

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val inset = rimPaint.strokeWidth / 2f + 1f
            val fullW = (width - inset * 2f).coerceAtLeast(1f)
            val fullH = (height - inset * 2f).coerceAtLeast(1f)
            val startW = (if (morphFromWidthPx > 0f) morphFromWidthPx else 62f * d)
                .coerceIn(48f * d, fullW)
            val curW = startW + (fullW - startW) * morphFraction
            val curH = fullH * (0.90f + 0.10f * morphFraction)
            val top = inset + (fullH - curH) * 0.5f
            val bottom = top + curH
            val left = if (anchorRight) width - inset - curW else inset
            val right = if (anchorRight) width - inset else inset + curW

            rect.set(left, top, right, bottom)
            val corner = (31f * d + 3f * d * morphFraction).coerceAtMost(minOf(curW, curH) * 0.5f)
            val alphaScale = (morphFraction / 0.35f).coerceIn(0f, 1f)
            val baseAlpha = (opacityPercent * 1.95f).toInt().coerceIn(85, 225)
            val alpha = (baseAlpha * alphaScale).toInt()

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
                    Color.argb((235 * alphaScale).toInt(), 255, 255, 255),
                    Color.argb((120 * alphaScale).toInt(), 255, 255, 255),
                    Color.argb((72 * alphaScale).toInt(), 255, 255, 255),
                    Color.argb((185 * alphaScale).toInt(), 255, 255, 255)
                ),
                floatArrayOf(0f, 0.32f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, corner, corner, rimPaint)
            super.onDraw(canvas)
        }
    }
}
