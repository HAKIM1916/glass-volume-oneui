package dev.hakim.glassvolume

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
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
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var config: VolumeConfig
    private lateinit var previewPanel: GlassVolumePanelView

    private val isAr: Boolean
        get() = Locale.getDefault().language.equals("ar", ignoreCase = true)

    /** Hooked by LSPosed to return true once loaded inside SystemUI. */
    fun isModuleActive(): Boolean =
        System.getProperty("dev.hakim.glassvolume.xposed") == "true"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = VolumeConfig.getAppPrefs(this)
        config = VolumeConfig.loadFrom(prefs)

        window.statusBarColor = color(R.color.bg_primary)
        window.navigationBarColor = color(R.color.bg_primary)

        setContentView(buildRootUi())
    }

    private fun buildRootUi(): View {
        val shell = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.bg_primary))
        }

        // Subtle ambient aurora glow behind the top header (pure Canvas, zero bitmap assets)
        shell.addView(
            AmbientGlowView(this),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(360),
                Gravity.TOP
            )
        )

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(26), dp(18), dp(40))
        }

        // Hero Header + Live Status Pill
        root.addView(buildHeroHeader())
        root.addView(spacer(16))

        // Live Interactive Preview
        root.addView(buildPreviewCard())
        root.addView(spacer(16))

        // Spring Physics
        root.addView(sectionLabel(getString(R.string.section_animation)))
        root.addView(buildAnimationCard())
        root.addView(spacer(16))

        // Glass Appearance
        root.addView(sectionLabel(getString(R.string.section_glass)))
        root.addView(buildGlassCard())
        root.addView(spacer(16))

        // Audio Features
        root.addView(sectionLabel(getString(R.string.section_features)))
        root.addView(buildFeaturesCard())
        root.addView(spacer(16))

        // System & Temp Root
        root.addView(sectionLabel(getString(R.string.section_system)))
        root.addView(buildSystemCard())

        // Footer
        root.addView(TextView(this).apply {
            text = "Glass Volume OneUI · v${BuildConfig.VERSION_NAME} · MIT"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(100, 180, 175, 205))
            setPadding(0, dp(22), 0, dp(4))
        })

        scroll.addView(root)
        shell.addView(scroll)
        return shell
    }

    private fun buildHeroHeader(): View {
        val active = isModuleActive()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleCol.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 27f
            letterSpacing = -0.02f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(color(R.color.text_primary))
        })
        titleCol.addView(TextView(this).apply {
            text = "Galaxy S23 · One UI 9 · v${BuildConfig.VERSION_NAME}"
            textSize = 12.5f
            letterSpacing = 0.01f
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(2), 0, 0)
        })
        topRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Compact Glowing Status Pill
        val accent = if (active) color(R.color.status_active) else color(R.color.status_warn)
        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(34, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dp(1), Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
        }
        statusPill.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
        }, LinearLayout.LayoutParams(dp(8), dp(8)).apply {
            marginEnd = dp(7)
        })
        statusPill.addView(TextView(this).apply {
            text = if (active) (if (isAr) "نشط" else "Active") else (if (isAr) "بانتظار" else "Waiting")
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(accent)
        })
        topRow.addView(statusPill)
        container.addView(topRow)

        // Subtle helper banner only when waiting for LSPosed / SystemUI restart
        if (!active) {
            container.addView(TextView(this).apply {
                text = getString(R.string.status_subtitle_waiting)
                textSize = 12f
                setTextColor(Color.argb(220, 251, 191, 36))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.argb(24, 251, 191, 36))
                    setStroke(dp(1), Color.argb(65, 251, 191, 36))
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            })
        }

        return container
    }

    private fun buildPreviewCard(): View {
        return makeGlassCard(paddingV = 14, paddingH = 14).apply {
            val headerRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), dp(8))
            }
            headerRow.addView(TextView(this@MainActivity).apply {
                text = getString(R.string.preview_title)
                textSize = 15f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(color(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            headerRow.addView(TextView(this@MainActivity).apply {
                text = if (isAr) "تفاعلي" else "INTERACTIVE"
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(Color.argb(210, 178, 158, 255))
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(Color.argb(40, 139, 108, 255))
                }
            })
            addView(headerRow)

            val stage = FrameLayout(this@MainActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.rgb(36, 22, 82),
                        Color.rgb(16, 14, 34),
                        Color.rgb(18, 48, 68)
                    )
                ).apply {
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), Color.argb(42, 255, 255, 255))
                }
                clipChildren = false
                clipToPadding = false
                setPadding(dp(12), dp(14), dp(12), dp(14))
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
            addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(396)))

            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.preview_hint)
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(Color.argb(175, 180, 175, 205))
                setPadding(dp(8), dp(10), dp(8), dp(10))
            })

            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            btnRow.addView(styledButton(getString(R.string.btn_trigger_preview), style = BtnStyle.PRIMARY) {
                previewPanel.visibility = View.VISIBLE
                previewPanel.animateIn()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5)
            })
            btnRow.addView(styledButton(getString(R.string.btn_expand_preview), style = BtnStyle.GLASS) {
                previewPanel.toggleExpanded()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5)
            })
            addView(btnRow)
        }
    }

    private fun buildAnimationCard(): View {
        return makeGlassCard().apply {
            lateinit var stiffnessControl: SliderHandle
            lateinit var dampingControl: SliderHandle

            val presetGroup = buildSegmentedControl(
                items = listOf(
                    AnimationPreset.FLUID to getString(R.string.preset_fluid),
                    AnimationPreset.SNAPPY to getString(R.string.preset_snappy),
                    AnimationPreset.BOUNCY to getString(R.string.preset_bouncy)
                ),
                selected = config.preset
            ) { p ->
                stiffnessControl.setValue(p.stiffness)
                dampingControl.setValue(p.dampingRatio)
                updateConfig {
                    it.copy(preset = p, stiffness = p.stiffness, dampingRatio = p.dampingRatio)
                }
                previewPanel.animateIn()
            }
            addView(presetGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            })

            stiffnessControl = addSliderRow(
                this,
                getString(R.string.label_stiffness),
                180f, 1200f, config.stiffness,
                formatter = { it.toInt().toString() }
            ) { v ->
                updateConfig { it.copy(stiffness = v) }
            }
            addDivider(this)
            dampingControl = addSliderRow(
                this,
                getString(R.string.label_damping),
                0.35f, 1.0f, config.dampingRatio,
                formatter = { String.format(Locale.US, "%.2f", it) }
            ) { v ->
                updateConfig { it.copy(dampingRatio = v) }
            }
            addDivider(this)
            addSwitchRow(this, getString(R.string.label_elastic), config.elasticStretch) { on ->
                updateConfig { it.copy(elasticStretch = on) }
            }
            addDivider(this)
            addSwitchRow(this, getString(R.string.label_shimmer), config.specularShimmer) { on ->
                updateConfig { it.copy(specularShimmer = on) }
            }
            addDivider(this)
            addSwitchRow(this, getString(R.string.label_haptics), config.hapticsEnabled) { on ->
                updateConfig { it.copy(hapticsEnabled = on) }
            }
        }
    }

    private fun buildGlassCard(): View {
        return makeGlassCard().apply {
            addSliderRow(
                this,
                getString(R.string.label_blur),
                0f, 120f, config.blurRadiusPx.toFloat(),
                formatter = { "${it.toInt()} px" }
            ) { v ->
                updateConfig { it.copy(blurRadiusPx = v.toInt()) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_opacity),
                30f, 100f, config.opacityPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v ->
                updateConfig { it.copy(opacityPercent = v.toInt()) }
            }
            addDivider(this)

            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.label_side)
                textSize = 13.5f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(4), 0, dp(8))
            })
            val sideGroup = buildSegmentedControl(
                items = listOf(
                    PanelSide.RIGHT to getString(R.string.side_right),
                    PanelSide.LEFT to getString(R.string.side_left)
                ),
                selected = config.side
            ) { side ->
                updateConfig { it.copy(side = side) }
                previewPanel.animateIn()
            }
            addView(sideGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
            addDivider(this)

            addSliderRow(
                this,
                getString(R.string.label_height),
                20f, 80f, config.verticalPositionPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v ->
                updateConfig { it.copy(verticalPositionPercent = v.toInt()) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_timeout),
                1500f, 8000f, config.timeoutMs.toFloat(),
                formatter = { String.format(Locale.US, "%.1fs", it / 1000f) }
            ) { v ->
                updateConfig { it.copy(timeoutMs = v.toInt()) }
            }
        }
    }

    private fun buildFeaturesCard(): View {
        return makeGlassCard().apply {
            addSwitchRow(this, getString(R.string.label_enable_module), config.enabled) { on ->
                updateConfig { it.copy(enabled = on) }
            }
            addDivider(this)
            addSwitchRow(this, getString(R.string.label_keys_system), config.keysAlwaysSystem) { on ->
                updateConfig { it.copy(keysAlwaysSystem = on) }
            }
        }
    }

    private fun buildSystemCard(): View {
        return makeGlassCard().apply {
            addView(styledButton(getString(R.string.btn_restart_sysui), style = BtnStyle.ACCENT_GRADIENT) {
                restartSystemUi()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            addView(TextView(this@MainActivity).apply {
                text = if (isAr) "آمن للروت المؤقت — بدون إعادة تشغيل كاملة للجهاز" else "Temp-root safe · No full device reboot"
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(6), 0, dp(12))
            })

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(styledButton(getString(R.string.btn_reset_crash_guard), style = BtnStyle.GLASS) {
                resetCrashGuard()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5)
            })
            row.addView(styledButton(getString(R.string.btn_export_report), style = BtnStyle.GLASS) {
                showDiagnosticsReport()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5)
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

    // --- Design System Components ---

    private fun sectionLabel(title: String): TextView = TextView(this).apply {
        text = title.uppercase(Locale.getDefault())
        textSize = 11.5f
        letterSpacing = 0.08f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setTextColor(Color.argb(200, 178, 160, 255))
        setPadding(dp(12), 0, dp(12), dp(8))
    }

    private fun makeGlassCard(paddingV: Int = 14, paddingH: Int = 16): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(paddingH), dp(paddingV), dp(paddingH), dp(paddingV))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.rgb(24, 22, 36),
                    Color.rgb(17, 16, 26)
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.argb(30, 255, 255, 255))
            }
        }
    }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(View(this).apply {
            setBackgroundColor(Color.argb(18, 255, 255, 255))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })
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
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(color(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })
        row.addView(Switch(this).apply {
            isChecked = initial
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, Color.rgb(205, 202, 220))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.accent_violet), Color.argb(140, 56, 52, 74))
            )
            setOnCheckedChangeListener { v, checked ->
                if (config.hapticsEnabled) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onToggle(checked)
            }
        })
        parent.addView(row)
    }

    private data class SliderHandle(
        val seekBar: SeekBar,
        val setValue: (Float) -> Unit
    )

    private fun floatToProgress(value: Float, from: Float, to: Float): Int =
        (((value.coerceIn(from, to) - from) / (to - from)) * 1000f).toInt()

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        from: Float,
        to: Float,
        initial: Float,
        formatter: (Float) -> String,
        onChange: (Float) -> Unit
    ): SliderHandle {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        header.addView(TextView(this).apply {
            text = label
            textSize = 13.5f
            setTextColor(color(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val valueChip = TextView(this).apply {
            text = formatter(initial.coerceIn(from, to))
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(218, 208, 255))
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(26, 255, 255, 255))
            }
        }
        header.addView(valueChip)
        parent.addView(header)

        // Sleek rounded track + crisp thumb
        val trackBg = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(Color.argb(38, 255, 255, 255))
        }
        val trackFill = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.rgb(124, 92, 252), Color.rgb(165, 139, 255))
        ).apply {
            cornerRadius = dp(99).toFloat()
        }
        val layers = LayerDrawable(arrayOf(trackBg, ClipDrawable(trackFill, Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            setLayerHeight(0, dp(6))
            setLayerHeight(1, dp(6))
            setLayerGravity(0, Gravity.CENTER_VERTICAL)
            setLayerGravity(1, Gravity.CENTER_VERTICAL)
        }
        val thumbDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(18), dp(18))
            setColor(Color.WHITE)
            setStroke(dp(2), Color.rgb(124, 92, 252))
        }

        val seek = SeekBar(this).apply {
            max = 1000
            progress = floatToProgress(initial, from, to)
            progressDrawable = layers
            thumb = thumbDrawable
            splitTrack = false
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = from + (progress / 1000f) * (to - from)
                    valueChip.text = formatter(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        parent.addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return SliderHandle(seek) { next ->
            val clamped = next.coerceIn(from, to)
            seek.progress = floatToProgress(clamped, from, to)
            valueChip.text = formatter(clamped)
        }
    }

    private enum class BtnStyle { PRIMARY, ACCENT_GRADIENT, GLASS }

    private fun styledButton(label: String, style: BtnStyle, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            letterSpacing = 0.01f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            minHeight = dp(44)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            stateListAnimator = null
            when (style) {
                BtnStyle.PRIMARY -> {
                    setTextColor(Color.rgb(16, 12, 32))
                    background = createPillRipple(
                        fillDrawable = GradientDrawable().apply {
                            cornerRadius = dp(99).toFloat()
                            setColor(Color.WHITE)
                        }
                    )
                }
                BtnStyle.ACCENT_GRADIENT -> {
                    setTextColor(Color.WHITE)
                    background = createPillRipple(
                        fillDrawable = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(Color.rgb(132, 98, 255), Color.rgb(94, 72, 232))
                        ).apply {
                            cornerRadius = dp(99).toFloat()
                            setStroke(dp(1), Color.argb(60, 255, 255, 255))
                        }
                    )
                }
                BtnStyle.GLASS -> {
                    setTextColor(color(R.color.text_primary))
                    background = createPillRipple(
                        fillDrawable = GradientDrawable().apply {
                            cornerRadius = dp(99).toFloat()
                            setColor(Color.argb(22, 255, 255, 255))
                            setStroke(dp(1), Color.argb(36, 255, 255, 255))
                        }
                    )
                }
            }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }
                false
            }
            setOnClickListener {
                if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
    }

    private fun <T> buildSegmentedControl(
        items: List<Pair<T, String>>,
        selected: T,
        onSelect: (T) -> Unit
    ): LinearLayout {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(120, 9, 8, 15))
                setStroke(dp(1), Color.argb(24, 255, 255, 255))
            }
        }
        val buttons = mutableListOf<Pair<T, Button>>()
        fun refresh(active: T) {
            buttons.forEach { (value, btn) ->
                val isSel = value == active
                btn.setTextColor(if (isSel) Color.rgb(16, 12, 32) else color(R.color.text_secondary))
                btn.typeface = Typeface.create("sans-serif", if (isSel) Typeface.BOLD else Typeface.NORMAL)
                btn.background = if (isSel) {
                    GradientDrawable().apply {
                        cornerRadius = dp(99).toFloat()
                        setColor(Color.WHITE)
                    }
                } else {
                    null
                }
            }
        }
        items.forEach { (value, label) ->
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12.5f
                minHeight = dp(36)
                stateListAnimator = null
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setOnClickListener {
                    if (config.hapticsEnabled) it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    refresh(value)
                    onSelect(value)
                }
            }
            buttons.add(value to btn)
            group.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        refresh(selected)
        return group
    }

    private fun createPillRipple(fillDrawable: GradientDrawable): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(99).toFloat()
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(55, 255, 255, 255)), fillDrawable, mask)
    }

    private fun spacer(dpHeight: Int): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(dpHeight)) }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun color(resId: Int): Int = getColor(resId)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Subtle radial aurora glow behind the top header (zero images/assets). */
    private class AmbientGlowView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lastW = 0
        private var lastH = 0

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            if (width != lastW || height != lastH) {
                lastW = width
                lastH = height
                paint.shader = RadialGradient(
                    width * 0.5f,
                    height * 0.12f,
                    width * 0.92f,
                    intArrayOf(
                        Color.argb(72, 124, 92, 252),
                        Color.argb(30, 56, 120, 190),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }
}
