# Harbor Browser 1.0.3 (versionCode 38)

## Overview

Harbor Browser `1.0.3` (`versionCode 38`) is the clean release snapshot of the Harbor 1.0 line. It brings together privacy-hardened Android WebView browsing, HaGeZi-backed ad and tracker blocking, custom DNS over HTTPS, a resilient multi-connection download manager, standard HLS `AES-128` stream support, bundled `yt-dlp` YouTube media discovery, local `HarborPlayer` playback, and optional biometric/device-credential locking.

## Highlights of the 1.0 Line

### Browsing, Tabs & Privacy
- **System WebView hardening:** Disables cleartext navigation, mixed content, file/content access, and third-party cookies (`minSdk 29`, `targetSdk 36`).
- **HaGeZi blocking & per-site overrides:** Built-in rules plus `HaGeZi Light` (Standard) and `Pro mini` (Strict), daily background updates, custom CSS hiding, and per-site `Standard / Strict / Off` controls with quick reset to global default.
- **Custom DoH DNS:** System, Cloudflare, Google, Quad9, and custom DoH endpoint modes with full TLS verification preserved (`SNIHostName`, HTTPS endpoint identification, and default hostname verification).
- **Tab switcher, groups & toolbar:** Thumbnail card switcher with tab groups, collapsible group headers, private tab support, customizable bottom toolbar slots, and history swipe gestures.
- **Optional App Lock:** Platform-only biometric/device-credential lock with opt-in protection for app launch, private tabs, and settings.

### Downloads & Streams
- **Resilient queue & recovery:** Multi-connection transfers, HTTP byte-range/ETag pause and resume, bandwidth throttling, Wi-Fi-only toggle, optional `ResumeAfterBoot` restart recovery, non-destructive expired-link replacement, and a 30-sample in-memory speed sparkline.
- **Organized storage:** Optional file-type subfolders (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) for MediaStore and SAF destinations.
- **Standard HLS support:** Finite HTTPS HLS playlist parsing with standard `AES-128` (`identity` key format) support. Proprietary/DRM schemes such as `SAMPLE-AES` are explicitly rejected without DRM circumvention.
- **YouTube media picker:** Bundled offline `yt-dlp` runtime with QuickJS solver verification, runtime integrity checks, combined/video/audio/HLS discovery, estimated sizes, and WebVTT subtitle support.

### Local Media Playback
- **`HarborPlayer`:** Local-only player featuring touch gestures (horizontal seek, vertical brightness and volume), playback speed (`0.5×`–`2×`), scaling (`Fit`, `Fill`, `Stretch`), orientation (`Auto`, `Landscape`, `Portrait`), Picture-in-Picture (PiP), screen lock, audio focus handling, and per-download resume positions.

## Build & Verification

- Build standard debug APK: `.\gradlew.bat :app:assembleDebug`
- Build ARM64-only phone APK: `.\gradlew.bat :app:assembleDebug -PharborPhone`
- Offline HLS parser check: `checks/CheckPlaylist.java`
- Compiled APK permission check: `checks/CheckManifest.ps1`

See [README.md](README.md) for full requirements, commands, and signing guidance.
