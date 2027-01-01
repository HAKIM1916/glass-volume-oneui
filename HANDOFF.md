# HANDOFF — Glass Volume OneUI

## Current State
- Standalone Android + LSPosed module (`dev.hakim.glassvolume`) written from scratch in Kotlin.
- Targets Samsung Galaxy S23 (`SM-S911B`), One UI 9 (Android 17), temporary root + LSPosed (`com.android.systemui` scope).
- Current version: **`v1.2.1` (`versionCode = 122`)**, built and published automatically via GitHub Actions (`.github/workflows/build.yml`).

## Completed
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
1. Install `GlassVolume-OneUI-v1.1.9.apk` from GitHub Releases and verify LSPosed scope `com.android.systemui`.
2. Tap **Restart SystemUI** inside the app (CrashGuard is version-scoped so upgrading to `119` automatically resets prior faults).
3. Test rapid expand/collapse transitions (including tapping mid-animation) and verify zero overlap or protruding borders.
4. Test repeated Volume Up / Down presses (including at `0` and max) across different apps to confirm Samsung's stock panel never flashes on top.
5. If any One UI 9 build still leaks a stock window, copy the **Diagnostics Report** and check LSPosed logs for `GlassVolumeOneUI: Intercepted` / `Suppressed WMG.updateViewLayout`.
