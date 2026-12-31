# Antigravity Widget

A native Android 3x2 home-screen widget app built with Kotlin, Jetpack Glance, and Jetpack Compose, styled for Material 3 / Material You parity with the official Android Gemini widget.

## Highlights

- **3x2 Resizable Grid (`targetCellWidth="3"`, `targetCellHeight="2"`):**
  - Top full-width stadium pill (`44dp`) with `<` / `>` cycling chevrons, status dot (`#81C995` online, `#FDD663` stale/error, `#9AA0A6` offline), active instance selector opening a transparent Material 3 bottom sheet (`InstancePickerActivity`), optional `needs_attention` badge, and tap-to-refresh.
  - Bottom row of 3 equal rounded tiles (`18dp` radius): **New**, **Needs**, and **App** — scoped to the active instance (or smart `All Instances` behavior).
- **Dynamic Color + Force Dark Fallback:** Uses Android 12+ Material You `GlanceTheme` automatically, with a dark slate/plum fallback (`#262936`, `#4A3F5F`, `#383C4B`, `#E6E1E5`) on older Android versions or when **Force Dark Theme** is toggled in Settings.
- **Multi-Instance & Auto-Discovery:** Supports multiple widgets tracking different instances independently (`PreferencesGlanceStateDefinition`), manual URL shortcuts, and single bridge endpoints returning multiple discovered sessions.
- **Background & Manual Refresh:** `WorkManager` 15-minute periodic refresh, manual tap-to-refresh, and post-selection refresh with resilient caching.
- **Companion Bridge (`/bridge`):** Zero-dependency Python 3 HTTP bridge (`bridge/bridge_server.py`) and Fedora `systemd --user` unit template (`bridge/antigravity-bridge.service`).

## Building & Sideloading

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
