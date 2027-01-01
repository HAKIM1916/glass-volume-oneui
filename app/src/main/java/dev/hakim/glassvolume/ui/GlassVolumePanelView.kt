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
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import dev.hakim.glassvolume.config.ExpandAnimationStyle
import dev.hakim.glassvolume.config.PanelSide
import dev.hakim.glassvolume.config.VolumeConfig
import java.util.Locale

/**
 * Liquid Glass Volume Panel with two states matching the user's reference:
 * 1. Compact state (default on open):
 *    - Single tall glass capsule for the currently active stream
 *    - 3 stacked frosted-glass pill buttons underneath: More (...), Ringer mode, DND (moon)
 * 2. Expanded state (tapping ...):
 *    - Outer dark frosted glass card with bright specular rim
 *    - 4 tall glass capsules side-by-side: Media, Ring, Notification, Alarm
 *    - Quick controls row underneath (Ringer, DND, Collapse)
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
    var onRequestDismiss: (() -> Unit)? = null

    private var isExpanded = false
    private var isAnimatingOut = false
    private var activeStream = AudioManager.STREAM_MUSIC
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL
    private var dndEnabled = false
    private val interactingViews = mutableSetOf<View>()
    private var morphProgress = 0f // 0f = compact, 1f = expanded (single unified spring clock)
    private var morphAnimator: ValueAnimator? = null
    private var transitionGeneration = 0

    fun isUserInteracting(): Boolean = interactingViews.isNotEmpty()

    private val handler = Handler(Looper.getMainLooper())
    private var dismissFallbackRunnable: Runnable? = null
    private val dismissRunnable: Runnable = object : Runnable {
        override fun run() {
            if (isAnimatingOut) return
            if (interactingViews.isEmpty()) {
                animateOut { onRequestDismiss?.invoke() }
            } else {
                // Reschedule instead of dying silently so the panel can never stay stuck forever
                handler.removeCallbacks(this)
                handler.postDelayed(this, 2000L)
            }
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

    private val morphProgressProperty = object : androidx.dynamicanimation.animation.FloatPropertyCompat<GlassVolumePanelView>("morphProgress") {
        override fun getValue(view: GlassVolumePanelView): Float = view.morphProgress
        override fun setValue(view: GlassVolumePanelView, value: Float) {
            view.morphProgress = value.coerceIn(-0.04f, 1.08f)
            view.applyMorphFrame(view.morphProgress)
        }
    }

    private val morphSpring = SpringAnimation(this, morphProgressProperty).apply {
        spring = SpringForce(0f).apply {
            stiffness = 340f
            dampingRatio = 0.78f
        }
        minimumVisibleChange = 0.002f
        addEndListener { _, canceled, _, _ ->
            if (!canceled) {
                onMorphSettled()
            }
        }
    }

    // Silky fluid curves for cascade appear/dismiss
    // Declared BEFORE init {} because init calls updateModeVisibility(animate = false).
    private val morphExpandInterpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    private val morphCollapseInterpolator = PathInterpolator(0.32f, 0.0f, 0.15f, 1.0f)
    private val itemEntranceInterpolator = PathInterpolator(0.20f, 0.90f, 0.25f, 1.0f)
    private val dismissInterpolator = PathInterpolator(0.38f, 0.0f, 0.78f, 0.18f)
    private val pendingTransitionRunnables = mutableListOf<Runnable>()

    // Stable overlay bounds: keep cardContainer INVISIBLE (instead of GONE) when collapsed
    // once OnComputeInternalInsetsListener is active so WindowManager never resizes the
    // BLASTBufferQueue surface during expand/collapse (eliminates ghosting & S-curve tearing).
    private var internalInsetsListenerProxy: Any? = null
    private var useStableOverlayBounds: Boolean = false
    private val touchableRect = android.graphics.Rect()
    private var setTouchableInsetsMethod: java.lang.reflect.Method? = null
    private var touchableRegionField: java.lang.reflect.Field? = null

    init {
        clipChildren = false
        clipToPadding = false
        setPadding(dp(6), dp(6), dp(6), dp(6))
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
        compactColumn.setPadding(dp(6), dp(18), dp(6), dp(18))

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
        cardContainer.setPadding(dp(14), dp(18), dp(14), dp(18))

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
            if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            toggleExpanded(true)
        }
        collapseBtn.setOnClickListener {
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

        listOf(slideSpring, scaleXSpring, scaleYSpring).forEach { springAnim ->
            springAnim.spring?.apply {
                stiffness = c.stiffness
                dampingRatio = c.dampingRatio
            }
        }

        listOf(compactPill, mediaPill, ringPill, notifPill, alarmPill).forEach { pill ->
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
        listOf(mediaPill, ringPill, notifPill, alarmPill).forEach { it.animate().cancel() }
    }

    fun clearInteractionState() {
        interactingViews.clear()
        isAnimatingOut = false
        cancelDismissFallback()
    }

    private fun cancelDismissFallback() {
        dismissFallbackRunnable?.let { handler.removeCallbacks(it) }
        dismissFallbackRunnable = null
    }

    fun cancelPanelAnimations() {
        transitionGeneration++
        isAnimatingOut = false
        cancelDismiss()
        cancelDismissFallback()
        morphSpring.cancel()
        setMorphLayers(false)
        cancelChildAnimations()
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachInternalInsetsListener()
        if (useStableOverlayBounds && !isExpanded && cardContainer.visibility == View.GONE) {
            cardContainer.visibility = View.INVISIBLE
            cardContainer.alpha = 0f
        }
    }

    override fun onDetachedFromWindow() {
        detachInternalInsetsListener()
        cancelPanelAnimations()
        interactingViews.clear()
        super.onDetachedFromWindow()
    }

    private fun attachInternalInsetsListener() {
        if (internalInsetsListenerProxy != null) return
        val attached = runCatching {
            val vto = viewTreeObserver
            if (!vto.isAlive) return@runCatching false
            val listenerClass = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
            val infoClass = Class.forName("android.view.ViewTreeObserver\$InternalInsetsInfo")
            val touchableInsetsRegion = infoClass.getField("TOUCHABLE_INSETS_REGION").getInt(null)
            val setInsets = infoClass.getMethod("setTouchableInsets", Int::class.javaPrimitiveType)
            val regionField = infoClass.getField("touchableRegion")
            setTouchableInsetsMethod = setInsets
            touchableRegionField = regionField

            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                listenerClass.classLoader,
                arrayOf(listenerClass)
            ) { _, method, args ->
                if (method.name == "onComputeInternalInsets" && args != null && args.isNotEmpty()) {
                    val info = args[0] ?: return@newProxyInstance null
                    runCatching {
                        setInsets.invoke(info, touchableInsetsRegion)
                        val region = regionField.get(info) as? android.graphics.Region
                        val target: View = if (isExpanded || morphProgress > 0.20f) cardContainer else compactColumn
                        if (target.width > 0 && target.height > 0) {
                            val pad = dp(4)
                            touchableRect.set(
                                (target.left - pad).coerceAtLeast(0),
                                (target.top - pad).coerceAtLeast(0),
                                (target.right + pad).coerceAtMost(width),
                                (target.bottom + pad).coerceAtMost(height)
                            )
                            region?.set(touchableRect)
                        } else {
                            region?.setEmpty()
                        }
                    }
                }
                null
            }

            val addMethod = vto.javaClass.getMethod("addOnComputeInternalInsetsListener", listenerClass)
            addMethod.invoke(vto, proxy)
            internalInsetsListenerProxy = proxy
            true
        }.getOrDefault(false)
        useStableOverlayBounds = attached
    }

    private fun detachInternalInsetsListener() {
        val proxy = internalInsetsListenerProxy ?: return
        internalInsetsListenerProxy = null
        runCatching {
            val vto = viewTreeObserver
            if (vto.isAlive) {
                val listenerClass = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
                val removeMethod = vto.javaClass.getMethod("removeOnComputeInternalInsetsListener", listenerClass)
                removeMethod.invoke(vto, proxy)
            }
        }
        setTouchableInsetsMethod = null
        touchableRegionField = null
    }

    private fun resetChildTransforms() {
        val all = listOf(mediaPill, ringPill, notifPill, alarmPill, bottomControlsRow)
        all.forEach { v ->
            v.animate().cancel()
            v.alpha = 1f
            v.translationX = 0f
            v.translationY = 0f
            v.scaleX = 1f
            v.scaleY = 1f
        }
    }

    private fun resetCompactTransforms() {
        compactColumn.animate().cancel()
        compactColumn.alpha = 1f
        compactColumn.translationX = 0f
        compactColumn.translationY = 0f
        compactColumn.scaleX = 1f
        compactColumn.scaleY = 1f
        compactCascadeItems().forEach { v ->
            v.animate().cancel()
            v.alpha = 1f
            v.translationX = 0f
            v.translationY = 0f
            v.scaleX = 1f
            v.scaleY = 1f
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Drives compact column, expanded glass card, 4 pills, and bottom controls from a single
     * spring progress value (0f = compact, 1f = expanded) using clean edge-anchored scale + fade
     * with NO moving clipPath slicing children in half and NO translucent double-outline ghosting.
     */
    private fun applyMorphFrame(rawP: Float) {
        val p = rawP.coerceIn(0f, 1f)
        val dir = if (config.side == PanelSide.RIGHT) 1f else -1f
        val style = config.expandStyle

        // 1. Compact column glides gently inward and fades out crisply (0.00 -> 0.20)
        val compactEnd = when (style) {
            ExpandAnimationStyle.SLIDE -> 0.24f
            ExpandAnimationStyle.CURTAIN -> 0.18f
            else -> 0.20f
        }
        val compactAlpha = 1f - smoothstep(0f, compactEnd, p)
        if (compactAlpha > 0.005f) {
            if (compactColumn.visibility != View.VISIBLE) compactColumn.visibility = View.VISIBLE
            compactColumn.pivotX = if (config.side == PanelSide.RIGHT) compactColumn.width.toFloat() else 0f
            compactColumn.pivotY = compactColumn.height * 0.5f
            compactColumn.alpha = compactAlpha
            val compactT = (p / compactEnd).coerceIn(0f, 1f)
            when (style) {
                ExpandAnimationStyle.CURTAIN -> {
                    compactColumn.scaleX = 1f - 0.06f * compactT
                    compactColumn.scaleY = 1f - 0.34f * compactT
                    compactColumn.translationX = 0f
                }
                ExpandAnimationStyle.SLIDE -> {
                    compactColumn.scaleX = 1f - 0.05f * compactT
                    compactColumn.scaleY = 1f - 0.02f * compactT
                    compactColumn.translationX = dir * dp(18) * compactT
                }
                ExpandAnimationStyle.POP -> {
                    compactColumn.scaleX = 1f - 0.22f * compactT
                    compactColumn.scaleY = 1f - 0.16f * compactT
                    compactColumn.translationX = -dir * dp(4) * compactT
                }
                else -> {
                    compactColumn.scaleX = 1f - 0.10f * compactT
                    compactColumn.scaleY = 1f - 0.05f * compactT
                    compactColumn.translationX = -dir * dp(6) * compactT
                }
            }
        } else {
            compactColumn.alpha = 0f
            if (compactColumn.visibility == View.VISIBLE) compactColumn.visibility = View.INVISIBLE
        }

        // 2. Expanded glass card blooms in with pills already visible inside (>= 0.68 alpha),
        //    so a hollow empty dark rectangle can NEVER appear.
        val cardAlpha = smoothstep(0.12f, 0.32f, rawP)
        val cardT = smoothstep(0.06f, 1.0f, p)
        if (cardAlpha > 0.005f) {
            if (cardContainer.visibility != View.VISIBLE) cardContainer.visibility = View.VISIBLE
            cardContainer.morphFraction = 1f
            cardContainer.pivotX = if (config.side == PanelSide.RIGHT) cardContainer.width.toFloat() else 0f
            cardContainer.pivotY = cardContainer.height * 0.5f
            cardContainer.alpha = cardAlpha
            // Keep peak overshoot subtle so card borders stay inside the 6dp window padding
            val overshoot = (rawP - 1f).coerceIn(0f, 0.08f)
            when (style) {
                ExpandAnimationStyle.MORPH -> {
                    cardContainer.scaleX = 0.64f + 0.36f * cardT + overshoot * 0.20f
                    cardContainer.scaleY = 0.94f + 0.06f * cardT + overshoot * 0.12f
                    cardContainer.translationX = 0f
                }
                ExpandAnimationStyle.CASCADE -> {
                    cardContainer.scaleX = 0.78f + 0.22f * cardT + overshoot * 0.14f
                    cardContainer.scaleY = 0.95f + 0.05f * cardT + overshoot * 0.10f
                    cardContainer.translationX = 0f
                }
                ExpandAnimationStyle.POP -> {
                    cardContainer.scaleX = 0.50f + 0.50f * cardT + overshoot * 0.24f
                    cardContainer.scaleY = 0.74f + 0.26f * cardT + overshoot * 0.20f
                    cardContainer.translationX = 0f
                }
                ExpandAnimationStyle.CURTAIN -> {
                    cardContainer.scaleX = 0.80f + 0.20f * cardT + overshoot * 0.10f
                    cardContainer.scaleY = 0.40f + 0.60f * cardT + overshoot * 0.16f
                    cardContainer.translationX = 0f
                }
                ExpandAnimationStyle.SLIDE -> {
                    cardContainer.scaleX = 0.92f + 0.08f * cardT
                    cardContainer.scaleY = 0.98f + 0.02f * cardT
                    cardContainer.translationX = dir * dp(18) * (1f - cardT)
                }
            }
        } else {
            cardContainer.alpha = 0f
            if (cardContainer.visibility == View.VISIBLE) cardContainer.visibility = View.INVISIBLE
        }

        // 3. Style-matched pill choreography inside the intact scaling card.
        //    Base alpha >= 0.68 guarantees the card never looks hollow on early frames.
        val orderedPills = if (config.side == PanelSide.RIGHT) {
            listOf(alarmPill, notifPill, ringPill, mediaPill)
        } else {
            listOf(mediaPill, ringPill, notifPill, alarmPill)
        }
        orderedPills.forEachIndexed { i, pill ->
            when (style) {
                ExpandAnimationStyle.CASCADE -> {
                    val start = 0.08f + i * 0.09f
                    val end = (start + 0.36f).coerceAtMost(1f)
                    val lp = smoothstep(start, end, p)
                    pill.alpha = 0.68f + 0.32f * lp
                    pill.translationX = dir * dp(18) * (1f - lp)
                    pill.translationY = dp(6) * (1f - lp)
                    pill.scaleX = 0.90f + 0.10f * lp
                    pill.scaleY = 0.88f + 0.12f * lp
                }
                ExpandAnimationStyle.POP -> {
                    val start = 0.06f + i * 0.045f
                    val end = (start + 0.32f).coerceAtMost(1f)
                    val lp = smoothstep(start, end, p)
                    val sign = if (i % 2 == 0) 1f else -1f
                    pill.alpha = 0.72f + 0.28f * lp
                    pill.translationX = dir * dp(5) * (1f - lp)
                    pill.translationY = sign * dp(8) * (1f - lp)
                    pill.scaleX = 0.86f + 0.14f * lp
                    pill.scaleY = 0.86f + 0.14f * lp
                }
                ExpandAnimationStyle.CURTAIN -> {
                    val start = 0.08f + i * 0.025f
                    val end = (start + 0.38f).coerceAtMost(1f)
                    val lp = smoothstep(start, end, p)
                    pill.alpha = 0.72f + 0.28f * lp
                    pill.translationX = 0f
                    pill.translationY = dp(10) * (1f - lp)
                    pill.scaleX = 0.94f + 0.06f * lp
                    pill.scaleY = 0.76f + 0.24f * lp
                }
                ExpandAnimationStyle.SLIDE -> {
                    val start = 0.06f + i * 0.02f
                    val end = (start + 0.30f).coerceAtMost(1f)
                    val lp = smoothstep(start, end, p)
                    pill.alpha = 0.78f + 0.22f * lp
                    pill.translationX = dir * dp(8) * (1f - lp)
                    pill.translationY = 0f
                    pill.scaleX = 0.97f + 0.03f * lp
                    pill.scaleY = 0.98f + 0.02f * lp
                }
                ExpandAnimationStyle.MORPH -> {
                    val start = 0.10f + i * 0.03f
                    val end = (start + 0.32f).coerceAtMost(1f)
                    val lp = smoothstep(start, end, p)
                    pill.alpha = 0.68f + 0.32f * lp
                    pill.translationX = dir * dp(6) * (1f - lp)
                    pill.translationY = 0f
                    pill.scaleX = 0.95f + 0.05f * lp
                    pill.scaleY = 0.95f + 0.05f * lp
                }
            }
        }

        // 4. Bottom controls glide in softly in lockstep (no hollow gap)
        val ctrlP = smoothstep(0.12f, 0.56f, p)
        bottomControlsRow.alpha = 0.68f + 0.32f * ctrlP
        bottomControlsRow.translationY = dp(if (style == ExpandAnimationStyle.CASCADE) 9 else 4) * (1f - ctrlP)
        bottomControlsRow.scaleX = 0.94f + 0.06f * ctrlP
        bottomControlsRow.scaleY = 0.94f + 0.06f * ctrlP
    }

    private fun setMorphLayers(enabled: Boolean) {
        // Deliberately avoid toggling LAYER_TYPE_HARDWARE on WindowManager-resized views:
        // Samsung One UI 9 composites stale/washed-out GPU textures when a WRAP_CONTENT
        // overlay transitions GONE -> INVISIBLE -> VISIBLE mid-frame.
        if (!enabled) {
            if (compactColumn.layerType != View.LAYER_TYPE_NONE) compactColumn.setLayerType(View.LAYER_TYPE_NONE, null)
            if (cardContainer.layerType != View.LAYER_TYPE_NONE) cardContainer.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    private fun onMorphSettled() {
        setMorphLayers(false)
        val hiddenVis = if (useStableOverlayBounds) View.INVISIBLE else View.GONE
        if (isExpanded) {
            morphProgress = 1f
            compactColumn.visibility = hiddenVis
            resetCompactTransforms()
            if (useStableOverlayBounds) compactColumn.alpha = 0f
            cardContainer.visibility = View.VISIBLE
            cardContainer.alpha = 1f
            cardContainer.translationX = 0f
            cardContainer.scaleX = 1f
            cardContainer.scaleY = 1f
            cardContainer.morphFraction = 1f
            resetChildTransforms()
        } else {
            morphProgress = 0f
            cardContainer.visibility = hiddenVis
            cardContainer.alpha = if (useStableOverlayBounds) 0f else 1f
            cardContainer.translationX = 0f
            cardContainer.scaleX = 1f
            cardContainer.scaleY = 1f
            cardContainer.morphFraction = 1f
            resetChildTransforms()
            compactColumn.visibility = View.VISIBLE
            resetCompactTransforms()
        }
        if (useStableOverlayBounds) {
            postInvalidateOnAnimation()
        }
    }

    private fun updateModeVisibility(animate: Boolean) {
        val gen = ++transitionGeneration
        cancelChildAnimations()

        cardContainer.anchorRight = (config.side == PanelSide.RIGHT)

        if (!animate) {
            morphSpring.cancel()
            morphProgress = if (isExpanded) 1f else 0f
            onMorphSettled()
            return
        }

        // Always keep cardContainer at full un-sliced shape during scale+fade morph
        cardContainer.morphFraction = 1f
        if (compactColumn.visibility == View.GONE) compactColumn.visibility = View.INVISIBLE
        if (cardContainer.visibility == View.GONE) cardContainer.visibility = View.INVISIBLE

        val startMorph = {
            if (gen == transitionGeneration) {
                if (!morphSpring.isRunning) {
                    morphProgress = if (isExpanded) 0f else 1f
                    applyMorphFrame(morphProgress)
                }

                // Tune spring feel per selected expand/collapse animation style
                morphSpring.spring?.apply {
                    when (config.expandStyle) {
                        ExpandAnimationStyle.MORPH -> {
                            stiffness = if (isExpanded) 320f else 380f
                            dampingRatio = if (isExpanded) 0.82f else 0.88f
                        }
                        ExpandAnimationStyle.CASCADE -> {
                            stiffness = if (isExpanded) 290f else 360f
                            dampingRatio = if (isExpanded) 0.80f else 0.86f
                        }
                        ExpandAnimationStyle.POP -> {
                            stiffness = if (isExpanded) 390f else 420f
                            dampingRatio = if (isExpanded) 0.62f else 0.78f
                        }
                        ExpandAnimationStyle.CURTAIN -> {
                            stiffness = if (isExpanded) 310f else 390f
                            dampingRatio = if (isExpanded) 0.84f else 0.90f
                        }
                        ExpandAnimationStyle.SLIDE -> {
                            stiffness = if (isExpanded) 440f else 460f
                            dampingRatio = if (isExpanded) 0.92f else 0.94f
                        }
                    }
                }
                morphSpring.animateToFinalPosition(if (isExpanded) 1f else 0f)

                // Subtle liquid meniscus ripple synced to the morph
                if (isExpanded) {
                    val orderedPills = if (config.side == PanelSide.RIGHT) {
                        listOf(alarmPill, notifPill, ringPill, mediaPill)
                    } else {
                        listOf(mediaPill, ringPill, notifPill, alarmPill)
                    }
                    orderedPills.forEachIndexed { i, pill ->
                        postTransition(110L + i * 26L, gen) {
                            if (isExpanded) pill.playLiquidRipple()
                        }
                    }
                } else {
                    postTransition(160L, gen) {
                        if (!isExpanded) compactPill.playLiquidRipple()
                    }
                }
            }
        }

        // Wait until cardContainer is actually laid out at full expanded size (so WindowManager's
        // BLASTBufferQueue relayout and pivotX/pivotY are settled) BEFORE starting morphSpring.
        val needsLayout = isExpanded && !morphSpring.isRunning &&
            (cardContainer.width <= 0 || cardContainer.height <= 0)
        if (needsLayout) {
            var started = false
            val listener = object : OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View,
                    left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
                ) {
                    if (started) return
                    if (right - left > 0 && bottom - top > 0) {
                        started = true
                        cardContainer.removeOnLayoutChangeListener(this)
                        startMorph()
                    }
                }
            }
            cardContainer.addOnLayoutChangeListener(listener)
            postTransition(48L, gen) {
                if (!started) {
                    started = true
                    cardContainer.removeOnLayoutChangeListener(listener)
                    startMorph()
                }
            }
        } else {
            startMorph()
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
        cancelDismissFallback()
        val items = compactCascadeItems()
        val itemNeedsRestore = items.any { it.alpha < 0.98f || it.translationX != 0f || it.scaleX < 0.98f }
        val cardNeedsRestore = isExpanded && (
            cardContainer.alpha < 0.98f || cardContainer.translationX != 0f || cardContainer.scaleX < 0.98f
        )
        if (isAnimatingOut || alpha < 0.98f || translationX != 0f || scaleX < 0.98f || itemNeedsRestore || cardNeedsRestore) {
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
            if (isExpanded) {
                cardContainer.animate().cancel()
                cardContainer.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(170L)
                    .setInterpolator(morphExpandInterpolator)
                    .start()
                resetChildTransforms()
            } else {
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
        }
        scheduleDismiss()
    }

    fun animateIn() {
        cancelDismiss()
        cancelDismissFallback()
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
            translationX = 0f
            scaleX = 0.88f
            scaleY = 0.93f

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
        cancelDismissFallback()
        isAnimatingOut = true
        animate().cancel()
        slideSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
        updateEdgePivot()

        var finished = false
        val finishOnce = {
            if (!finished) {
                finished = true
                cancelDismissFallback()
                isAnimatingOut = false
                onDone?.invoke()
            }
        }
        // Hard safety net: guarantee dismissal completes even if ViewPropertyAnimator drops withEndAction
        val fallback = Runnable { finishOnce() }
        dismissFallbackRunnable = fallback
        handler.postDelayed(fallback, 420L)

        val direction = if (config.side == PanelSide.RIGHT) 1f else -1f

        if (!isExpanded) {
            val items = compactCascadeItems()
            items.forEachIndexed { i, item ->
                item.animate().cancel()
                val anim = item.animate()
                    .alpha(0f)
                    .translationX(direction * dp(44))
                    .scaleX(0.90f)
                    .scaleY(0.94f)
                    .setStartDelay(i * 34L)
                    .setDuration(200L)
                    .setInterpolator(dismissInterpolator)
                if (i == items.lastIndex) {
                    anim.withEndAction { finishOnce() }
                }
                anim.start()
            }
        } else {
            // Keep translationX at 0f: pivotX is already anchored at the screen edge,
            // so translating outward pushes the card past WindowManager bounds and slices it.
            animate()
                .alpha(0f)
                .translationX(0f)
                .scaleX(0.86f)
                .scaleY(0.92f)
                .setDuration(210L)
                .setInterpolator(dismissInterpolator)
                .withEndAction { finishOnce() }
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
        private val moonCutoutPath = Path()
        private val shaderMatrix = android.graphics.Matrix()
        private var fillShader: LinearGradient? = null
        private var rimShader: LinearGradient? = null
        private var lastOpacityForShader: Int = -1

        init {
            isClickable = true
            isFocusable = true
        }

        private fun ensureShaders() {
            if (fillShader == null || lastOpacityForShader != opacityPercent) {
                lastOpacityForShader = opacityPercent
                val alpha = (opacityPercent * 1.9f).toInt().coerceIn(85, 220)
                fillShader = LinearGradient(
                    0f, 0f, 0f, 1f,
                    intArrayOf(
                        Color.argb((alpha * 0.65f).toInt(), 90, 90, 96),
                        Color.argb((alpha * 0.85f).toInt(), 28, 28, 32),
                        Color.argb(alpha, 10, 10, 12)
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            if (rimShader == null) {
                rimShader = LinearGradient(
                    0f, 0f, 1f, 1f,
                    intArrayOf(
                        Color.argb(230, 255, 255, 255),
                        Color.argb(110, 255, 255, 255),
                        Color.argb(65, 255, 255, 255),
                        Color.argb(175, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.35f, 0.68f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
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

            ensureShaders()
            if (active && icon == Icon.MOON) {
                fillPaint.shader = null
                fillPaint.color = Color.argb(245, 250, 250, 255)
            } else {
                shaderMatrix.setScale(1f, rect.height().coerceAtLeast(1f))
                shaderMatrix.postTranslate(0f, rect.top)
                fillShader?.setLocalMatrix(shaderMatrix)
                fillPaint.shader = fillShader
            }
            canvas.drawRoundRect(rect, corner, corner, fillPaint)

            shaderMatrix.setScale(rect.width().coerceAtLeast(1f), rect.height().coerceAtLeast(1f))
            shaderMatrix.postTranslate(rect.left, rect.top)
            rimShader?.setLocalMatrix(shaderMatrix)
            rimPaint.shader = rimShader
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
                    path.fillType = Path.FillType.WINDING
                    path.addCircle(cx, cy, outerR, Path.Direction.CW)
                    moonCutoutPath.reset()
                    moonCutoutPath.addCircle(cx + 3.4f * d, cy - 2.3f * d, innerR, Path.Direction.CW)
                    path.op(moonCutoutPath, Path.Op.DIFFERENCE)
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
        private val shaderMatrix = android.graphics.Matrix()
        private var fillShader: LinearGradient? = null
        private var rimShader: LinearGradient? = null
        private var lastOpacityForShader: Int = -1

        init {
            setWillNotDraw(false)
        }

        private fun ensureShaders() {
            if (fillShader == null || lastOpacityForShader != opacityPercent) {
                lastOpacityForShader = opacityPercent
                val alpha = (opacityPercent * 1.95f).toInt().coerceIn(85, 225)
                fillShader = LinearGradient(
                    0f, 0f, 0f, 1f,
                    intArrayOf(
                        Color.argb((alpha * 0.62f).toInt(), 92, 92, 98),
                        Color.argb((alpha * 0.72f).toInt(), 38, 38, 42),
                        Color.argb(alpha, 10, 10, 12)
                    ),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP
                )
                fillPaint.shader = fillShader
            }
            if (rimShader == null) {
                rimShader = LinearGradient(
                    0f, 0f, 1f, 1f,
                    intArrayOf(
                        Color.argb(235, 255, 255, 255),
                        Color.argb(120, 255, 255, 255),
                        Color.argb(72, 255, 255, 255),
                        Color.argb(185, 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.32f, 0.68f, 1f),
                    Shader.TileMode.CLAMP
                )
                rimPaint.shader = rimShader
            }
        }

        private fun updateCardGeometry() {
            val d = resources.displayMetrics.density
            val inset = rimPaint.strokeWidth / 2f + 1f
            val fullW = (width - inset * 2f).coerceAtLeast(1f)
            val fullH = (height - inset * 2f).coerceAtLeast(1f)
            val startW = (if (morphFromWidthPx > 0f) morphFromWidthPx else 58f * d)
                .coerceIn(48f * d, fullW)
            val curW = startW + (fullW - startW) * morphFraction
            val curH = fullH * (0.94f + 0.06f * morphFraction)
            val top = inset + (fullH - curH) * 0.5f
            val bottom = top + curH
            val left = if (anchorRight) width - inset - curW else inset
            val right = if (anchorRight) width - inset else inset + curW

            rect.set(left, top, right, bottom)
            cornerPx = (30f * d + 4f * d * morphFraction).coerceAtMost(minOf(curW, curH) * 0.5f)
        }

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            updateCardGeometry()
            ensureShaders()
            shaderMatrix.setScale(1f, rect.height().coerceAtLeast(1f))
            shaderMatrix.postTranslate(0f, rect.top)
            fillShader?.setLocalMatrix(shaderMatrix)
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
            ensureShaders()
            shaderMatrix.setScale(rect.width().coerceAtLeast(1f), rect.height().coerceAtLeast(1f))
            shaderMatrix.postTranslate(rect.left, rect.top)
            rimShader?.setLocalMatrix(shaderMatrix)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, rimPaint)
        }
    }
}
