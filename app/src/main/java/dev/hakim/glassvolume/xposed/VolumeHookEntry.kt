package dev.hakim.glassvolume.xposed

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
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

        private val VOLUME_DIALOG_CANDIDATES = listOf(
            "com.android.systemui.volume.VolumeDialogImpl",
            "com.android.systemui.volume.SamsungVolumeDialogImpl",
            "com.android.systemui.volume.view.standard.VolumePanelWindow"
        )
    }

    private var activePanelView: GlassVolumePanelView? = null
    private var windowManager: WindowManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { XSharedPreferences(SELF_PKG, VolumeConfig.PREFS_NAME) }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            SELF_PKG -> hookSelfStatus(lpparam)
            SYSUI_PKG -> hookSystemUi(lpparam)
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
        }.onFailure {
            XposedBridge.log("$TAG: failed to hook self status: ${it.message}")
        }
    }

    private fun hookSystemUi(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (CrashGuard.isTripped()) {
            XposedBridge.log("$TAG: CrashGuard tripped (${CrashGuard.getCrashCount()} faults). Keeping stock Samsung volume panel.")
            return
        }

        val hooked = mutableListOf<String>()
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
                            showGlassPanel(context, config)
                            param.result = null
                        }.onFailure { err ->
                            CrashGuard.recordCrash()
                            XposedBridge.log("$TAG: showH fault: ${err.message}")
                        }
                    }
                })
            }.getOrNull()

            if (!showHooks.isNullOrEmpty()) {
                hooked.add(className)
            }
        }

        XposedBridge.log("$TAG: SystemUI hooks attached -> ${hooked.ifEmpty { listOf("none-matched-yet") }}")
    }

    private fun readLiveConfig(): VolumeConfig {
        return runCatching {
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
    }

    private fun showGlassPanel(context: Context, config: VolumeConfig) {
        mainHandler.post {
            val wm = windowManager ?: (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).also {
                windowManager = it
            }
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val notifManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val panel = activePanelView ?: GlassVolumePanelView(context).also { view ->
                activePanelView = view
                view.onStreamVolumeChange = { stream, level ->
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

            panel.config = config
            panel.setStreamLevels(
                media = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                mediaMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                ring = audio.getStreamVolume(AudioManager.STREAM_RING),
                ringMax = audio.getStreamMaxVolume(AudioManager.STREAM_RING),
                notif = audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION),
                notifMax = audio.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION),
                alarm = audio.getStreamVolume(AudioManager.STREAM_ALARM),
                alarmMax = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            )
            panel.setRingerMode(audio.ringerMode)
            panel.setDndEnabled(notifManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL)
            panel.setActiveApps(discoverActiveApps(context, audio))

            val density = context.resources.displayMetrics.density
            val screenH = context.resources.displayMetrics.heightPixels
            val gravityH = if (config.side == PanelSide.RIGHT) Gravity.END else Gravity.START
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = gravityH or Gravity.TOP
                x = (10 * density).toInt()
                y = ((config.verticalPositionPercent / 100f) * screenH - (130 * density)).toInt()
                    .coerceAtLeast((48 * density).toInt())
                blurBehindRadius = config.blurRadiusPx
            }

            if (panel.windowToken == null) {
                runCatching { wm.addView(panel, params) }
                panel.animateIn()
            } else {
                runCatching { wm.updateViewLayout(panel, params) }
                panel.scheduleDismiss()
            }
        }
    }

    private fun removePanel() {
        val view = activePanelView ?: return
        val wm = windowManager ?: return
        if (view.windowToken != null) {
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
