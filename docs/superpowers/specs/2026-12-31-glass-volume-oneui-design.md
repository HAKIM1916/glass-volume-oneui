# Glass Volume OneUI — Design Doc

## Intent & Why
Provide a standalone, open-source, animation-focused **Glass Volume Panel** module for **Samsung Galaxy S23 (`SM-S911B`)** running **One UI 9 (Android 17)**, inspired by the standalone volume panel experience while written completely from scratch. Built specifically with **temporary root** workflows in mind (apply changes and reload via `SystemUI` restart without requiring a full device reboot).

## Goals
1. Replace the stock Samsung volume panel inside `com.android.systemui` using an LSPosed module (Approach 1).
2. Deliver fluid, physics-based **spring animations**:
   - Slide-in / slide-out with configurable spring preset (`Fluid`, `Snappy`, `Bouncy`).
   - Elastic rubber-band squash & stretch when dragging past 0% / 100%.
   - Specular glass edge highlight tracking touch + dynamic icon tint inversion over the white liquid fill.
   - Smooth spring morph between compact pill and expanded multi-stream panel.
   - Staggered spring entrance for ringer pill, DND toggle, and up to 4 per-app volume sliders.
3. Live blur via `BackgroundBlurDrawable` / `Window.setBackgroundBlurRadius` with automatic dense frosted glass fallback if Samsung rejects blur.
4. Temp-root resilience:
   - **Crash Guard** auto-disables the hook after 3 rapid SystemUI crashes and restores stock Samsung volume UI.
   - One-tap **Restart SystemUI** (`su -c "killall com.android.systemui"`) instead of full reboot.
   - Built-in **Diagnostics Report** for easy debugging across One UI 9 builds.
5. Full **Arabic & English** Material 3 settings app with an **interactive live preview** of the exact spring-physics volume panel.

## Non-Goals
- No Control Centre, Notification shade glass, Dynamic Island, or Home Screen folder/widget hooks.
- No closed-source code or assets copied from `AurelioMo/veilo`.

## Anti-Goals
- Bootlooping or crashing `com.android.systemui` with no automatic recovery.
- Requiring a full reboot to tweak blur, opacity, side, height, or spring animation feel.

## Constraints
- Target: Samsung Galaxy S23, One UI 9 (Android 17), temporary root + LSPosed.
- Min SDK: 33 (Android 13), Compile/Target SDK: 36 (available in build environment, forward-compatible with Android 17).
- Compile-only Xposed API (`de.robv.android.xposed:api:82`) with reflection-based One UI 9 hook layer and zero compile-time dependency on hidden Samsung framework JARs.

## Approaches Considered
1. **Pure LSPosed module inside `SystemUI` (Chosen):** Renders the glass panel natively in `com.android.systemui`, best animation smoothness, real live blur, lock-screen support, and Crash Guard safety.
2. **Hybrid LSPosed hook + separate Overlay Service:** Smaller hook surface, but higher IPC latency, weaker lock-screen compatibility, and less consistent live blur.

## Builder Decisions (Calls Made)
- Package ID: `dev.hakim.glassvolume`.
- Signing: Deterministic debug/release keystore generated in Gradle build so the published GitHub Release APK is cleanly installable right away.
- Settings transport: Shared JSON file in world-readable/device-encrypted app storage with `XSharedPreferences` fallback so tweaks apply live.
- Per-app volume: Reflectively queries `AudioManager` / `MediaSessionManager` active playback configs and `setAppVolume` / `AudioPlaybackConfiguration` with safe fallback to showing active apps gracefully.
