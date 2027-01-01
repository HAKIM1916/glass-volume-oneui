# HANDOFF — Glass Volume OneUI

## Current State
- Standalone Android + LSPosed module (`dev.hakim.glassvolume`) written from scratch in Kotlin.
- Targets Samsung Galaxy S23 (`SM-S911B`), One UI 9 (Android 17), temporary root + LSPosed (`com.android.systemui` scope).
- Current version: **`v1.1.6` (`versionCode = 116`)**, built and published automatically via GitHub Actions (`.github/workflows/build.yml`).

## Completed
- **v1.1.6:**
  - Unbroken edge-anchored Liquid Glass morph animation (`GlassOuterCard.morphFraction` + staggered outer-to-inner capsule entrance with smooth `playLiquidRipple()`, no alpha flicker or `WRAP_CONTENT` horizontal teleport).
  - Removed text labels (`Media`, `Ring`, `Notif.`, `Alarm`) underneath the 4 expanded volume pills for a cleaner icon-only look (kept accessibility `contentDescription`).
  - Added `IVolumeController.volumeChanged` hooks (`AudioManager.setVolumeController` dynamic hook + `VolumeDialogControllerImpl$VC` + `VolumeDialogControllerImpl.onVolumeChangedW`) so hardware volume presses always show the panel even when volume is already `0` or max.
  - Added `cancelDismissAndShow()`, `lastActiveStream` tracking, `animate = !wasHidden` opening sync, layout param caching, center-relative vertical positioning, conditional `FLAG_BLUR_BEHIND`, multi-touch interaction set, `onDetachedFromWindow()` cleanup, cached `Path`/`RectF` glyph buffers, split-tone alarm clock contrast fix, and larger edge-aligned live preview stage in `MainActivity`.
- **v1.1.0–v1.1.5:** Liquid Bezier wave + sparkle particles, compact single-pill mode, R8 shrinking (~2.15 MB), `VOLUME_CHANGED_ACTION` receiver, version-scoped `CrashGuard`, Zygote Looper NPE fix, One UI 9 `VolumePanelWindow` interception, direct `sdkmanager` API 35 CI workflow.

## Next Suggested Steps on Device
1. Install `GlassVolume-OneUI-v1.1.6.apk` from GitHub Releases and verify LSPosed scope `com.android.systemui`.
2. Tap **Restart SystemUI** inside the app (CrashGuard is version-scoped so upgrading to `116` automatically resets prior faults).
3. Test pressing Volume Down repeatedly when volume is already `0`, and check expand/collapse morph smoothness.
4. If any One UI 9 build uses a different controller callback, copy the **Diagnostics Report** and check LSPosed logs for `GlassVolumeOneUI: SystemUI hooks attached -> ...` and `GlassVolumeOneUI: Hooked ...`.
