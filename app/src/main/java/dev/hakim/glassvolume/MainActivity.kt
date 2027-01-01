package dev.hakim.glassvolume

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import dev.hakim.glassvolume.config.AnimationPreset
import dev.hakim.glassvolume.config.PanelSide
import dev.hakim.glassvolume.config.VolumeConfig
import dev.hakim.glassvolume.ui.GlassVolumePanelView
import dev.hakim.glassvolume.xposed.BlurHelper
import dev.hakim.glassvolume.xposed.CrashGuard

class MainActivity : Activity() {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var config: VolumeConfig
    private lateinit var previewPanel: GlassVolumePanelView

    /** Hooked by LSPosed to return true once loaded inside SystemUI. */
    fun isModuleActive(): Boolean =
        System.getProperty("dev.hakim.glassvolume.xposed") == "true"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = VolumeConfig.getAppPrefs(this)
        config = VolumeConfig.loadFrom(prefs)

        setContentView(buildRootUi())
    }

    private fun buildRootUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg_primary))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(36))
        }

        // App Header
        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(color(R.color.text_primary))
        })
        root.addView(TextView(this).apply {
            text = "One UI 9 · Galaxy S23 · v${BuildConfig.VERSION_NAME}"
            textSize = 13f
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(2), 0, dp(16))
        })

        // Status Card
        root.addView(buildStatusCard())
        root.addView(spacer(14))

        // Live Spring Preview Card
        root.addView(buildPreviewCard())
        root.addView(spacer(14))

        // Animation Settings
        root.addView(buildAnimationCard())
        root.addView(spacer(14))

        // Glass Appearance Settings
        root.addView(buildGlassCard())
        root.addView(spacer(14))

        // Audio Features
        root.addView(buildFeaturesCard())
        root.addView(spacer(14))

        // Temp Root & System Actions
        root.addView(buildSystemCard())

        scroll.addView(root)
        return scroll
    }

    private fun buildStatusCard(): View {
        val active = isModuleActive()
        return makeCard(
            strokeColor = if (active) color(R.color.status_active) else color(R.color.accent_violet)
        ).apply {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dot = View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) color(R.color.status_active) else color(R.color.status_warn))
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                marginEnd = dp(12)
            })

            val col = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            col.addView(TextView(this@MainActivity).apply {
                text = getString(if (active) R.string.status_active else R.string.status_waiting)
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(color(R.color.text_primary))
            })
            col.addView(TextView(this@MainActivity).apply {
                text = getString(if (active) R.string.status_subtitle_active else R.string.status_subtitle_waiting)
                textSize = 12.5f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(row)
        }
    }

    private fun buildPreviewCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.preview_title)))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.preview_hint)
                textSize = 12f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, 0, 0, dp(12))
            })

            val stage = FrameLayout(this@MainActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.rgb(42, 28, 88),
                        Color.rgb(18, 16, 36),
                        Color.rgb(24, 56, 78)
                    )
                ).apply {
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.argb(60, 255, 255, 255))
                }
                clipChildren = false
                clipToPadding = false
                setPadding(dp(12), dp(16), dp(12), dp(16))
            }

            previewPanel = GlassVolumePanelView(this@MainActivity).apply {
                this.config = this@MainActivity.config.copy(timeoutMs = 60_000)
                setStreamLevels(4, 15, 0, 15, 0, 15, 6, 15, animate = false)
            }
            val previewGravity = Gravity.CENTER_VERTICAL or
                if (config.side == PanelSide.RIGHT) Gravity.END else Gravity.START
            stage.addView(
                previewPanel,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    previewGravity
                )
            )
            addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(412)))

            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }
            btnRow.addView(styledButton(getString(R.string.btn_trigger_preview), filled = true) {
                previewPanel.visibility = View.VISIBLE
                previewPanel.animateIn()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            btnRow.addView(styledButton(getString(R.string.btn_expand_preview), filled = false) {
                previewPanel.toggleExpanded()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            })
            addView(btnRow)
        }
    }

    private fun buildAnimationCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_animation)))

            lateinit var stiffnessSeek: SeekBar
            lateinit var dampingSeek: SeekBar

            val presetGroup = buildToggleGroup(
                items = listOf(
                    AnimationPreset.FLUID to getString(R.string.preset_fluid),
                    AnimationPreset.SNAPPY to getString(R.string.preset_snappy),
                    AnimationPreset.BOUNCY to getString(R.string.preset_bouncy)
                ),
                selected = config.preset
            ) { p ->
                stiffnessSeek.progress = floatToProgress(p.stiffness, 180f, 1200f)
                dampingSeek.progress = floatToProgress(p.dampingRatio, 0.35f, 1.0f)
                updateConfig {
                    it.copy(preset = p, stiffness = p.stiffness, dampingRatio = p.dampingRatio)
                }
                previewPanel.animateIn()
            }
            addView(presetGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })

            stiffnessSeek = addSliderRow(
                this,
                getString(R.string.label_stiffness),
                180f, 1200f, config.stiffness
            ) { v ->
                updateConfig { it.copy(stiffness = v) }
            }
            dampingSeek = addSliderRow(
                this,
                getString(R.string.label_damping),
                0.35f, 1.0f, config.dampingRatio
            ) { v ->
                updateConfig { it.copy(dampingRatio = v) }
            }

            addSwitchRow(this, getString(R.string.label_elastic), config.elasticStretch) { on ->
                updateConfig { it.copy(elasticStretch = on) }
            }
            addSwitchRow(this, getString(R.string.label_shimmer), config.specularShimmer) { on ->
                updateConfig { it.copy(specularShimmer = on) }
            }
            addSwitchRow(this, getString(R.string.label_haptics), config.hapticsEnabled) { on ->
                updateConfig { it.copy(hapticsEnabled = on) }
            }
        }
    }

    private fun buildGlassCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_glass)))

            addSliderRow(this, getString(R.string.label_blur), 0f, 120f, config.blurRadiusPx.toFloat()) { v ->
                updateConfig { it.copy(blurRadiusPx = v.toInt()) }
            }
            addSliderRow(this, getString(R.string.label_opacity), 30f, 100f, config.opacityPercent.toFloat()) { v ->
                updateConfig { it.copy(opacityPercent = v.toInt()) }
            }

            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.label_side)
                textSize = 13.5f
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(6), 0, dp(6))
            })
            val sideGroup = buildToggleGroup(
                items = listOf(
                    PanelSide.RIGHT to getString(R.string.side_right),
                    PanelSide.LEFT to getString(R.string.side_left)
                ),
                selected = config.side
            ) { side ->
                updateConfig { it.copy(side = side) }
                previewPanel.animateIn()
            }
            addView(sideGroup)

            addSliderRow(
                this,
                getString(R.string.label_height),
                20f, 80f, config.verticalPositionPercent.toFloat()
            ) { v ->
                updateConfig { it.copy(verticalPositionPercent = v.toInt()) }
            }
            addSliderRow(
                this,
                getString(R.string.label_timeout),
                1500f, 8000f, config.timeoutMs.toFloat()
            ) { v ->
                updateConfig { it.copy(timeoutMs = v.toInt()) }
            }
        }
    }

    private fun buildFeaturesCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_features)))
            addSwitchRow(this, getString(R.string.label_enable_module), config.enabled) { on ->
                updateConfig { it.copy(enabled = on) }
            }
            addSwitchRow(this, getString(R.string.label_keys_system), config.keysAlwaysSystem) { on ->
                updateConfig { it.copy(keysAlwaysSystem = on) }
            }
        }
    }

    private fun buildSystemCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_system)))

            addView(styledButton(getString(R.string.btn_restart_sysui), filled = true) {
                restartSystemUi()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(styledButton(getString(R.string.btn_reset_crash_guard), filled = false) {
                resetCrashGuard()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            row.addView(styledButton(getString(R.string.btn_export_report), filled = false) {
                showDiagnosticsReport()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            })
            addView(row)
        }
    }

    private fun restartSystemUi() {
        toast(getString(R.string.toast_restarting))
        Thread {
            val ok = runCatching {
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "killall com.android.systemui"))
                proc.waitFor() == 0
            }.getOrDefault(false)
            runOnUiThread {
                if (!ok) toast(getString(R.string.toast_root_failed))
            }
        }.start()
    }

    private fun resetCrashGuard() {
        Thread {
            val ok = runCatching {
                val proc = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "rm -f ${CrashGuard.CRASH_FILE_PATH}")
                )
                proc.waitFor() == 0
            }.getOrDefault(false)
            if (!ok) {
                CrashGuard.reset()
            }
            runOnUiThread {
                toast(
                    getString(
                        if (ok) R.string.toast_crash_reset else R.string.toast_root_failed
                    )
                )
            }
        }.start()
    }

    private fun showDiagnosticsReport() {
        val blurOk = BlurHelper.isCrossWindowBlurAvailable(window)
        val report = buildString {
            appendLine("Glass Volume OneUI Diagnostics")
            appendLine("------------------------------")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Build: ${Build.DISPLAY}")
            appendLine("Module active: ${isModuleActive()}")
            appendLine("CrashGuard count: ${CrashGuard.getCrashCount()} (tripped=${CrashGuard.isTripped()})")
            appendLine("Cross-window blur available: $blurOk")
            appendLine("Animation preset: ${config.preset} (k=${config.stiffness}, d=${config.dampingRatio})")
            appendLine("Glass: blur=${config.blurRadiusPx}px, opacity=${config.opacityPercent}%, side=${config.side}")
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.report_title))
            .setMessage(report)
            .setPositiveButton(getString(R.string.btn_copy)) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("GlassVolumeReport", report))
                toast(getString(R.string.toast_copied))
            }
            .setNegativeButton(getString(R.string.btn_close), null)
            .show()
    }

    private fun updateConfig(transform: (VolumeConfig) -> VolumeConfig) {
        config = transform(config)
        config.saveTo(prefs)
        previewPanel.config = config.copy(timeoutMs = 60_000)
        (previewPanel.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            val targetGravity = Gravity.CENTER_VERTICAL or
                if (config.side == PanelSide.RIGHT) Gravity.END else Gravity.START
            if (lp.gravity != targetGravity) {
                lp.gravity = targetGravity
                previewPanel.layoutParams = lp
            }
        }
    }

    private fun makeCard(strokeColor: Int = color(R.color.stroke_subtle)): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(color(R.color.surface_card))
                setStroke(dp(1), strokeColor)
            }
        }
    }

    private fun sectionHeader(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 15.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(color(R.color.accent_violet))
        setPadding(0, 0, 0, dp(8))
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        label: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(color(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Switch(this).apply {
            isChecked = initial
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.accent_violet), Color.rgb(200, 200, 210))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.argb(120, 167, 139, 250), Color.argb(80, 120, 120, 135))
            )
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        })
        parent.addView(row)
    }

    private fun floatToProgress(value: Float, from: Float, to: Float): Int =
        (((value.coerceIn(from, to) - from) / (to - from)) * 1000f).toInt()

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        from: Float,
        to: Float,
        initial: Float,
        onChange: (Float) -> Unit
    ): SeekBar {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(6), 0, dp(2))
        })
        val accent = ColorStateList.valueOf(color(R.color.accent_violet))
        val seek = SeekBar(this).apply {
            max = 1000
            progress = floatToProgress(initial, from, to)
            progressTintList = accent
            thumbTintList = accent
            progressBackgroundTintList = ColorStateList.valueOf(color(R.color.stroke_subtle))
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        onChange(from + (progress / 1000f) * (to - from))
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        parent.addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return seek
    }

    private fun styledButton(label: String, filled: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (filled) Color.rgb(18, 12, 36) else color(R.color.text_primary))
            minHeight = dp(42)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = createPillRipple(
                fillColor = if (filled) color(R.color.accent_violet) else Color.TRANSPARENT,
                strokeColor = if (filled) Color.TRANSPARENT else color(R.color.stroke_subtle)
            )
            setOnClickListener { onClick() }
        }
    }

    private fun <T> buildToggleGroup(
        items: List<Pair<T, String>>,
        selected: T,
        onSelect: (T) -> Unit
    ): LinearLayout {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val buttons = mutableListOf<Pair<T, Button>>()
        fun refresh(active: T) {
            buttons.forEach { (value, btn) ->
                val isSel = value == active
                btn.setTextColor(if (isSel) Color.rgb(18, 12, 36) else color(R.color.text_primary))
                btn.background = createPillRipple(
                    fillColor = if (isSel) color(R.color.accent_violet) else Color.TRANSPARENT,
                    strokeColor = if (isSel) color(R.color.accent_violet) else color(R.color.stroke_subtle)
                )
            }
        }
        items.forEachIndexed { idx, (value, label) ->
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12.5f
                minHeight = dp(38)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setOnClickListener {
                    refresh(value)
                    onSelect(value)
                }
            }
            buttons.add(value to btn)
            group.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
        refresh(selected)
        return group
    }

    private fun createPillRipple(fillColor: Int, strokeColor: Int): RippleDrawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(1), strokeColor)
            }
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), content, mask)
    }

    private fun spacer(dpHeight: Int): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(dpHeight)) }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun color(resId: Int): Int = getColor(resId)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
