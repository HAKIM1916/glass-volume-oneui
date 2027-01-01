package dev.hakim.glassvolume.xposed

import android.app.Dialog
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.util.Collections
import java.util.WeakHashMap
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.hakim.glassvolume.config.PanelSide
import dev.hakim.glassvolume.config.VolumeConfig
import dev.hakim.glassvolume.ui.AppVolumeItem
import dev.hakim.glassvolume.ui.GlassVolumePanelView

class VolumeHookEntry : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "GlassVolumeOneUI"
        private const val SYSUI_PKG = "com.android.systemui"
        private const val SELF_PKG = "dev.hakim.glassvolume"
        private const val OUR_WINDOW_TITLE = "GlassVolumeOverlay"

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"

        // Samsung One UI 8/9 uses VolumePanelWindow, VolumePanelExpandWindow, VolumeDialog, etc.
        private val VOLUME_WINDOW_TITLES = setOf(
            "VolumePanelWindow",
            "VolumePanelExpandWindow",
            "VolumeDialog",
            "VolumeDialogImpl",
            "SecVolumePanel",
            "SecVolumeDialog"
        )

        private val VOLUME_DIALOG_CANDIDATES = listOf(
            "com.android.systemui.volume.view.standard.VolumePanelWindow",
            "com.android.systemui.volume.VolumeDialogImpl",
            "com.android.systemui.volume.SamsungVolumeDialogImpl"
        )

        // WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY (hidden constant)
        private const val TYPE_VOLUME_OVERLAY = 2020

        private val systemUiHooked = java.util.concurrent.atomic.AtomicBoolean(false)
        private val selfHooked = java.util.concurrent.atomic.AtomicBoolean(false)

        private val VOLUME_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.volume.VolumeDialogControllerImpl\$VC"
        )
        private val VOLUME_CONTROLLER_IMPL_CLASSES = listOf(
            "com.android.systemui.volume.VolumeDialogControllerImpl"
        )
    }

    private var activePanelView: GlassVolumePanelView? = null
    private var windowManager: WindowManager? = null
    private var prefsCache: XSharedPreferences? = null
    private var volumeReceiverRegistered = false
    private var lastUserSliderWriteMs = 0L
    private val hookedControllerClasses = mutableSetOf<String>()
    private val suppressedVolumeViews: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap())
    private var lastSuppressLogMs = 0L
    private var lastLayoutKey: String? = null

    @Volatile
    private var lastActiveStream: Int = AudioManager.STREAM_MUSIC

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var qsExpandedFlag: Boolean = false

    @Volatile
    private var npvcRef: java.lang.ref.WeakReference<Any>? = null

    @Volatile
    private var qsControllerRef: java.lang.ref.WeakReference<Any>? = null

    private val visibleControlCenterViews: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap())

    // IMPORTANT: Must NOT instantiate Handler(Looper.getMainLooper()) in constructor!
    // Vector/LSPosed instantiates modules during Zygote.forkCommon() when main Looper is null.

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            SELF_PKG -> {
                if (selfHooked.compareAndSet(false, true)) {
                    XposedBridge.log("$TAG: handleLoadPackage -> ${lpparam.packageName} (process=${lpparam.processName})")
                    hookSelfStatus(lpparam)
                }
            }
            SYSUI_PKG -> {
                if (lpparam.processName == SYSUI_PKG && systemUiHooked.compareAndSet(false, true)) {
                    XposedBridge.log("$TAG: handleLoadPackage -> ${lpparam.packageName} (process=${lpparam.processName})")
                    hookSystemUi(lpparam)
                }
            }
        }
    }

    private fun hookSelfStatus(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                "$SELF_PKG.MainActivity",
                lpparam.classLoader,
                "isModuleActive",
                XC_MethodReplacement.returnConstant(true)
            )
            XposedBridge.log("$TAG: Self status hook active")
        }.onFailure {
            XposedBridge.log("$TAG: failed to hook self status: ${it.message}")
        }
    }

    private fun isSuppressedVolumeView(view: View): Boolean {
        synchronized(suppressedVolumeViews) {
            return suppressedVolumeViews.contains(view)
        }
    }

    private fun isStockVolumeWindow(
        view: View?,
        title: String?,
        type: Int,
        className: String?
    ): Boolean {
        if (view != null && (view === activePanelView || view is GlassVolumePanelView)) return false
        if (title == OUR_WINDOW_TITLE) return false
        if (className != null && className.startsWith("$SELF_PKG.")) return false

        if (view != null && isSuppressedVolumeView(view)) return true
        if (type == TYPE_VOLUME_OVERLAY) return true

        if (!title.isNullOrEmpty()) {
            if (title in VOLUME_WINDOW_TITLES) return true
            if (title.contains("VolumePanel", ignoreCase = true) ||
                title.contains("VolumeDialog", ignoreCase = true) ||
                title.contains("SecVolume", ignoreCase = true) ||
                title.contains("SamsungVolume", ignoreCase = true) ||
                title.contains("VolumeBar", ignoreCase = true)
            ) return true
        }

        if (!className.isNullOrEmpty()) {
            if (className.contains("VolumePanel", ignoreCase = true) ||
                className.contains("VolumeDialog", ignoreCase = true) ||
                className.contains("SecVolume", ignoreCase = true) ||
                className.contains("SamsungVolume", ignoreCase = true)
            ) return true
        }
        return false
    }

    private fun suppressStockVolumeView(view: View?, attrs: WindowManager.LayoutParams?) {
        if (view != null) {
            synchronized(suppressedVolumeViews) {
                suppressedVolumeViews.add(view)
            }
            view.visibility = View.GONE
            view.alpha = 0f
        }
        if (attrs != null) {
            attrs.alpha = 0f
            attrs.width = 0
            attrs.height = 0
            attrs.blurBehindRadius = 0
            attrs.windowAnimations = 0
            attrs.flags = (attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
    }

    private fun logSuppressedThrottled(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastSuppressLogMs > 1200L) {
            lastSuppressLogMs = now
            XposedBridge.log("$TAG: $message")
        }
    }

    private fun hookSystemUi(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (CrashGuard.isTripped()) {
            XposedBridge.log("$TAG: CrashGuard tripped (${CrashGuard.getCrashCount()} faults). Keeping stock Samsung volume panel.")
            return
        }

        val attached = mutableListOf<String>()

        // Strategy 1: Hook Dialog.show() and intercept Samsung's VolumePanelWindow / VolumePanelExpandWindow
        // (matched by TYPE_VOLUME_OVERLAY, window title, or dialog class name).
        runCatching {
            XposedHelpers.findAndHookMethod(
                Dialog::class.java,
                "show",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val dialog = param.thisObject as? Dialog ?: return
                        val window = dialog.window ?: return
                        val attrs = window.attributes
                        val title = attrs?.title?.toString()
                        val type = attrs?.type ?: 0
                        val decor = window.peekDecorView()
                        if (!isStockVolumeWindow(decor, title, type, dialog.javaClass.name)) {
                            return
                        }

                        val config = readLiveConfig()
                        if (!config.enabled || CrashGuard.isTripped()) return

                        logSuppressedThrottled("Intercepted Samsung dialog title='$title' type=$type cls=${dialog.javaClass.name}")
                        runCatching {
                            val shown = showGlassPanel(dialog.context, config, activeStream = lastActiveStream)
                            if (shown) {
                                suppressStockVolumeView(decor, attrs)
                                param.result = null
                            }
                        }.onFailure { err ->
                            CrashGuard.recordCrash()
                            XposedBridge.log("$TAG: Dialog intercept fault: ${err.message}")
                            XposedBridge.log(err)
                        }
                    }
                }
            )
            attached.add("Dialog.show(VolumePanelWindow)")
        }.onFailure {
            XposedBridge.log("$TAG: Dialog.show hook failed: ${it.message}")
        }

        // Strategy 2: Hook WindowManagerGlobal.addView() for One UI builds that attach
        // VolumePanelWindow directly without Dialog.show() or with alternate titles.
        runCatching {
            val wmgClass = XposedHelpers.findClass("android.view.WindowManagerGlobal", lpparam.classLoader)
            XposedBridge.hookAllMethods(wmgClass, "addView", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.args.getOrNull(0) as? View ?: return
                    val attrs = param.args.getOrNull(1) as? WindowManager.LayoutParams ?: return
                    val title = attrs.title?.toString()
                    updateControlCenterWindowState(view, title, attrs, removed = false)
                    if (!isStockVolumeWindow(view, title, attrs.type, view.javaClass.name)) {
                        return
                    }

                    val config = readLiveConfig()
                    if (!config.enabled || CrashGuard.isTripped()) return

                    logSuppressedThrottled("Intercepted WMG.addView title='$title' type=${attrs.type} cls=${view.javaClass.name}")
                    runCatching {
                        val shown = showGlassPanel(view.context, config, activeStream = lastActiveStream)
                        if (shown) {
                            // Keep view attached at 0x0 / alpha=0f / NOT_TOUCHABLE so later removeView never throws
                            // and SurfaceFlinger never composites a single pixel of Samsung's stock panel.
                            suppressStockVolumeView(view, attrs)
                        }
                    }.onFailure { err ->
                        CrashGuard.recordCrash()
                        XposedBridge.log("$TAG: addView intercept fault: ${err.message}")
                        XposedBridge.log(err)
                    }
                }
            })
            attached.add("WindowManagerGlobal.addView")

            // Strategy 2b: Hook WindowManagerGlobal.updateViewLayout() so a reused Samsung
            // VolumePanelWindow can never restore its visibility, size, alpha, or touch flags on top.
            XposedBridge.hookAllMethods(wmgClass, "updateViewLayout", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.args.getOrNull(0) as? View ?: return
                    val attrs = param.args.getOrNull(1) as? WindowManager.LayoutParams ?: return
                    val title = attrs.title?.toString()
                    updateControlCenterWindowState(view, title, attrs, removed = false)
                    if (!isStockVolumeWindow(view, title, attrs.type, view.javaClass.name)) {
                        return
                    }

                    val config = readLiveConfig()
                    if (!config.enabled || CrashGuard.isTripped()) return

                    val wasVisibleAttempt = attrs.alpha > 0f && attrs.width != 0 && attrs.height != 0
                    suppressStockVolumeView(view, attrs)
                    if (wasVisibleAttempt) {
                        logSuppressedThrottled("Suppressed WMG.updateViewLayout title='$title' type=${attrs.type}")
                    }
                }
            })
            attached.add("WindowManagerGlobal.updateViewLayout")

            XposedBridge.hookAllMethods(wmgClass, "removeView", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.args.getOrNull(0) as? View ?: return
                    updateControlCenterWindowState(view, null, null, removed = true)
                }
            })
            XposedBridge.hookAllMethods(wmgClass, "removeViewImmediate", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val view = param.args.getOrNull(0) as? View ?: return
                    updateControlCenterWindowState(view, null, null, removed = true)
                }
            })
            hookControlCenterState(lpparam, attached)
        }.onFailure {
            XposedBridge.log("$TAG: WindowManagerGlobal hooks failed: ${it.message}")
        }

        // Strategy 3: Classic VolumeDialogImpl.showH fallback
        for (className in VOLUME_DIALOG_CANDIDATES) {
            val clazz = runCatching {
                XposedHelpers.findClass(className, lpparam.classLoader)
            }.getOrNull() ?: continue

            val showHooks = runCatching {
                XposedBridge.hookAllMethods(clazz, "showH", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val config = readLiveConfig()
                        if (!config.enabled || CrashGuard.isTripped()) return

                        runCatching {
                            val context = extractContext(param.thisObject) ?: return
                            showGlassPanel(context, config, activeStream = lastActiveStream)
                            param.result = null
                        }.onFailure { err ->
                            CrashGuard.recordCrash()
                            XposedBridge.log("$TAG: showH fault: ${err.message}")
                        }
                    }
                })
            }.getOrNull()

            if (!showHooks.isNullOrEmpty()) {
                attached.add("$className.showH")
            }
        }

        // Strategy 4: Hook IVolumeController.volumeChanged(streamType, flags) via
        // AudioManager.setVolumeController() AND VolumeDialogControllerImpl directly.
        // Unlike VOLUME_CHANGED_ACTION, AudioService ALWAYS fires volumeChanged with FLAG_SHOW_UI
        // on hardware key presses even when volume is ALREADY at 0 or max!
        runCatching {
            XposedBridge.hookAllMethods(AudioManager::class.java, "setVolumeController", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val controller = param.args.getOrNull(0) ?: return
                    val am = param.thisObject as? AudioManager
                    if (am != null) {
                        runCatching {
                            val ctx = XposedHelpers.getObjectField(am, "mApplicationContext") as? Context
                                ?: XposedHelpers.getObjectField(am, "mOriginalContext") as? Context
                            if (ctx != null) appContextRef = ctx.applicationContext ?: ctx
                        }
                    }
                    hookVolumeControllerClass(controller.javaClass, "volumeChanged", attached)
                }
            })
            attached.add("AudioManager.setVolumeController")
        }.onFailure {
            XposedBridge.log("$TAG: AudioManager.setVolumeController hook failed: ${it.message}")
        }

        for (vcClassName in VOLUME_CONTROLLER_CLASSES) {
            val clazz = runCatching {
                XposedHelpers.findClass(vcClassName, lpparam.classLoader)
            }.getOrNull() ?: continue
            hookVolumeControllerClass(clazz, "volumeChanged", attached)
        }

        for (implClassName in VOLUME_CONTROLLER_IMPL_CLASSES) {
            val clazz = runCatching {
                XposedHelpers.findClass(implClassName, lpparam.classLoader)
            }.getOrNull() ?: continue
            hookVolumeControllerClass(clazz, "onVolumeChangedW", attached)
        }

        XposedBridge.log("$TAG: SystemUI hooks attached -> $attached")
    }

    private fun hookVolumeControllerClass(
        clazz: Class<*>,
        methodName: String,
        attached: MutableList<String>? = null
    ) {
        val key = "${clazz.name}#$methodName"
        synchronized(hookedControllerClasses) {
            if (!hookedControllerClasses.add(key)) return
        }
        runCatching {
            val hooks = XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val rawStream = param.args.getOrNull(0) as? Int ?: return
                    val flags = param.args.getOrNull(1) as? Int ?: return
                    if ((flags and AudioManager.FLAG_SHOW_UI) == 0) return
                    if (CrashGuard.isTripped()) return

                    val config = readLiveConfig()
                    if (!config.enabled) return

                    val panel = activePanelView
                    val recentlyDragged = (System.currentTimeMillis() - lastUserSliderWriteMs) < 350L
                    if (panel != null && (panel.isUserInteracting() || recentlyDragged)) return

                    val stream = normalizeStreamType(rawStream) ?: lastActiveStream
                    lastActiveStream = stream

                    val ctx = resolveContext(param.thisObject) ?: return
                    runCatching {
                        showGlassPanel(ctx, config, activeStream = stream)
                    }.onFailure { err ->
                        CrashGuard.recordCrash()
                        XposedBridge.log("$TAG: $methodName fault: ${err.message}")
                        XposedBridge.log(err)
                    }
                }
            })
            if (!hooks.isNullOrEmpty()) {
                attached?.add(key)
                XposedBridge.log("$TAG: Hooked $key")
            }
        }.onFailure {
            synchronized(hookedControllerClasses) { hookedControllerClasses.remove(key) }
            XposedBridge.log("$TAG: Failed to hook $key: ${it.message}")
        }
    }

    private fun normalizeStreamType(rawStream: Int): Int? = when (rawStream) {
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_RING,
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_ALARM -> rawStream
        AudioManager.STREAM_SYSTEM -> AudioManager.STREAM_RING
        else -> null
    }

    private fun resolveContext(target: Any?): Context? {
        extractContext(target)?.let { return it }
        appContextRef?.let { return it }
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val app = atClass.getMethod("currentApplication").invoke(null) as? Context
            app?.also { appContextRef = it.applicationContext ?: it }
        }.getOrNull()
    }

    private fun readLiveConfig(): VolumeConfig {
        return runCatching {
            val prefs = prefsCache ?: XSharedPreferences(SELF_PKG, VolumeConfig.PREFS_NAME).also {
                prefsCache = it
            }
            prefs.reload()
            VolumeConfig.loadFrom(prefs)
        }.getOrDefault(VolumeConfig())
    }

    private fun extractContext(target: Any?): Context? {
        target ?: return null
        return runCatching {
            XposedHelpers.getObjectField(target, "mContext") as? Context
        }.getOrNull()
            ?: runCatching {
                XposedHelpers.getObjectField(target, "context") as? Context
            }.getOrNull()
            ?: runCatching {
                val outer = XposedHelpers.getObjectField(target, "this\$0") ?: return@runCatching null
                XposedHelpers.getObjectField(outer, "mContext") as? Context
            }.getOrNull()
    }

    private fun ensureVolumeReceiver(appCtx: Context) {
        if (volumeReceiverRegistered) return
        volumeReceiverRegistered = true
        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (CrashGuard.isTripped()) return
                val config = readLiveConfig()
                if (!config.enabled) return

                when (intent.action) {
                    ACTION_VOLUME_CHANGED -> {
                        val rawStream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                        val level = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
                        val stream = normalizeStreamType(rawStream) ?: return
                        lastActiveStream = stream
                        // Ignore echo broadcasts triggered by user dragging inside our panel,
                        // and NEVER open the panel from ACTION_VOLUME_CHANGED because it lacks
                        // FLAG_SHOW_UI (fires on Control Center / Quick Panel slider & silent app changes).
                        val panel = activePanelView ?: return
                        val isVisible = panel.parent != null || panel.windowToken != null
                        if (!isVisible) return
                        val recentlyDragged = (System.currentTimeMillis() - lastUserSliderWriteMs) < 350L
                        if (panel.isUserInteracting() || recentlyDragged) return
                        if (level >= 0) {
                            val looper = Looper.getMainLooper() ?: return
                            if (Looper.myLooper() == looper) {
                                panel.updateSingleStreamLevel(stream, level, animate = true)
                            } else {
                                Handler(looper).post {
                                    panel.updateSingleStreamLevel(stream, level, animate = true)
                                }
                            }
                        }
                    }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        val audio = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        activePanelView?.setRingerMode(audio.ringerMode)
                    }
                    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        activePanelView?.setDndEnabled(
                            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                        )
                    }
                }
            }
        }
        runCatching {
            appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            XposedBridge.log("$TAG: Volume change receiver registered")
        }.onFailure { err ->
            volumeReceiverRegistered = false
            XposedBridge.log("$TAG: Failed to register volume receiver: ${err.message}")
        }
    }

    private fun updateControlCenterWindowState(
        view: View,
        title: String?,
        attrs: WindowManager.LayoutParams?,
        removed: Boolean
    ) {
        if (removed) {
            synchronized(visibleControlCenterViews) {
                visibleControlCenterViews.remove(view)
            }
            return
        }
        val effectiveTitle = title ?: (view.layoutParams as? WindowManager.LayoutParams)?.title?.toString()
        val isCc = (!effectiveTitle.isNullOrEmpty() && effectiveTitle.contains("ControlCenter", ignoreCase = true)) ||
            view.javaClass.name.contains("ControlCenter", ignoreCase = true)
        if (!isCc) return
        val visible = view.visibility == View.VISIBLE &&
            (attrs == null || (attrs.alpha > 0.05f && attrs.width != 0 && attrs.height != 0))
        synchronized(visibleControlCenterViews) {
            if (visible) visibleControlCenterViews.add(view) else visibleControlCenterViews.remove(view)
        }
    }

    private fun hookControlCenterState(
        lpparam: XC_LoadPackage.LoadPackageParam,
        attached: MutableList<String>
    ) {
        // 1. NotificationPanelViewController.setQsExpanded(boolean)
        val npvcClass = runCatching {
            XposedHelpers.findClass("com.android.systemui.shade.NotificationPanelViewController", lpparam.classLoader)
        }.getOrNull()
        if (npvcClass != null) {
            runCatching {
                XposedBridge.hookAllMethods(npvcClass, "setQsExpanded", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val expanded = param.args.getOrNull(0) as? Boolean ?: return
                        npvcRef = java.lang.ref.WeakReference(param.thisObject)
                        qsExpandedFlag = expanded
                    }
                })
                attached.add("NPVC.setQsExpanded")
            }
        }

        // 2. QuickSettingsControllerImpl / QuickSettingsController
        for (clsName in listOf(
            "com.android.systemui.shade.QuickSettingsControllerImpl",
            "com.android.systemui.qs.SecQSPanelController",
            "com.android.systemui.qs.QSImpl",
            "com.android.systemui.qs.QSFragmentLegacy"
        )) {
            val clazz = runCatching {
                XposedHelpers.findClass(clsName, lpparam.classLoader)
            }.getOrNull() ?: continue
            for (methodName in listOf("setExpanded", "setQsExpanded")) {
                val hooks = runCatching {
                    XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val expanded = param.args.getOrNull(0) as? Boolean ?: return
                            if (clsName.contains("QuickSettingsController")) {
                                qsControllerRef = java.lang.ref.WeakReference(param.thisObject)
                            }
                            qsExpandedFlag = expanded
                        }
                    })
                }.getOrNull()
                if (!hooks.isNullOrEmpty()) {
                    attached.add("${clazz.simpleName}.$methodName")
                }
            }
        }
    }

    private fun isControlCenterExpanded(): Boolean {
        // 1. Check any custom ControlCenter overlay window currently visible
        synchronized(visibleControlCenterViews) {
            val it = visibleControlCenterViews.iterator()
            while (it.hasNext()) {
                val v = it.next()
                if (v.windowToken != null && v.visibility == View.VISIBLE && v.alpha > 0.05f) {
                    return true
                }
                if (v.windowToken == null) it.remove()
            }
        }
        // 2. Prefer live field read on NotificationPanelViewController / QuickSettingsController
        npvcRef?.get()?.let { npvc ->
            val live = runCatching { XposedHelpers.getBooleanField(npvc, "mQsExpanded") }.getOrNull()
            if (live != null) {
                qsExpandedFlag = live
                return live
            }
        }
        qsControllerRef?.get()?.let { qsc ->
            val live = runCatching { XposedHelpers.getBooleanField(qsc, "mExpanded") }.getOrNull()
                ?: runCatching { XposedHelpers.callMethod(qsc, "getExpanded") as? Boolean }.getOrNull()
            if (live != null) {
                qsExpandedFlag = live
                return live
            }
        }
        return qsExpandedFlag
    }

    private fun showGlassPanel(
        context: Context,
        config: VolumeConfig,
        activeStream: Int = lastActiveStream,
        streamLevelOverride: Int? = null
    ): Boolean {
        val looper = Looper.getMainLooper() ?: return false
        if (Looper.myLooper() == looper) {
            return showGlassPanelOnMain(context, config, activeStream, streamLevelOverride)
        }
        Handler(looper).post {
            runCatching { showGlassPanelOnMain(context, config, activeStream, streamLevelOverride) }
                .onFailure { err ->
                    CrashGuard.recordCrash()
                    XposedBridge.log("$TAG: Deferred showGlassPanel fault: ${err.message}")
                    XposedBridge.log(err)
                }
        }
        return true
    }

    private fun showGlassPanelOnMain(
        context: Context,
        config: VolumeConfig,
        activeStream: Int,
        streamLevelOverride: Int?
    ): Boolean {
        // When Control Center / Quick Settings is expanded, suppress BOTH our glass panel
        // and Samsung's stock panel so hardware volume keys adjust volume cleanly without overlapping UI.
        if (isControlCenterExpanded()) {
            val panel = activePanelView
            if (panel != null && (panel.parent != null || panel.windowToken != null)) {
                removePanel()
            }
            logSuppressedThrottled("Control Center / QS expanded — skipping volume overlay")
            return true
        }

        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        ensureVolumeReceiver(appCtx)

        val wm = windowManager ?: (appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).also {
            windowManager = it
        }
        val audio = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val notifManager = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val panel = activePanelView ?: GlassVolumePanelView(appCtx).also { view ->
            activePanelView = view
            view.onStreamVolumeChange = { stream, level ->
                lastUserSliderWriteMs = System.currentTimeMillis()
                runCatching { audio.setStreamVolume(stream, level, 0) }
            }
            view.onRingerModeChange = { mode ->
                runCatching { audio.ringerMode = mode }
            }
            view.onDndToggle = {
                runCatching {
                    val filter = notifManager.currentInterruptionFilter
                    val next = if (filter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                        NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    } else {
                        NotificationManager.INTERRUPTION_FILTER_ALL
                    }
                    notifManager.setInterruptionFilter(next)
                }
            }
            view.onAppVolumeChange = { pkg, level ->
                applyPerAppVolume(audio, pkg, level)
            }
            view.onRequestDismiss = {
                removePanel()
            }
        }

        val wasHidden = panel.parent == null && panel.windowToken == null
        panel.config = config
        if (wasHidden) {
            panel.resetToCompact()
        }

        val mediaLevel = if (activeStream == AudioManager.STREAM_MUSIC && streamLevelOverride != null) {
            streamLevelOverride
        } else audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val ringLevel = if (activeStream == AudioManager.STREAM_RING && streamLevelOverride != null) {
            streamLevelOverride
        } else audio.getStreamVolume(AudioManager.STREAM_RING)
        val notifLevel = if (activeStream == AudioManager.STREAM_NOTIFICATION && streamLevelOverride != null) {
            streamLevelOverride
        } else audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
        val alarmLevel = if (activeStream == AudioManager.STREAM_ALARM && streamLevelOverride != null) {
            streamLevelOverride
        } else audio.getStreamVolume(AudioManager.STREAM_ALARM)

        val shouldAnimateLevels = !wasHidden
        panel.setStreamLevels(
            media = mediaLevel,
            mediaMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            ring = ringLevel,
            ringMax = audio.getStreamMaxVolume(AudioManager.STREAM_RING),
            notif = notifLevel,
            notifMax = audio.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION),
            alarm = alarmLevel,
            alarmMax = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            animate = shouldAnimateLevels
        )
        panel.setActiveStream(activeStream, animate = shouldAnimateLevels)
        panel.setRingerMode(audio.ringerMode)
        panel.setDndEnabled(notifManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL)
        if (wasHidden) {
            panel.setActiveApps(discoverActiveApps(appCtx, audio))
        }

        val density = appCtx.resources.displayMetrics.density
        val screenH = appCtx.resources.displayMetrics.heightPixels
        val gravityH = if (config.side == PanelSide.RIGHT) Gravity.END else Gravity.START
        val blurAvailable = runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
        val useBlur = config.blurRadiusPx > 0 && blurAvailable
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            (if (useBlur) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0)
        // Center-relative offset keeps expanded cards safely inside screen bounds
        val offsetY = (((config.verticalPositionPercent - 50) / 100f) * (screenH * 0.62f)).toInt()
        val layoutKey = "${config.side}|${config.verticalPositionPercent}|${if (useBlur) config.blurRadiusPx else 0}|$screenH"

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            TYPE_VOLUME_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = OUR_WINDOW_TITLE
            gravity = gravityH or Gravity.CENTER_VERTICAL
            x = (4 * density).toInt()
            y = offsetY
            blurBehindRadius = if (useBlur) config.blurRadiusPx else 0
        }

        if (wasHidden) {
            val added = runCatching {
                wm.addView(panel, params)
                true
            }.getOrElse { firstErr ->
                val firstMsg = firstErr.message.orEmpty()
                if (firstMsg.contains("already been added", ignoreCase = true)) {
                    runCatching { wm.updateViewLayout(panel, params) }
                    panel.cancelDismissAndShow()
                    lastLayoutKey = layoutKey
                    return true
                }
                XposedBridge.log("$TAG: TYPE_VOLUME_OVERLAY add failed ($firstMsg), trying TYPE_APPLICATION_OVERLAY")
                params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                runCatching {
                    wm.addView(panel, params)
                    true
                }.getOrElse { secondErr ->
                    val secondMsg = secondErr.message.orEmpty()
                    if (secondMsg.contains("already been added", ignoreCase = true)) {
                        runCatching { wm.updateViewLayout(panel, params) }
                        panel.cancelDismissAndShow()
                        lastLayoutKey = layoutKey
                        return true
                    }
                    XposedBridge.log("$TAG: addView fallback failed: $secondMsg")
                    false
                }
            }
            if (added) {
                lastLayoutKey = layoutKey
                panel.animateIn()
            }
            return added
        } else {
            if (layoutKey != lastLayoutKey) {
                lastLayoutKey = layoutKey
                runCatching { wm.updateViewLayout(panel, params) }
            }
            panel.cancelDismissAndShow()
            return true
        }
    }

    private fun removePanel() {
        val view = activePanelView ?: return
        val wm = windowManager ?: return
        lastLayoutKey = null
        view.cancelPanelAnimations()
        view.alpha = 1f
        view.translationX = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        if (view.parent != null || view.windowToken != null) {
            runCatching { wm.removeView(view) }
        }
    }

    private fun discoverActiveApps(context: Context, audio: AudioManager): List<AppVolumeItem> {
        return runCatching {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val sessions = runCatching { msm.getActiveSessions(null) }.getOrDefault(emptyList())
            val pm = context.packageManager
            sessions.map { it.packageName }
                .distinct()
                .take(4)
                .map { pkg ->
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                        pm.getApplicationLabel(ai).toString()
                    }.getOrDefault(pkg.substringAfterLast('.'))
                    val level = readPerAppVolume(audio, pkg)
                    AppVolumeItem(pkg, label, level, 100)
                }
        }.getOrDefault(emptyList())
    }

    private fun readPerAppVolume(audio: AudioManager, packageName: String): Int {
        return runCatching {
            val method = audio.javaClass.getMethod("semGetAppVolume", String::class.java)
            (method.invoke(audio, packageName) as? Int)?.coerceIn(0, 100) ?: 100
        }.getOrDefault(100)
    }

    private fun applyPerAppVolume(audio: AudioManager, packageName: String, level: Int) {
        runCatching {
            val method = audio.javaClass.getMethod(
                "semSetAppVolume",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            method.invoke(audio, packageName, level.coerceIn(0, 100))
        }
    }
}
