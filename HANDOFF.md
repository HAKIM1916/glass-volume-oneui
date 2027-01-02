# HANDOFF — Glass Volume OneUI

## Current State
- Standalone Android + LSPosed module (`dev.hakim.glassvolume`) written from scratch in Kotlin.
- Targets Samsung Galaxy S23 (`SM-S911B`), One UI 9 (Android 17), temporary root + LSPosed (`com.android.systemui` scope).
- Current version: **`v1.4.1` (`versionCode = 141`)**. Pushing the `v1.4.1` tag triggers the GitHub Actions release workflow (`.github/workflows/build.yml`).

## Completed
- **v1.4.1:**
  - Added five selectable compact-to-expanded animations for the four-stream panel: **Liquid Morph**, **Ripple Cascade**, **Glass Accordion**, **Fan-Out**, and **Soft Pop**.
  - Persisted the selected style in shared preferences, added Arabic and English labels, and included the choice in animation reset.
  - Bumped Android version metadata to `1.4.1` / `141`.
- **v1.3.1:**
  - Redesigned the settings app UI (`MainActivity.kt`, `colors.xml`) with a cohesive **Liquid Glass / One UI 9** dark aesthetic while keeping the APK ultra-lightweight (~180 KB, zero AppCompat/Material deps):
    - Subtle top radial aurora glow (`AmbientGlowView`) on obsidian `#07070C`.
    - Compact hero header with live glowing status pill (`Active` / `Waiting`) and contextual setup banner only when waiting.
    - Frosted glass gradient cards with subtle specular borders and hairline row dividers.
    - Live formatted value chips on every slider (`px`, `%`, `s`, float damping) with custom rounded pill tracks and white-ring thumbs.
    - Pill-style segmented controls for animation preset and panel side, tactile press-scale ripple buttons, and a prominent gradient **Restart SystemUI** CTA.
- **v1.3.0:**
  - **Shrunk APK dramatically by removing heavy UI libraries (`app/build.gradle.kts`, `themes.xml`, `MainActivity.kt`):**
    - Removed `androidx.appcompat:appcompat`, `com.google.android.material:material`, and `androidx.core:core-ktx` (keeping only `dynamicanimation:1.0.0` + `compileOnly` Xposed API).
    - Replaced `AppCompatActivity` and Material widgets with styled native Android widgets (`Activity`, `AlertDialog`, `Switch`, `SeekBar`, custom rounded-pill `RippleDrawable` buttons and toggle groups) under `@android:style/Theme.DeviceDefault.NoActionBar`.
  - **Fixed panel occasionally staying stuck on screen (even after screen off/on, seen in `9:15` home/lock screen screenshots):**
    - **Added `Intent.ACTION_SCREEN_OFF` receiver (`VolumeHookEntry.kt`):** Immediately removes the volume overlay when the screen turns off so it can never remain stuck on the lock screen.
    - **Added `finishOnce` + `420ms` safety fallback in `animateOut()` (`GlassVolumePanelView.kt`):** Prevents `isAnimatingOut` from staying permanently `true` if `ViewPropertyAnimator.withEndAction()` is ever dropped or canceled mid-transition.
    - **Made `dismissRunnable` reschedule (`GlassVolumePanelView.kt`):** If `interactingViews` is non-empty when the timeout fires, it reschedules instead of silently dying.
    - **Hardened `removePanel()` (`VolumeHookEntry.kt`, `GlassVolumePanelView.kt`):** Clears `interactingViews` / `isAnimatingOut` via `clearInteractionState()` and falls back to `wm.removeViewImmediate()` if `wm.removeView()` fails.
- **v1.2.9:**
  - Fixed expanded panel close distortion uncovered by `Screen_Recording_20270101_204935_One UI Home_1.mp4`:
    - **Eliminated right-edge slicing during expanded dismiss/open (`GlassVolumePanelView.kt`):** Kept `translationX = 0f` (instead of `direction * dp(32)` / `dp(26)`) so the edge-pivoted card scales and fades cleanly inside `WindowManager` overlay bounds without getting clipped at the screen edge.
    - **Eliminated 1-frame full-opacity flash on teardown (`VolumeHookEntry.kt`):** Hid the panel (`alpha = 0f`, `View.INVISIBLE`) before `wm.removeView()` instead of resetting `alpha = 1f` and transforms prior to removal; restored clean visible state right before `wm.addView()`.
  - Removed the **Active Apps** (per-app volume) feature completely across `GlassVolumePanelView.kt`, `VolumeHookEntry.kt`, `VolumeConfig.kt`, `MainActivity.kt`, and EN/AR `strings.xml`.
- **v1.2.8:**
  - Fixed empty hollow dark box distortion seen at `00:00` of the `v1.2.7` Gallery screen recording (`GlassVolumePanelView.kt`):
    - Root cause: `cardContainer` began fading in at `p = 0.16` while the 4 pills and bottom controls started at `p = 0.22–0.34`, multiplying `cardContainer.alpha * 0f` and displaying an empty translucent rounded rectangle before the pills appeared.
    - Fix: Gave `orderedPills`, `bottomControlsRow`, and `appsRow`/`appsHeader` a `0.68f + 0.32f * lp` base alpha starting earlier (`0.10–0.16`) alongside a tighter handoff (`compactAlpha: 0.00–0.20`, `cardAlpha: 0.14–0.34`, `cardContainer.scaleX: 0.64–1.00`).
- **v1.2.7:**
  - Fixed root causes uncovered by `v1.2.6` screen recording, Gallery screenshot (`Screenshot_20270101_193553_Gallery.jpg`), and Vector logs:
    - **Eliminated double-image ghosting & S-curve border warp on expand/collapse (`GlassVolumePanelView.kt`, `VolumeHookEntry.kt`):** Kept `compactColumn` and `cardContainer` at stable overlay bounds (`View.INVISIBLE` instead of `View.GONE`) using a reflection-guarded `ViewTreeObserver.OnComputeInternalInsetsListener` (`TOUCHABLE_INSETS_REGION`) paired with `FLAG_NOT_TOUCH_MODAL`. The `WindowManager` `TYPE_VOLUME_OVERLAY` surface no longer resizes between compact (`~78dp`) and expanded (`~280dp`) mid-animation, preventing `BLASTBufferQueue` race conditions and `compactColumn` coordinate jumps.
    - **Removed dead/blank alpha frame during morph (`GlassVolumePanelView.kt`):** Tightened handoff windows (`compactAlpha: 0.00–0.26`, `cardAlpha: 0.16–0.42`, `cardContainer.scaleX: 0.56–1.00`) to eliminate the `p = 0.22–0.24` gap where both views were invisible.
    - **Fixed R8 constant-folding of `isModuleActive()` (`MainActivity.kt`):** Switched `fun isModuleActive(): Boolean = false` to read `System.getProperty("dev.hakim.glassvolume.xposed") == "true"` so R8 (`proguard-android-optimize.txt`) cannot fold the call sites to `false` before LSPosed hooks the method.
- **v1.2.6:**
  - Fixed root causes uncovered by device diagnostics (`SM-S911B`, Android 17 SDK 37, `CP2A.260605.016.S911BXXUAGZIF`) and Vector logs:
    - Added process-wide `AtomicBoolean` guards (`systemUiHooked`, `selfHooked`) in `VolumeHookEntry.kt` because Vector invoked `handleLoadPackage` twice in the same `com.android.systemui` process (`PID 19331`), double-hooking `Dialog.show`, `WMG.addView`, `WMG.updateViewLayout`, and `AudioManager.setVolumeController`.
    - Checked `wm.isCrossWindowBlurEnabled` before setting `FLAG_BLUR_BEHIND` / `blurBehindRadius` (diagnostics showed cross-window blur is `false` on this build while `blur=120px` was still being applied).
    - Upgraded expand-from-`GONE` synchronization in `GlassVolumePanelView.kt` to a one-shot `OnLayoutChangeListener` (with `48ms` fallback) so `WindowManager`'s `BLASTBufferQueue` relayout and `pivotX`/`pivotY` settle before `morphSpring` starts.
    - Clamped outer container springs (`slideSpring`, `scaleXSpring`, `scaleYSpring`) to safe bounds (`k: 220–680`, `d: 0.68–0.96`) so extreme user settings (`k=1200, d=0.35`) cannot overshoot and clip against window edges while keeping liquid-level springs fully customizable.
- **v1.2.5:**
  - Fixed transient graphical glitches seen in screen recordings (`GlassVolumePanelView.kt`, `SpringVolumePill.kt`):
    - Eliminated `compactColumn` / `cardContainer` ghost overlap by strictly separating alpha handoff (`compactColumn`: `0.00–0.22`, `cardContainer`: `0.24–0.48`).
    - Waited one layout pass when expanding from `GONE` before starting `morphSpring` so `cardContainer` edge-anchored `pivotX`/`pivotY` are exact on frame 0 (no wrong-edge snap or flash).
    - Stopped toggling `LAYER_TYPE_HARDWARE` and removed redundant `.withLayer()` during `WindowManager` `WRAP_CONTENT` resize/animations to eliminate stale/washed-out GPU texture frames on One UI 9.
    - Removed conflicting `bounceView` `AnimatorSet` on `compactMoreBtn`/`collapseBtn` so buttons don't jump during `morphSpring`.
    - Updated `cancelDismissAndShow()` to restore `cardContainer` cleanly when dismissing while expanded.
    - Cached `LinearGradient` shaders via `Matrix` in `GlassActionButton` and `SpringVolumePill` (eliminating per-frame allocations) and switched `Icon.MOON` cutout to `Path.Op.DIFFERENCE` for a clean crescent.
- **v1.2.4:**
  - Fixed all visual artifacts seen in `v1.2.3` 10fps transition capture (`GlassVolumePanelView.kt`, `VolumeHookEntry.kt`):
    - Eliminated half-sliced pills and bottom buttons caused by `GlassOuterCard`'s moving `clipPath` by keeping `cardContainer` whole (`morphFraction = 1f`) and scaling smoothly (`scaleX 0.42 → 1.0`, `scaleY 0.90 → 1.0`) from the screen edge.
    - Eliminated double-outline ghosting and compact buttons poking above/below the card by separating alpha handoff (`compactColumn`: `0.00–0.24`, `cardContainer`: `0.16–0.42`).
    - Added `6dp` internal overshoot padding on `GlassVolumePanelView` (with `x = 4dp` in `VolumeHookEntry.kt` to preserve screen-edge position) and capped peak spring overshoot scale so card borders never clip against `WindowManager`.
    - Enabled temporary `LAYER_TYPE_HARDWARE` during `morphSpring` only (cleared cleanly in `onMorphSettled()` and `cancelPanelAnimations()`).
- **v1.2.3:**
  - Replaced uncoordinated `ValueAnimator` + `ViewPropertyAnimator` expand/collapse with a **single unified `SpringAnimation` (`morphSpring`)** in `GlassVolumePanelView.kt`:
    - One continuous physics progress (`0f` = compact, `1f` = expanded) drives `compactColumn` (gliding softly inward and dissolving), `GlassOuterCard` (width, height, corner radius, subtle breathing scale carrying spring overshoot), all 4 staggered pills (`smoothstep` wave offsets carried by the exact same spring velocity), `bottomControlsRow`, and `appsRow`.
    - Mid-animation reversal now preserves exact position AND velocity with zero jump, zero cut, and zero blank box.
  - Suppressed volume overlay while **Control Center / Quick Settings** is open, even when pressing **hardware volume buttons** (`VolumeHookEntry.kt`):
    - Added multi-signal `isControlCenterExpanded()` tracking `NotificationPanelViewController.setQsExpanded` (`mQsExpanded`), `QuickSettingsControllerImpl` / `SecQSPanelController` / `QSImpl` / `QSFragmentLegacy`, and any visible `ControlCenter` overlay window in `WindowManagerGlobal`.
    - When expanded, `showGlassPanelOnMain()` skips displaying our glass panel (dismissing it if visible) while still returning `true` to suppress Samsung's stock overlay so the Control Center volume slider stays unobstructed.
- **v1.2.2:**
  - Fixed expand/collapse animation cutting, double-outline overlap, and empty hollow shell (`GlassVolumePanelView.kt`):
    - On expand: `compactColumn` cross-fades out swiftly (`75ms`, GPU-layered) while `GlassOuterCard` fades in smoothly (`85ms`) and expanded pills begin entering immediately (`baseDelayMs = 10ms`) inside the clipped card so there is no slicing overlap or empty frame.
    - On collapse: expanded pills retract and fade over `82%` of the card collapse duration (`230ms`) instead of vanishing early (`90ms`), eliminating the hollow empty outline before `compactColumn` cross-fades back in.
    - Cached `LinearGradient` shaders via `android.graphics.Matrix` inside `GlassOuterCard` to eliminate per-frame shader/array allocations during the morph.
  - Fixed capsule top/bottom clipping when dragging volume to max/min elastic overscroll (`GlassVolumePanelView.kt`, `SpringVolumePill.kt`, `MainActivity.kt`):
    - Increased vertical padding on `compactColumn` (`4dp` → `18dp`) and `cardContainer` (`14dp` → `18dp`) so `WindowManager` and `GlassOuterCard.dispatchDraw()` never slice the stretched capsule caps.
    - Tuned `applyElasticTransform()` overshoot (`scaleY +0.055`, `translationY 6dp`) so max displacement (`~10.3dp`) stays comfortably inside the `18dp` padding.
    - Bumped live preview stage height in `MainActivity.kt` (`392dp` → `412dp`).
  - Fixed glass volume panel popping up when adjusting volume from Control Center / Quick Panel (`VolumeHookEntry.kt`):
    - `ACTION_VOLUME_CHANGED` lacks `FLAG_SHOW_UI`, so it now only updates levels silently when the panel is already visible instead of calling `showGlassPanel()`. Hardware key presses continue to open the panel via `IVolumeController.volumeChanged` / `onVolumeChangedW` (`FLAG_SHOW_UI`) and `Dialog.show` / `WMG.addView`.
- **v1.2.1:**
  - Removed the 5-style expand/collapse animation picker added in `v1.2.0`.
  - Replaced expand/collapse with a single, clean, unified edge-anchored animation focused strictly on expanding/collapsing (leaving `v1.1.10`'s staggered cascade appear/dismiss animation untouched):
    - On expand: `compactColumn` tucks out toward the edge (`110ms`) while `GlassOuterCard` expands continuously from the compact width (`morphFraction 0 → 1`, `340ms`, `PathInterpolator(0.22f, 1f, 0.36f, 1f)`) with crisp staggered pill entrances (`26ms`) inside the clipped card.
    - On collapse: inner pills tuck inside the clipped shell (`95ms`), shell retracts smoothly (`250ms`), and `compactColumn` cross-fades cleanly in during the final `125ms` with zero blank gap.
- **v1.1.10:**
  - Implemented the staggered waterfall cascade appear/dismiss animation matching the user's reference video for compact mode (`compactPill` → `compactMoreBtn` → `compactRingerBtn` → `compactDndBtn`):
    - Each item slides smoothly from/into the screen edge (`±44dp`) with a `38ms` enter / `34ms` exit stagger, gentle scale (`0.90f`/`0.94f`), and smooth opacity fade.
    - `cancelDismissAndShow()` cancels and restores both parent and all 4 compact items seamlessly if a volume key is pressed mid-dismiss.
- **v1.1.9:**
  - Confirmed the Vector log crash (`NullPointerException` in `GlassVolumePanelView.clearPendingTransitions()` during `<init>`) came from `v1.1.7` and is already fixed in `v1.1.8`; verified all class properties in `GlassVolumePanelView` are declared before `init {}`.
  - Hardened `VolumeHookEntry.removePanel()` to check `view.parent != null || view.windowToken != null` so a panel added before receiving a `windowToken` cannot remain stuck as "already been added to the window manager".
  - Added recovery in `VolumeHookEntry.showGlassPanelOnMain()` if `wm.addView()` ever throws `"already been added"`: update layout and call `cancelDismissAndShow()` instead of failing.
  - Fixed expand/collapse blank gap observed in screen recording: start `GlassOuterCard` morph immediately at `t=0` with `alpha = 1f` on expand, use responsive spring-like curves (`PathInterpolator(0.22f, 1f, 0.36f, 1f)` / `(0.32f, 0f, 0.15f, 1f)`), and cross-fade `compactColumn` in while the shrinking shell is still visible on collapse.
  - Fixed outside-tap dismiss animation: anchor `pivotX`/`pivotY` to the screen edge in `onSizeChanged()`, guard duplicate `ACTION_OUTSIDE`/dismiss triggers while `isAnimatingOut`, use a GPU-layered `230ms` cubic-bezier exit (`scaleX 0.84f`, `scaleY 0.90f`, `translationX ±32dp`) that stays inside `WRAP_CONTENT` window bounds without sharp clipping.
- **v1.1.8:**
  - Fixed immediate startup crash (`NullPointerException` in `GlassVolumePanelView.clearPendingTransitions()` during `<init>`) by moving `pendingTransitionRunnables`, `morphExpandInterpolator`, `morphCollapseInterpolator`, and `itemEntranceInterpolator` above the `init {}` block.
  - Guarded `showGlassPanelOnMain()` with `panel.parent == null && panel.windowToken == null` to prevent `View has already been added to the window manager` errors seen in Vector logs.
- **v1.1.7:**
  - Fixed expand/collapse graphics overlap in `GlassVolumePanelView`:
    - Added strict rounded-rect `clipPath` in `GlassOuterCard.dispatchDraw()` and moved specular rim drawing on top so pills, app sliders, and bottom buttons can never poke outside the morphing card border.
    - Sequenced compact↔expanded handoff cleanly (compact exits completely before expanded pills enter; expanded pills fade out inside the clipped card before the empty shell retracts and compact returns) — eliminating simultaneous double-icon ghosting.
    - Added smooth in-place reversal when re-toggling mid-animation instead of resetting `morphFraction` to `0f` and hiding the card.
    - Added tracked `pendingTransitionRunnables` cleanup in `cancelPanelAnimations()` / `onDetachedFromWindow()`.
  - Fixed Samsung's stock One UI 9 volume panel occasionally rendering on top of our glass panel in `VolumeHookEntry`:
    - Replaced title-only matching with `isStockVolumeWindow()` checking `TYPE_VOLUME_OVERLAY` (2020), expanded title patterns (`VolumePanel`, `VolumeDialog`, `SecVolume`, `SamsungVolume`, `VolumeBar`), dialog/view class names, and tracked `suppressedVolumeViews` (always excluding `GlassVolumeOverlay` / `GlassVolumePanelView`).
    - Added `WindowManagerGlobal.updateViewLayout()` hook so reused/animated Samsung `VolumePanelWindow` views can never restore visibility, dimensions, alpha, blur, or touch flags on top.
    - Enforced window-level suppression (`attrs.alpha = 0f`, `0x0`, `windowAnimations = 0`, `blurBehindRadius = 0`, cleared `FLAG_BLUR_BEHIND`, added `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`) across `Dialog.show()`, `addView()`, and `updateViewLayout()`.
- **v1.1.6:**
  - Unbroken edge-anchored Liquid Glass morph animation, removed text labels under the 4 expanded pills, added `IVolumeController.volumeChanged` hooks for volume-down at `0`, `cancelDismissAndShow()`, `lastActiveStream` tracking, cached glyph `Path`/`RectF` buffers, split-tone alarm clock contrast fix, and larger edge-aligned live preview stage.
- **v1.1.0–v1.1.5:** Liquid Bezier wave + sparkle particles, compact single-pill mode, R8 shrinking (~2.15 MB), `VOLUME_CHANGED_ACTION` receiver, version-scoped `CrashGuard`, Zygote Looper NPE fix, One UI 9 `VolumePanelWindow` interception, direct `sdkmanager` API 35 CI workflow.

## Next Suggested Steps on Device
1. Install `GlassVolume-OneUI-v1.4.1.apk` from GitHub Releases and verify LSPosed scope `com.android.systemui`.
2. Try all five expansion styles in the app preview, including reversing direction mid-animation and switching the panel side.
3. Confirm each style returns cleanly to the compact pill without clipping, blank frames, or stuck interaction.
4. Test repeated Volume Up / Down presses (including at `0` and max) across apps to confirm Samsung's stock panel never flashes on top.
5. If any One UI 9 build still leaks a stock window, copy the **Diagnostics Report** and check LSPosed logs for `GlassVolumeOneUI: Intercepted` / `Suppressed WMG.updateViewLayout`.
