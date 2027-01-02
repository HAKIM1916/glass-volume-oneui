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
import dev.hakim.glassvolume.config.ExpandAnimationStyle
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
    private var sideStatValue: TextView? = null

    private val isAr: Boolean
        get() = Locale.getDefault().language.equals("ar", ignoreCase = true)

    private val pixelRegular: Typeface by lazy {
        runCatching { resources.getFont(R.font.pixelify_sans) }
            .getOrDefault(Typeface.MONOSPACE)
    }

    private val pixelBold: Typeface by lazy {
        runCatching { Typeface.create(pixelRegular, Typeface.BOLD) }
            .getOrDefault(Typeface.DEFAULT_BOLD)
    }

    private fun pixelTypeface(bold: Boolean = false): Typeface =
        if (bold) pixelBold else pixelRegular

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

        // Subtle ambient aurora + micro-dot grid behind the top header (pure Canvas)
        shell.addView(
            AmbientBackdropView(this),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(420),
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
            setPadding(dp(18), dp(24), dp(18), dp(42))
        }

        // Hero Header + Live Status Pill + 3-Tile Stats Strip
        root.addView(buildHeroHeader())
        root.addView(spacer(14))
        root.addView(buildStatsStrip())
        root.addView(spacer(18))

        // Live Interactive Preview Studio
        root.addView(buildPreviewCard())
        root.addView(spacer(20))

        // Spring Physics
        root.addView(sectionHeader(getString(R.string.section_animation), Color.rgb(139, 108, 255)))
        root.addView(buildAnimationCard())
        root.addView(spacer(20))

        // Expand / Collapse (Shape 1 -> Shape 2)
        root.addView(sectionHeader(getString(R.string.section_morph), Color.rgb(244, 114, 182)))
        root.addView(buildMorphCard())
        root.addView(spacer(20))

        // Glass Appearance
        root.addView(sectionHeader(getString(R.string.section_glass), Color.rgb(79, 227, 193)))
        root.addView(buildGlassCard())
        root.addView(spacer(20))

        // Audio Features
        root.addView(sectionHeader(getString(R.string.section_features), Color.rgb(96, 165, 250)))
        root.addView(buildFeaturesCard())
        root.addView(spacer(20))

        // System & Temp Root
        root.addView(sectionHeader(getString(R.string.section_system), Color.rgb(251, 191, 36)))
        root.addView(buildSystemCard())

        // Footer
        root.addView(TextView(this).apply {
            text = "GLASS VOLUME ONEUI · v${BuildConfig.VERSION_NAME} · MIT"
            textSize = 11f
            letterSpacing = 0.06f
            typeface = pixelTypeface(false)
            gravity = Gravity.CENTER
            setTextColor(Color.argb(115, 180, 185, 215))
            setPadding(0, dp(24), 0, dp(4))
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

        // Crisp mini glass emblem (3 horizontal pixel volume bars)
        val emblem = PixelEmblemView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.argb(230, 139, 108, 255),
                    Color.argb(210, 42, 32, 92)
                )
            ).apply {
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(95, 255, 255, 255))
            }
        }
        topRow.addView(emblem, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginEnd = dp(12)
        })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleCol.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 23f
            letterSpacing = 0.01f
            typeface = pixelTypeface(true)
            setTextColor(color(R.color.text_primary))
        })
        titleCol.addView(TextView(this).apply {
            text = "S23 · One UI 9 · v${BuildConfig.VERSION_NAME}"
            textSize = 11.5f
            letterSpacing = 0.03f
            typeface = pixelTypeface(false)
            setTextColor(color(R.color.text_secondary))
            setPadding(0, dp(2), 0, 0)
        })
        topRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Compact Glowing Status Pill
        val accent = if (active) color(R.color.status_active) else color(R.color.status_warn)
        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dp(1), Color.argb(105, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
        }
        statusPill.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(2).toFloat()
                setColor(accent)
            }
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
            marginEnd = dp(7)
        })
        statusPill.addView(TextView(this).apply {
            text = if (active) (if (isAr) "نشط" else "ACTIVE") else (if (isAr) "بانتظار" else "WAITING")
            textSize = 11f
            letterSpacing = 0.05f
            typeface = pixelTypeface(true)
            setTextColor(accent)
        })
        topRow.addView(statusPill)
        container.addView(topRow)

        // Subtle helper banner only when waiting for LSPosed / SystemUI restart
        if (!active) {
            container.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(10), dp(13), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.argb(24, 251, 191, 36))
                    setStroke(dp(1), Color.argb(72, 251, 191, 36))
                }
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(color(R.color.status_warn))
                    }
                }, LinearLayout.LayoutParams(dp(4), dp(22)).apply {
                    marginEnd = dp(10)
                })
                addView(TextView(this@MainActivity).apply {
                    text = getString(R.string.status_subtitle_waiting)
                    textSize = 11.5f
                    typeface = pixelTypeface(false)
                    setTextColor(Color.argb(235, 253, 211, 102))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            })
        }

        return container
    }

    private fun buildStatsStrip(): View {
        val blurOk = BlurHelper.isCrossWindowBlurAvailable(window)
        val tripped = CrashGuard.isTripped()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val blurTile = makeStatTile(
            label = if (isAr) "الضبابية" else "BLUR",
            value = if (blurOk) (if (isAr) "مدعوم" else "ON") else (if (isAr) "بديل" else "FALLBACK"),
            accent = if (blurOk) color(R.color.accent_cyan) else color(R.color.text_secondary)
        ).first

        val guardTile = makeStatTile(
            label = if (isAr) "الحارس" else "GUARD",
            value = if (tripped) (if (isAr) "موقوف" else "TRIP") else (if (isAr) "سليم" else "OK"),
            accent = if (tripped) color(R.color.status_danger) else color(R.color.status_active)
        ).first

        val (sideTile, sideValView) = makeStatTile(
            label = if (isAr) "الجهة" else "SIDE",
            value = sideShortLabel(config.side),
            accent = color(R.color.accent_violet)
        )
        sideStatValue = sideValView

        row.addView(blurTile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(5)
        })
        row.addView(guardTile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
        row.addView(sideTile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(5)
        })
        return row
    }

    private fun sideShortLabel(side: PanelSide): String = when (side) {
        PanelSide.RIGHT -> if (isAr) "يمين" else "RIGHT"
        PanelSide.LEFT -> if (isAr) "يسار" else "LEFT"
    }

    private fun makeStatTile(label: String, value: String, accent: Int): Pair<LinearLayout, TextView> {
        val valueTv = TextView(this).apply {
            text = value
            textSize = 13f
            letterSpacing = 0.04f
            typeface = pixelTypeface(true)
            setTextColor(accent)
        }
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.rgb(22, 24, 37),
                    Color.rgb(15, 16, 25)
                )
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(34, 255, 255, 255))
            }
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 9.5f
                letterSpacing = 0.08f
                typeface = pixelTypeface(false)
                setTextColor(color(R.color.text_secondary))
            })
            addView(valueTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }
        return tile to valueTv
    }

    private fun buildPreviewCard(): View {
        return makeGlassCard(paddingV = 14, paddingH = 14).apply {
            val headerRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), dp(10))
            }
            headerRow.addView(TextView(this@MainActivity).apply {
                text = getString(R.string.preview_title)
                textSize = 15f
                typeface = pixelTypeface(true)
                setTextColor(color(R.color.text_primary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            headerRow.addView(TextView(this@MainActivity).apply {
                text = if (isAr) "حي" else "LIVE STUDIO"
                textSize = 9.5f
                letterSpacing = 0.08f
                typeface = pixelTypeface(true)
                setTextColor(color(R.color.accent_cyan))
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.argb(30, 79, 227, 193))
                    setStroke(dp(1), Color.argb(72, 79, 227, 193))
                }
            })
            addView(headerRow)

            val stage = StudioStageView(this@MainActivity).apply {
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
                textSize = 11f
                typeface = pixelTypeface(false)
                gravity = Gravity.CENTER
                setTextColor(Color.argb(175, 175, 180, 210))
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
            lateinit var speedControl: SliderHandle
            lateinit var staggerControl: SliderHandle
            lateinit var slideControl: SliderHandle
            lateinit var elasticStrengthControl: SliderHandle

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
                subtitle = if (isAr) "يتحكم بسرعة استجابة النابض" else "Controls spring response speed",
                from = 180f, to = 1200f, initial = config.stiffness,
                formatter = { it.toInt().toString() }
            ) { v ->
                updateConfig { it.copy(stiffness = v) }
            }
            addDivider(this)
            dampingControl = addSliderRow(
                this,
                getString(R.string.label_damping),
                subtitle = if (isAr) "قيمة أقل = ارتداد ومرونة أعلى" else "Lower value = more playful bounce",
                from = 0.35f, to = 1.0f, initial = config.dampingRatio,
                formatter = { String.format(Locale.US, "%.2f", it) }
            ) { v ->
                updateConfig { it.copy(dampingRatio = v) }
            }
            addDivider(this)
            speedControl = addSliderRow(
                this,
                getString(R.string.label_enter_exit_speed),
                subtitle = if (isAr) "سرعة حركة الدخول والاختفاء" else "Speed multiplier for appear & dismiss",
                from = 0.5f, to = 2.0f, initial = config.enterExitSpeed,
                formatter = { String.format(Locale.US, "%.1f×", it) }
            ) { v ->
                updateConfig { it.copy(enterExitSpeed = v) }
            }
            addDivider(this)
            staggerControl = addSliderRow(
                this,
                getString(R.string.label_stagger_delay),
                subtitle = if (isAr) "الفارق الزمني بين نزول العناصر (0 = دفعة واحدة)" else "Delay between items cascading in/out",
                from = 0f, to = 80f, initial = config.staggerDelayMs.toFloat(),
                formatter = { "${it.toInt()} ms" }
            ) { v ->
                updateConfig { it.copy(staggerDelayMs = v.toInt()) }
            }
            addDivider(this)
            slideControl = addSliderRow(
                this,
                getString(R.string.label_edge_slide),
                subtitle = if (isAr) "المسافة التي تنزلق منها اللوحة من الحافة" else "Travel distance from the screen edge",
                from = 0f, to = 80f, initial = config.edgeSlideDp.toFloat(),
                formatter = { "${it.toInt()} dp" }
            ) { v ->
                updateConfig { it.copy(edgeSlideDp = v.toInt()) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_elastic),
                subtitle = if (isAr) "تمدد ناعم عند تجاوز 0% أو 100%" else "Rubber-band stretch past min/max",
                initial = config.elasticStretch
            ) { on ->
                updateConfig { it.copy(elasticStretch = on) }
            }
            addDivider(this)
            elasticStrengthControl = addSliderRow(
                this,
                getString(R.string.label_elastic_strength),
                subtitle = if (isAr) "شدة التمدد المطاطي عند السحب للحافة" else "Strength of overscroll stretch",
                from = 0.2f, to = 2.0f, initial = config.elasticStrength,
                formatter = { String.format(Locale.US, "%.1f×", it) }
            ) { v ->
                updateConfig { it.copy(elasticStrength = v) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_liquid_wave),
                subtitle = if (isAr) "تموّج السائل والهالة المضيئة عند التغيير" else "Undulating Bezier wave & mist glow",
                initial = config.liquidWaveEnabled
            ) { on ->
                updateConfig { it.copy(liquidWaveEnabled = on) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_sparkles),
                subtitle = if (isAr) "جزيئات مضيئة صغيرة تصعد أثناء السحب" else "Micro-sparkle particles while adjusting",
                initial = config.sparklesEnabled
            ) { on ->
                updateConfig { it.copy(sparklesEnabled = on) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_shimmer),
                subtitle = if (isAr) "إضاءة زجاجية تتبع حركة الإصبع" else "Glass highlight follows touch drag",
                initial = config.specularShimmer
            ) { on ->
                updateConfig { it.copy(specularShimmer = on) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_haptics),
                subtitle = if (isAr) "نبضات اهتزاز خفيفة مع درجات الصوت" else "Subtle tactile tick on volume steps",
                initial = config.hapticsEnabled
            ) { on ->
                updateConfig { it.copy(hapticsEnabled = on) }
            }
            addDivider(this)
            addView(
                styledButton(getString(R.string.btn_reset_anim), style = BtnStyle.GLASS) {
                    val def = VolumeConfig()
                    updateConfig {
                        it.copy(
                            preset = def.preset,
                            stiffness = def.stiffness,
                            dampingRatio = def.dampingRatio,
                            elasticStretch = def.elasticStretch,
                            elasticStrength = def.elasticStrength,
                            specularShimmer = def.specularShimmer,
                            hapticsEnabled = def.hapticsEnabled,
                            enterExitSpeed = def.enterExitSpeed,
                            staggerDelayMs = def.staggerDelayMs,
                            edgeSlideDp = def.edgeSlideDp,
                            liquidWaveEnabled = def.liquidWaveEnabled,
                            sparklesEnabled = def.sparklesEnabled,
                            morphStiffness = def.morphStiffness,
                            morphDamping = def.morphDamping,
                            morphStartScaleX = def.morphStartScaleX,
                            morphStartScaleY = def.morphStartScaleY,
                            expandAnimationStyle = def.expandAnimationStyle
                        )
                    }
                    toast(getString(R.string.toast_anim_reset))
                    recreate()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
            )
        }
    }

    private fun buildMorphCard(): View {
        return makeGlassCard().apply {
            val styleButton = styledButton(
                expandAnimationStyleLabel(config.expandAnimationStyle),
                style = BtnStyle.GLASS
            ) {}
            styleButton.setOnClickListener {
                if (config.hapticsEnabled) {
                    styleButton.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                val styles = ExpandAnimationStyle.entries
                val labels = styles.map(::expandAnimationStyleLabel).toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.label_expand_animation)
                    .setSingleChoiceItems(labels, styles.indexOf(config.expandAnimationStyle)) { dialog, which ->
                        val style = styles[which]
                        updateConfig { it.copy(expandAnimationStyle = style) }
                        dialog.dismiss()
                        styleButton.text = expandAnimationStyleLabel(style)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.label_expand_animation)
                textSize = 13.5f
                typeface = pixelTypeface(true)
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(2), 0, dp(8))
            })
            addView(styleButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_morph_stiffness),
                subtitle = if (isAr) "سرعة انتقال اللوحة من الشكل المصغّر إلى الموسّع" else "Spring speed from compact (1) to expanded (2)",
                from = 180f, to = 800f, initial = config.morphStiffness,
                formatter = { it.toInt().toString() }
            ) { v ->
                updateConfig { it.copy(morphStiffness = v) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_morph_damping),
                subtitle = if (isAr) "قيمة أقل = ارتداد أكثر عند الفتح والإغلاق" else "Lower value = more bounce on expand/collapse",
                from = 0.45f, to = 1.0f, initial = config.morphDamping,
                formatter = { String.format(Locale.US, "%.2f", it) }
            ) { v ->
                updateConfig { it.copy(morphDamping = v) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_morph_scale_x),
                subtitle = if (isAr) "نسبة العرض التي يبدأ منها توسّع البطاقة" else "Starting card width when expanding",
                from = 0.45f, to = 0.95f, initial = config.morphStartScaleX,
                formatter = { "${(it * 100).toInt()}%" }
            ) { v ->
                updateConfig { it.copy(morphStartScaleX = v) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_morph_scale_y),
                subtitle = if (isAr) "نسبة الارتفاع التي يبدأ منها توسّع البطاقة" else "Starting card height when expanding",
                from = 0.70f, to = 1.0f, initial = config.morphStartScaleY,
                formatter = { "${(it * 100).toInt()}%" }
            ) { v ->
                updateConfig { it.copy(morphStartScaleY = v) }
            }
            addView(
                styledButton(getString(R.string.btn_expand_preview), style = BtnStyle.PRIMARY) {
                    previewPanel.visibility = View.VISIBLE
                    previewPanel.toggleExpanded()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            )
        }
    }

    private fun expandAnimationStyleLabel(style: ExpandAnimationStyle): String = when (style) {
        ExpandAnimationStyle.SPATIAL_MORPH -> getString(R.string.expand_style_spatial_morph)
        ExpandAnimationStyle.GLASS_UNFOLD -> getString(R.string.expand_style_glass_unfold)
        ExpandAnimationStyle.ELASTIC_SHEET -> getString(R.string.expand_style_elastic_sheet)
        ExpandAnimationStyle.RADIAL_BLOOM -> getString(R.string.expand_style_radial_bloom)
        ExpandAnimationStyle.MOMENTUM_RAIL -> getString(R.string.expand_style_momentum_rail)
    }

    private fun buildGlassCard(): View {
        return makeGlassCard().apply {
            addSliderRow(
                this,
                getString(R.string.label_blur),
                subtitle = if (isAr) "شدة ضبابية الخلفية (إن كان مدعوماً)" else "Background blur intensity when supported",
                from = 0f, to = 120f, initial = config.blurRadiusPx.toFloat(),
                formatter = { "${it.toInt()} px" }
            ) { v ->
                updateConfig { it.copy(blurRadiusPx = v.toInt()) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_opacity),
                subtitle = if (isAr) "كثافة طبقة الزجاج الداكنة" else "Density of the frosted glass shell",
                from = 30f, to = 100f, initial = config.opacityPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v ->
                updateConfig { it.copy(opacityPercent = v.toInt()) }
            }
            addDivider(this)

            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.label_side)
                textSize = 13.5f
                typeface = pixelTypeface(true)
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
                sideStatValue?.text = sideShortLabel(side)
                previewPanel.animateIn()
            }
            addView(sideGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
            addDivider(this)

            addSliderRow(
                this,
                getString(R.string.label_height),
                subtitle = if (isAr) "موقع اللوحة عمودياً على الحافة" else "Vertical anchor along screen edge",
                from = 20f, to = 80f, initial = config.verticalPositionPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v ->
                updateConfig { it.copy(verticalPositionPercent = v.toInt()) }
            }
            addDivider(this)
            addSliderRow(
                this,
                getString(R.string.label_timeout),
                subtitle = if (isAr) "الوقت قبل اختفاء اللوحة تلقائياً" else "Delay before panel auto-dismisses",
                from = 1500f, to = 8000f, initial = config.timeoutMs.toFloat(),
                formatter = { String.format(Locale.US, "%.1fs", it / 1000f) }
            ) { v ->
                updateConfig { it.copy(timeoutMs = v.toInt()) }
            }
        }
    }

    private fun buildFeaturesCard(): View {
        return makeGlassCard().apply {
            addSwitchRow(
                this,
                getString(R.string.label_enable_module),
                subtitle = if (isAr) "تشغيل أو إيقاف اللوحة الزجاجية مؤقتاً" else "Toggle Glass Volume overlay on or off",
                initial = config.enabled
            ) { on ->
                updateConfig { it.copy(enabled = on) }
            }
            addDivider(this)
            addSwitchRow(
                this,
                getString(R.string.label_keys_system),
                subtitle = if (isAr) "توجيه أزرار الصوت إلى قناة النظام دائماً" else "Force hardware keys to control System stream",
                initial = config.keysAlwaysSystem
            ) { on ->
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
                text = if (isAr) "آمن للروت المؤقت — بدون إعادة تشغيل كاملة" else "TEMP-ROOT SAFE · NO FULL REBOOT"
                textSize = 10f
                letterSpacing = 0.05f
                typeface = pixelTypeface(false)
                gravity = Gravity.CENTER
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(8), 0, dp(12))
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

    private fun sectionHeader(title: String, accentColor: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(accentColor)
                }
            }, LinearLayout.LayoutParams(dp(4), dp(14)).apply {
                marginEnd = dp(8)
            })
            addView(TextView(this@MainActivity).apply {
                text = title.uppercase(Locale.getDefault())
                textSize = 11.5f
                letterSpacing = 0.09f
                typeface = pixelTypeface(true)
                setTextColor(Color.argb(225, 225, 225, 245))
            })
        }
    }

    private fun makeGlassCard(paddingV: Int = 15, paddingH: Int = 16): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(paddingH), dp(paddingV), dp(paddingH), dp(paddingV))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.rgb(22, 24, 38),
                    Color.rgb(15, 16, 26)
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(38, 255, 255, 255))
            }
        }
    }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(View(this).apply {
            setBackgroundColor(Color.argb(18, 255, 255, 255))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        label: String,
        subtitle: String? = null,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(this).apply {
            text = label
            textSize = 13.5f
            typeface = pixelTypeface(true)
            setTextColor(color(R.color.text_primary))
        })
        if (!subtitle.isNullOrEmpty()) {
            textCol.addView(TextView(this).apply {
                text = subtitle
                textSize = 10.5f
                typeface = pixelTypeface(false)
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })
        row.addView(Switch(this).apply {
            isChecked = initial
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, Color.rgb(200, 204, 224))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.accent_violet), Color.argb(145, 52, 54, 76))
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
        subtitle: String? = null,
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
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(this).apply {
            text = label
            textSize = 13.5f
            typeface = pixelTypeface(true)
            setTextColor(color(R.color.text_primary))
        })
        if (!subtitle.isNullOrEmpty()) {
            textCol.addView(TextView(this).apply {
                text = subtitle
                textSize = 10.5f
                typeface = pixelTypeface(false)
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(1), 0, 0)
            })
        }
        header.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })

        val valueChip = TextView(this).apply {
            text = formatter(initial.coerceIn(from, to))
            textSize = 11.5f
            typeface = pixelTypeface(true)
            setTextColor(color(R.color.accent_cyan))
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.argb(26, 79, 227, 193))
                setStroke(dp(1), Color.argb(60, 79, 227, 193))
            }
        }
        header.addView(valueChip)
        parent.addView(header)

        // Sleek track + pixel-accent thumb
        val trackBg = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(Color.argb(40, 255, 255, 255))
        }
        val trackFill = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.rgb(124, 92, 252), Color.rgb(79, 227, 193))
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
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setSize(dp(16), dp(16))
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
            textSize = 12.5f
            letterSpacing = 0.02f
            typeface = pixelTypeface(true)
            minHeight = dp(44)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            stateListAnimator = null
            when (style) {
                BtnStyle.PRIMARY -> {
                    setTextColor(Color.rgb(12, 13, 24))
                    background = createPillRipple(
                        fillDrawable = GradientDrawable().apply {
                            cornerRadius = dp(14).toFloat()
                            setColor(Color.WHITE)
                        },
                        radiusDp = 14
                    )
                }
                BtnStyle.ACCENT_GRADIENT -> {
                    setTextColor(Color.WHITE)
                    background = createPillRipple(
                        fillDrawable = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(Color.rgb(132, 98, 255), Color.rgb(66, 178, 200))
                        ).apply {
                            cornerRadius = dp(14).toFloat()
                            setStroke(dp(1), Color.argb(72, 255, 255, 255))
                        },
                        radiusDp = 14
                    )
                }
                BtnStyle.GLASS -> {
                    setTextColor(color(R.color.text_primary))
                    background = createPillRipple(
                        fillDrawable = GradientDrawable().apply {
                            cornerRadius = dp(14).toFloat()
                            setColor(Color.argb(24, 255, 255, 255))
                            setStroke(dp(1), Color.argb(42, 255, 255, 255))
                        },
                        radiusDp = 14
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
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(140, 8, 9, 16))
                setStroke(dp(1), Color.argb(28, 255, 255, 255))
            }
        }
        val buttons = mutableListOf<Pair<T, Button>>()
        fun refresh(active: T) {
            buttons.forEach { (value, btn) ->
                val isSel = value == active
                btn.setTextColor(if (isSel) Color.rgb(12, 13, 24) else color(R.color.text_secondary))
                btn.typeface = pixelTypeface(isSel)
                btn.background = if (isSel) {
                    GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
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
                textSize = 12f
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

    private fun createPillRipple(fillDrawable: GradientDrawable, radiusDp: Int = 99): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(55, 255, 255, 255)), fillDrawable, mask)
    }

    private fun spacer(dpHeight: Int): View =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(dpHeight)) }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun color(resId: Int): Int = getColor(resId)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Subtle ambient aurora glow + crisp micro-dot grid behind the top header. */
    private class AmbientBackdropView(context: Context) : View(context) {
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(26, 200, 210, 255)
        }
        private var lastW = 0
        private var lastH = 0

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            if (width != lastW || height != lastH) {
                lastW = width
                lastH = height
                glowPaint.shader = RadialGradient(
                    width * 0.5f,
                    height * 0.08f,
                    width * 0.95f,
                    intArrayOf(
                        Color.argb(78, 124, 92, 252),
                        Color.argb(34, 52, 180, 175),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.44f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)

            val step = (20f * resources.displayMetrics.density).coerceAtLeast(18f)
            var y = step * 0.5f
            while (y < height * 0.85f) {
                val fade = (1f - (y / (height * 0.85f))).coerceIn(0f, 1f)
                dotPaint.alpha = (26f * fade).toInt()
                var x = step * 0.5f
                while (x < width) {
                    canvas.drawRect(x - 1f, y - 1f, x + 1f, y + 1f, dotPaint)
                    x += step
                }
                y += step
            }
        }
    }

    /** Crisp 3-bar pixel volume emblem for the hero header. */
    private class PixelEmblemView(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            val bw = 4.5f * d
            val gap = 3.5f * d
            val totalW = bw * 3 + gap * 2
            val startX = (width - totalW) * 0.5f
            val baseBottom = height * 0.72f
            val heights = floatArrayOf(height * 0.22f, height * 0.44f, height * 0.32f)
            for (i in 0..2) {
                val left = startX + i * (bw + gap)
                val top = baseBottom - heights[i]
                canvas.drawRoundRect(left, top, left + bw, baseBottom, 1.2f * d, 1.2f * d, barPaint)
            }
        }
    }

    /** Live preview stage with studio gradient and delicate pixel grid. */
    private class StudioStageView(context: Context) : FrameLayout(context) {
        private val bgDrawable = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.rgb(34, 22, 76),
                Color.rgb(14, 16, 32),
                Color.rgb(14, 48, 56)
            )
        ).apply {
            cornerRadius = 20f * context.resources.displayMetrics.density
            setStroke((1f * context.resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.argb(46, 255, 255, 255))
        }
        private val gridPaint = Paint().apply {
            color = Color.argb(14, 255, 255, 255)
            strokeWidth = 1f
        }

        init {
            background = bgDrawable
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val step = (24f * resources.displayMetrics.density).coerceAtLeast(24f)
            var x = step
            while (x < width) {
                canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
                x += step
            }
            var y = step
            while (y < height) {
                canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
                y += step
            }
        }
    }
}
