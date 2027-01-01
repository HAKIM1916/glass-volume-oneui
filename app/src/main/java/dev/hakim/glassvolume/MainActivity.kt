package dev.hakim.glassvolume

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import dev.hakim.glassvolume.config.AnimationPreset
import dev.hakim.glassvolume.config.ExpandAnimationStyle
import dev.hakim.glassvolume.config.PanelSide
import dev.hakim.glassvolume.config.VolumeConfig
import dev.hakim.glassvolume.ui.AppVolumeItem
import dev.hakim.glassvolume.ui.GlassVolumePanelView
import dev.hakim.glassvolume.xposed.BlurHelper
import dev.hakim.glassvolume.xposed.CrashGuard

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var config: VolumeConfig
    private lateinit var previewPanel: GlassVolumePanelView

    /** Hooked by LSPosed to return true once loaded inside SystemUI. */
    fun isModuleActive(): Boolean = false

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
                setActiveApps(
                    listOf(
                        AppVolumeItem("com.spotify.music", "Spot", 82),
                        AppVolumeItem("com.google.android.youtube", "YT", 65),
                        AppVolumeItem("org.telegram.messenger", "TG", 50)
                    )
                )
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
            addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(392)))

            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }
            btnRow.addView(MaterialButton(this@MainActivity).apply {
                text = getString(R.string.btn_trigger_preview)
                setOnClickListener {
                    previewPanel.visibility = View.VISIBLE
                    previewPanel.animateIn()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            btnRow.addView(MaterialButton(
                this@MainActivity,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(R.string.btn_expand_preview)
                setOnClickListener { previewPanel.toggleExpanded() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            })
            addView(btnRow)
        }
    }

    private fun buildAnimationCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_animation)))

            val presetGroup = MaterialButtonToggleGroup(this@MainActivity).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            val btnFluid = toggleBtn(getString(R.string.preset_fluid))
            val btnSnappy = toggleBtn(getString(R.string.preset_snappy))
            val btnBouncy = toggleBtn(getString(R.string.preset_bouncy))
            presetGroup.addView(btnFluid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            presetGroup.addView(btnSnappy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            presetGroup.addView(btnBouncy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val initialId = when (config.preset) {
                AnimationPreset.FLUID -> btnFluid.id
                AnimationPreset.SNAPPY -> btnSnappy.id
                AnimationPreset.BOUNCY -> btnBouncy.id
            }
            presetGroup.check(initialId)
            addView(presetGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })

            val stiffnessSlider = addSliderRow(
                this,
                getString(R.string.label_stiffness),
                180f, 1200f, config.stiffness
            ) { v ->
                updateConfig { it.copy(stiffness = v) }
            }
            val dampingSlider = addSliderRow(
                this,
                getString(R.string.label_damping),
                0.35f, 1.0f, config.dampingRatio
            ) { v ->
                updateConfig { it.copy(dampingRatio = v) }
            }

            presetGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (!isChecked) return@addOnButtonCheckedListener
                val p = when (checkedId) {
                    btnSnappy.id -> AnimationPreset.SNAPPY
                    btnBouncy.id -> AnimationPreset.BOUNCY
                    else -> AnimationPreset.FLUID
                }
                stiffnessSlider.value = p.stiffness
                dampingSlider.value = p.dampingRatio
                updateConfig {
                    it.copy(preset = p, stiffness = p.stiffness, dampingRatio = p.dampingRatio)
                }
                previewPanel.animateIn()
            }

            // Expand / Collapse full-panel animation style selector
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.label_expand_style)
                textSize = 13.5f
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(8), 0, dp(6))
            })

            val expandStyleButtons = listOf(
                ExpandAnimationStyle.GLASS_MORPH to toggleBtn(getString(R.string.expand_morph)),
                ExpandAnimationStyle.LIQUID_SPRING to toggleBtn(getString(R.string.expand_spring)),
                ExpandAnimationStyle.WATERFALL to toggleBtn(getString(R.string.expand_waterfall)),
                ExpandAnimationStyle.SCALE_BLOOM to toggleBtn(getString(R.string.expand_bloom)),
                ExpandAnimationStyle.SILK_SLIDE to toggleBtn(getString(R.string.expand_slide))
            )

            val styleRow1 = MaterialButtonToggleGroup(this@MainActivity).apply {
                isSingleSelection = true
            }
            val styleRow2 = MaterialButtonToggleGroup(this@MainActivity).apply {
                isSingleSelection = true
            }
            expandStyleButtons.take(3).forEach { (_, btn) ->
                btn.textSize = 11.5f
                styleRow1.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            expandStyleButtons.drop(3).forEach { (_, btn) ->
                btn.textSize = 11.5f
                styleRow2.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }

            fun syncExpandStyleSelection(activeStyle: ExpandAnimationStyle) {
                styleRow1.clearChecked()
                styleRow2.clearChecked()
                expandStyleButtons.firstOrNull { it.first == activeStyle }?.second?.let { activeBtn ->
                    if (activeBtn.parent === styleRow1) styleRow1.check(activeBtn.id)
                    else styleRow2.check(activeBtn.id)
                }
            }

            var updatingExpandButtons = true
            syncExpandStyleSelection(config.expandStyle)
            updatingExpandButtons = false

            val onStylePicked: (ExpandAnimationStyle) -> Unit = { chosen ->
                if (!updatingExpandButtons) {
                    updatingExpandButtons = true
                    syncExpandStyleSelection(chosen)
                    updatingExpandButtons = false
                    updateConfig { it.copy(expandStyle = chosen) }
                    previewPanel.visibility = View.VISIBLE
                    previewPanel.toggleExpanded()
                }
            }

            styleRow1.addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (!isChecked || updatingExpandButtons) return@addOnButtonCheckedListener
                expandStyleButtons.firstOrNull { it.second.id == checkedId }?.let { onStylePicked(it.first) }
            }
            styleRow2.addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (!isChecked || updatingExpandButtons) return@addOnButtonCheckedListener
                expandStyleButtons.firstOrNull { it.second.id == checkedId }?.let { onStylePicked(it.first) }
            }

            addView(styleRow1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            })
            addView(styleRow2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })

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
            val sideGroup = MaterialButtonToggleGroup(this@MainActivity).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            val btnRight = toggleBtn(getString(R.string.side_right))
            val btnLeft = toggleBtn(getString(R.string.side_left))
            sideGroup.addView(btnRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            sideGroup.addView(btnLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            sideGroup.check(if (config.side == PanelSide.RIGHT) btnRight.id else btnLeft.id)
            sideGroup.addOnButtonCheckedListener { _, id, checked ->
                if (!checked) return@addOnButtonCheckedListener
                updateConfig { it.copy(side = if (id == btnRight.id) PanelSide.RIGHT else PanelSide.LEFT) }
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
            addSwitchRow(this, getString(R.string.label_per_app), config.perAppVolume) { on ->
                updateConfig { it.copy(perAppVolume = on) }
            }
        }
    }

    private fun buildSystemCard(): View {
        return makeCard().apply {
            addView(sectionHeader(getString(R.string.section_system)))

            addView(MaterialButton(this@MainActivity).apply {
                text = getString(R.string.btn_restart_sysui)
                setOnClickListener { restartSystemUi() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(MaterialButton(
                this@MainActivity,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(R.string.btn_reset_crash_guard)
                setOnClickListener {
                    resetCrashGuard()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
            row.addView(MaterialButton(
                this@MainActivity,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(R.string.btn_export_report)
                setOnClickListener { showDiagnosticsReport() }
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
        AlertDialog.Builder(this)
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
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(color(R.color.text_primary))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(MaterialSwitch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        })
        parent.addView(row)
    }

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        from: Float,
        to: Float,
        initial: Float,
        onChange: (Float) -> Unit
    ): Slider {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(4), 0, 0)
        })
        val slider = Slider(this).apply {
            valueFrom = from
            valueTo = to
            value = initial.coerceIn(from, to)
            addOnChangeListener { _, value, fromUser ->
                if (fromUser) onChange(value)
            }
        }
        parent.addView(slider)
        return slider
    }

    private fun toggleBtn(label: String): MaterialButton {
        return MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            id = View.generateViewId()
            text = label
            isAllCaps = false
            textSize = 12.5f
        }
    }

    private fun spacer(dpHeight: Int): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(dpHeight)) }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
