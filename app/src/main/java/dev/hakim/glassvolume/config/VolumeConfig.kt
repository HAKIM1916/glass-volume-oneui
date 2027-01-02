package dev.hakim.glassvolume.config

import android.content.Context
import android.content.SharedPreferences

enum class AnimationPreset(val stiffness: Float, val dampingRatio: Float) {
    FLUID(stiffness = 380f, dampingRatio = 0.72f),
    SNAPPY(stiffness = 780f, dampingRatio = 0.86f),
    BOUNCY(stiffness = 320f, dampingRatio = 0.50f);

    companion object {
        fun fromName(name: String?): AnimationPreset =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: FLUID
    }
}

enum class PanelSide {
    RIGHT, LEFT;

    companion object {
        fun fromName(name: String?): PanelSide =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: RIGHT
    }
}

enum class ExpandAnimationStyle {
    SPATIAL_MORPH,
    GLASS_UNFOLD,
    ELASTIC_SHEET,
    RADIAL_BLOOM,
    MOMENTUM_RAIL;

    companion object {
        fun fromName(name: String?): ExpandAnimationStyle =
            when (name?.uppercase()) {
                "MORPH", "SPATIAL_MORPH" -> SPATIAL_MORPH
                "RIPPLE_CASCADE", "GLASS_UNFOLD" -> GLASS_UNFOLD
                "ACCORDION", "ELASTIC_SHEET" -> ELASTIC_SHEET
                "FAN_OUT", "RADIAL_BLOOM" -> RADIAL_BLOOM
                "SOFT_POP", "MOMENTUM_RAIL" -> MOMENTUM_RAIL
                else -> SPATIAL_MORPH
            }
    }
}

data class VolumeConfig(
    val enabled: Boolean = true,
    val preset: AnimationPreset = AnimationPreset.FLUID,
    val stiffness: Float = AnimationPreset.FLUID.stiffness,
    val dampingRatio: Float = AnimationPreset.FLUID.dampingRatio,
    val elasticStretch: Boolean = true,
    val elasticStrength: Float = 1.0f,
    val specularShimmer: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val enterExitSpeed: Float = 1.0f,
    val staggerDelayMs: Int = 38,
    val edgeSlideDp: Int = 44,
    val liquidWaveEnabled: Boolean = true,
    val sparklesEnabled: Boolean = true,
    val morphStiffness: Float = 320f,
    val morphDamping: Float = 0.82f,
    val morphStartScaleX: Float = 0.64f,
    val morphStartScaleY: Float = 0.94f,
    val expandAnimationStyle: ExpandAnimationStyle = ExpandAnimationStyle.SPATIAL_MORPH,
    val blurRadiusPx: Int = 56,
    val opacityPercent: Int = 78,
    val side: PanelSide = PanelSide.RIGHT,
    val verticalPositionPercent: Int = 46,
    val timeoutMs: Int = 3500,
    val keysAlwaysSystem: Boolean = false
) {
    fun saveTo(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_PRESET, preset.name)
            .putFloat(KEY_STIFFNESS, stiffness)
            .putFloat(KEY_DAMPING, dampingRatio)
            .putBoolean(KEY_ELASTIC, elasticStretch)
            .putFloat(KEY_ELASTIC_STRENGTH, elasticStrength)
            .putBoolean(KEY_SHIMMER, specularShimmer)
            .putBoolean(KEY_HAPTICS, hapticsEnabled)
            .putFloat(KEY_ENTER_EXIT_SPEED, enterExitSpeed)
            .putInt(KEY_STAGGER_MS, staggerDelayMs)
            .putInt(KEY_EDGE_SLIDE_DP, edgeSlideDp)
            .putBoolean(KEY_LIQUID_WAVE, liquidWaveEnabled)
            .putBoolean(KEY_SPARKLES, sparklesEnabled)
            .putFloat(KEY_MORPH_STIFFNESS, morphStiffness)
            .putFloat(KEY_MORPH_DAMPING, morphDamping)
            .putFloat(KEY_MORPH_START_SCALE_X, morphStartScaleX)
            .putFloat(KEY_MORPH_START_SCALE_Y, morphStartScaleY)
            .putString(KEY_EXPAND_ANIMATION_STYLE, expandAnimationStyle.name)
            .putInt(KEY_BLUR, blurRadiusPx)
            .putInt(KEY_OPACITY, opacityPercent)
            .putString(KEY_SIDE, side.name)
            .putInt(KEY_HEIGHT, verticalPositionPercent)
            .putInt(KEY_TIMEOUT, timeoutMs)
            .putBoolean(KEY_KEYS_SYSTEM, keysAlwaysSystem)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "glass_volume_prefs"
        const val PKG_NAME = "dev.hakim.glassvolume"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_PRESET = "preset"
        private const val KEY_STIFFNESS = "stiffness"
        private const val KEY_DAMPING = "damping"
        private const val KEY_ELASTIC = "elastic"
        private const val KEY_ELASTIC_STRENGTH = "elastic_strength"
        private const val KEY_SHIMMER = "shimmer"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_ENTER_EXIT_SPEED = "enter_exit_speed"
        private const val KEY_STAGGER_MS = "stagger_ms"
        private const val KEY_EDGE_SLIDE_DP = "edge_slide_dp"
        private const val KEY_LIQUID_WAVE = "liquid_wave"
        private const val KEY_SPARKLES = "sparkles"
        private const val KEY_MORPH_STIFFNESS = "morph_stiffness"
        private const val KEY_MORPH_DAMPING = "morph_damping"
        private const val KEY_MORPH_START_SCALE_X = "morph_start_scale_x"
        private const val KEY_MORPH_START_SCALE_Y = "morph_start_scale_y"
        private const val KEY_EXPAND_ANIMATION_STYLE = "expand_animation_style"
        private const val KEY_BLUR = "blur"
        private const val KEY_OPACITY = "opacity"
        private const val KEY_SIDE = "side"
        private const val KEY_HEIGHT = "height"
        private const val KEY_TIMEOUT = "timeout"
        private const val KEY_KEYS_SYSTEM = "keys_system"

        @Suppress("DEPRECATION")
        fun getAppPrefs(context: Context): SharedPreferences {
            return try {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
            } catch (_: SecurityException) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
        }

        fun loadFrom(prefs: SharedPreferences): VolumeConfig {
            val preset = AnimationPreset.fromName(prefs.getString(KEY_PRESET, AnimationPreset.FLUID.name))
            return VolumeConfig(
                enabled = prefs.getBoolean(KEY_ENABLED, true),
                preset = preset,
                stiffness = prefs.getFloat(KEY_STIFFNESS, preset.stiffness).coerceIn(180f, 1200f),
                dampingRatio = prefs.getFloat(KEY_DAMPING, preset.dampingRatio).coerceIn(0.35f, 1.0f),
                elasticStretch = prefs.getBoolean(KEY_ELASTIC, true),
                elasticStrength = prefs.getFloat(KEY_ELASTIC_STRENGTH, 1.0f).coerceIn(0.2f, 2.0f),
                specularShimmer = prefs.getBoolean(KEY_SHIMMER, true),
                hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
                enterExitSpeed = prefs.getFloat(KEY_ENTER_EXIT_SPEED, 1.0f).coerceIn(0.5f, 2.0f),
                staggerDelayMs = prefs.getInt(KEY_STAGGER_MS, 38).coerceIn(0, 80),
                edgeSlideDp = prefs.getInt(KEY_EDGE_SLIDE_DP, 44).coerceIn(0, 80),
                liquidWaveEnabled = prefs.getBoolean(KEY_LIQUID_WAVE, true),
                sparklesEnabled = prefs.getBoolean(KEY_SPARKLES, true),
                morphStiffness = prefs.getFloat(KEY_MORPH_STIFFNESS, 320f).coerceIn(180f, 800f),
                morphDamping = prefs.getFloat(KEY_MORPH_DAMPING, 0.82f).coerceIn(0.45f, 1.0f),
                morphStartScaleX = prefs.getFloat(KEY_MORPH_START_SCALE_X, 0.64f).coerceIn(0.45f, 0.95f),
                morphStartScaleY = prefs.getFloat(KEY_MORPH_START_SCALE_Y, 0.94f).coerceIn(0.70f, 1.0f),
                expandAnimationStyle = ExpandAnimationStyle.fromName(prefs.getString(KEY_EXPAND_ANIMATION_STYLE, null)),
                blurRadiusPx = prefs.getInt(KEY_BLUR, 56).coerceIn(0, 120),
                opacityPercent = prefs.getInt(KEY_OPACITY, 78).coerceIn(30, 100),
                side = PanelSide.fromName(prefs.getString(KEY_SIDE, PanelSide.RIGHT.name)),
                verticalPositionPercent = prefs.getInt(KEY_HEIGHT, 46).coerceIn(20, 80),
                timeoutMs = prefs.getInt(KEY_TIMEOUT, 3500).coerceIn(1500, 8000),
                keysAlwaysSystem = prefs.getBoolean(KEY_KEYS_SYSTEM, false)
            )
        }
    }
}
