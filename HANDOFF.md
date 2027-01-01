# HANDOFF — Glass Volume OneUI

## Current State
- Standalone Android + LSPosed module (`dev.hakim.glassvolume`) written from scratch in Kotlin.
- Targets Samsung Galaxy S23 (`SM-S911B`), One UI 9 (Android 17), temporary root + LSPosed (`com.android.systemui` scope).
- Release `v1.0.0` built, signed, and published to GitHub Releases.

## Completed
- Full spring-physics UI (`SpringVolumePill.kt`, `GlassVolumePanelView.kt`) with elastic overscroll, dynamic icon contrast inversion, specular touch highlight, haptic ticks, and spring expand/collapse morph.
- Multi-stream controls (Media, Ring, Alerts, Alarm), Ringer mode toggle, DND toggle, and reflective per-app volume (up to 4 active apps).
- Live blur helper (`BlurHelper.kt`) with dense frosted glass fallback.
- Temp-root Crash Guard (`CrashGuard.kt`) auto-reverting to stock Samsung volume UI after 3 rapid faults.
- Arabic + English Material 3 settings app (`MainActivity.kt`) with interactive live preview stage, `Restart SystemUI` button, and diagnostics report.

## Next Suggested Steps on Device
1. Install `GlassVolume-OneUI-v1.0.0.apk` on Galaxy S23 with One UI 9 + temp root + LSPosed.
2. Enable scope `com.android.systemui` in LSPosed and tap **Restart SystemUI** inside the app.
3. If Samsung renamed `VolumeDialogImpl.showH` in the specific One UI 9 firmware build, copy the **Diagnostics Report** and check LSPosed logs for `GlassVolumeOneUI: SystemUI hooks attached -> ...` to add the exact class/method name to `VolumeHookEntry.VOLUME_DIALOG_CANDIDATES`.
4. Add a GitHub Actions workflow (`.github/workflows/build.yml`) for automatic APK builds on push if desired.
