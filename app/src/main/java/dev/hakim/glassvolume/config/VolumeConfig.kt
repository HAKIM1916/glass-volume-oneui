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

enum class ExpandAnimationStyle {
    GLASS_MORPH,
    LIQUID_SPRING,
    WATERFALL,
    SCALE_BLOOM,
    SILK_SLIDE;

    companion object {
        fun fromName(name: String?): ExpandAnimationStyle =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: GLASS_MORPH
    }
}

enum class PanelSide {
    RIGHT, LEFT;

    companion object {
        fun fromName(name: String?): PanelSide =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: RIGHT
    }
}

data class VolumeConfig(
    val enabled: Boolean = true,
    val preset: AnimationPreset = AnimationPreset.FLUID,
    val expandStyle: ExpandAnimationStyle = ExpandAnimationStyle.GLASS_MORPH,
    val stiffness: Float = AnimationPreset.FLUID.stiffness,
    val dampingRatio: Float = AnimationPreset.FLUID.dampingRatio,
    val elasticStretch: Boolean = true,
    val specularShimmer: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val blurRadiusPx: Int = 56,
    val opacityPercent: Int = 78,
    val side: PanelSide = PanelSide.RIGHT,
    val verticalPositionPercent: Int = 46,
    val timeoutMs: Int = 3500,
    val keysAlwaysSystem: Boolean = false,
    val perAppVolume: Boolean = true
) {
    fun saveTo(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_PRESET, preset.name)
            .putString(KEY_EXPAND_STYLE, expandStyle.name)
            .putFloat(KEY_STIFFNESS, stiffness)
            .putFloat(KEY_DAMPING, dampingRatio)
            .putBoolean(KEY_ELASTIC, elasticStretch)
            .putBoolean(KEY_SHIMMER, specularShimmer)
            .putBoolean(KEY_HAPTICS, hapticsEnabled)
            .putInt(KEY_BLUR, blurRadiusPx)
            .putInt(KEY_OPACITY, opacityPercent)
            .putString(KEY_SIDE, side.name)
            .putInt(KEY_HEIGHT, verticalPositionPercent)
            .putInt(KEY_TIMEOUT, timeoutMs)
            .putBoolean(KEY_KEYS_SYSTEM, keysAlwaysSystem)
            .putBoolean(KEY_PER_APP, perAppVolume)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "glass_volume_prefs"
        const val PKG_NAME = "dev.hakim.glassvolume"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_PRESET = "preset"
        private const val KEY_EXPAND_STYLE = "expand_style"
        private const val KEY_STIFFNESS = "stiffness"
        private const val KEY_DAMPING = "damping"
        private const val KEY_ELASTIC = "elastic"
        private const val KEY_SHIMMER = "shimmer"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_BLUR = "blur"
        private const val KEY_OPACITY = "opacity"
        private const val KEY_SIDE = "side"
        private const val KEY_HEIGHT = "height"
        private const val KEY_TIMEOUT = "timeout"
        private const val KEY_KEYS_SYSTEM = "keys_system"
        private const val KEY_PER_APP = "per_app"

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
                expandStyle = ExpandAnimationStyle.fromName(
                    prefs.getString(KEY_EXPAND_STYLE, ExpandAnimationStyle.GLASS_MORPH.name)
                ),
                stiffness = prefs.getFloat(KEY_STIFFNESS, preset.stiffness).coerceIn(180f, 1200f),
                dampingRatio = prefs.getFloat(KEY_DAMPING, preset.dampingRatio).coerceIn(0.35f, 1.0f),
                elasticStretch = prefs.getBoolean(KEY_ELASTIC, true),
                specularShimmer = prefs.getBoolean(KEY_SHIMMER, true),
                hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
                blurRadiusPx = prefs.getInt(KEY_BLUR, 56).coerceIn(0, 120),
                opacityPercent = prefs.getInt(KEY_OPACITY, 78).coerceIn(30, 100),
                side = PanelSide.fromName(prefs.getString(KEY_SIDE, PanelSide.RIGHT.name)),
                verticalPositionPercent = prefs.getInt(KEY_HEIGHT, 46).coerceIn(20, 80),
                timeoutMs = prefs.getInt(KEY_TIMEOUT, 3500).coerceIn(1500, 8000),
                keysAlwaysSystem = prefs.getBoolean(KEY_KEYS_SYSTEM, false),
                perAppVolume = prefs.getBoolean(KEY_PER_APP, true)
            )
        }
    }
}
