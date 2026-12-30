# Harbor Browser

**Version:** `1.0.4` (`versionCode 39`) · **Package:** `dev.harbor` · **License:** [GPL-3.0](LICENSE)

Harbor Browser is a privacy-focused Android browser with built-in ad and tracker blocking, encrypted DNS over HTTPS, a resilient multi-connection download manager, standard HLS `AES-128` stream support, offline `yt-dlp` YouTube media discovery, a gesture-driven local video player, and optional biometric/device-credential locking.

---

## Which APK Should I Download?

| APK | Architectures | Approx. Size | Best For |
|---|---|---:|---|
| **`Harbor-1.0.4-arm64-v8a-release.apk`** | `arm64-v8a` | `23.9 MB` | Most modern Android phones & tablets (smaller download) |
| **`Harbor-1.0.4-universal-release.apk`** | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` | `63.6 MB` | Any Android device or emulator if you're unsure of your CPU architecture |

> **Note:** Prebuilt GitHub Release APKs for `v1.0.4` are **signed** (`CN=Harbor Browser`, SHA-256 `e7b834b7ac542cd0dc94676b9cd3f04dc795d0be18fb1771e33f38a793f61344`) and ready to install directly. If you are upgrading from an older debug-signed build, uninstall the debug build first so Android's signature check passes.

---

## Features

### Privacy & Browsing
- **Hardened system WebView (`minSdk 29`, `targetSdk 36`):** Disables cleartext navigation, mixed content, file/content access, and third-party cookies.
- **No cloud backups or device transfers:** `android:allowBackup="false"` (Android 10–11) plus `data_extraction_rules.xml` blocking cloud backup and device-to-device transfer (Android 12+).
- **Ad & tracker blocking:** Built-in rules paired with [HaGeZi](https://github.com/hagezi/dns-blocklists) filter lists (`Light` for Standard, plus `Pro mini` for Strict), daily background refreshes, custom CSS hiding, and per-site `Standard / Strict / Off` overrides with quick reset.
- **DNS over HTTPS (DoH):** Choose System DNS, Cloudflare, Google, Quad9, or a custom DoH endpoint while preserving full TLS verification (`SNIHostName`, HTTPS endpoint checks, and default hostname verification).
- **Private tabs:** Isolated multi-profile WebView tabs via `androidx.webkit` `ProfileStore` (where supported by the device WebView).
- **Tabs & organization:** Up to 12 session tabs saved across restarts, thumbnail card switcher with collapsible tab groups, background tab opening, undo on tab close, customizable bottom toolbar, bookmarks, browsing history (up to 200 sanitized HTTPS entries), desktop site toggle, reader mode, find in page, and JSON settings backup/import.
- **Optional App Lock:** Opt-in biometric or device-credential lock using Android platform APIs (`BiometricPrompt` / `KeyguardManager`), optionally protecting app launch, private tabs, and settings.

### Download Manager & Media
- **Resilient queue:** Multi-connection HTTP range transfers, pause/resume using byte ranges and strong ETags, parallel HLS segment caching (`SegmentCache`), automatic sequential fallback, Wi-Fi-only toggle, bandwidth throttling, optional `ResumeAfterBoot` restart recovery, non-destructive expired-link replacement, batch URL queueing, SHA-256 checksum verification, and a 30-sample speed history sparkline.
- **Organized storage:** Saves to MediaStore (`Downloads`) or a custom SAF folder, with optional file-type subfolders (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`).
- **Standard HLS (`AES-128`) support:** Parses finite HTTPS HLS playlists including `#EXT-X-MEDIA-SEQUENCE` and standard RFC 8216 `METHOD=AES-128` (`KEYFORMAT="identity"`, HTTPS key URI, explicit or sequence-based IV, key rotation with `METHOD=NONE`). Proprietary/DRM schemes (`SAMPLE-AES`, non-`identity` `KEYFORMAT`, `pssh` boxes, `SAMPLE_FLAG_ENCRYPTED`) remain strictly unsupported.
- **YouTube media picker:** Bundled offline `yt-dlp` runtime with QuickJS challenge solver (`libqjs.so`) for discovering combined MP4, adaptive video+audio pairs, audio-only, HLS, and WebVTT subtitle tracks with estimated sizes in a manual picker.

### Built-in Local Player (`HarborPlayer`)
- **Modern fullscreen playback:** Edge-to-edge immersive mode with `WindowInsets` (`systemBars | displayCutout`), auto-hiding top/bottom gradient bars, file title, buffering spinner, `keepScreenOn` while playing, and replay button on completion.
- **Controls & modes:** `−10s` / Play-Pause / `+10s`, smooth scrubbing `SeekBar`, playback speed (`0.5×`, `0.75×`, `1×`, `1.25×`, `1.5×`, `2×`), scaling (`Fit`, `Fill`, `Stretch`), orientation (`Auto`, `Landscape`, `Portrait`), Picture-in-Picture (PiP), screen lock, and **Open with** (preserving real MIME type).
- **Touch gestures:** Single tap to toggle controls, double tap left/right for `±10s` (center to play/pause), horizontal drag seek preview, vertical drag brightness (left) and volume (right).
- **Media hygiene:** `AudioFocusRequest` (pause/duck/transient resume), headphone-unplug pause (`ACTION_AUDIO_BECOMING_NOISY`), and per-download resume positions.

---

## Requirements

- **Android:** `minSdk 29` (Android 10) or newer; `targetSdk 36` / `compileSdk 36`
- **Tooling:** Android Studio or command-line SDK tools with **Android SDK 36**, **Build Tools 36.1.0**, and **JDK 17+**
- **Network (first sync only):** Required for Gradle to fetch dependencies from Google Maven and Maven Central

## Build Commands

Run from the repository root (`./gradlew` on macOS/Linux, `.\gradlew.bat` on Windows PowerShell).

### Standard debug APK (ARM64 + x86_64)
```powershell
.\gradlew.bat :app:assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### ARM64-only phone build (`-PharborPhone`)
```powershell
.\gradlew.bat -PharborPhone :app:assembleDebug
.\gradlew.bat -PharborPhone :app:assembleRelease
```

### Universal release APK (`-PharborUniversal`)
```powershell
.\gradlew.bat -PharborUniversal :app:assembleRelease
```
Bundles all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`). Without `-PharborPhone` or `-PharborUniversal`, builds include `arm64-v8a` and `x86_64`.

> Optional side-by-side testing: pass `-PharborSideBySide` to build with `applicationId` `dev.harbor.testbuild` and label `Harbor 1.0 Test`.

## Verification Checks

### Offline HLS playlist checks (`checks/CheckPlaylist.java`)
Compile against `android.jar` (SDK 36) because `Playlist.java` delegates HTTPS connections to `Doh.java`:
```powershell
$androidJar = "$env:ANDROID_HOME\platforms\android-36\android.jar"
javac -encoding UTF-8 -cp $androidJar -d build/checks `
  app/src/main/java/dev/harbor/YouTubeSources.java `
  app/src/main/java/dev/harbor/Playback.java `
  app/src/main/java/dev/harbor/Doh.java `
  app/src/main/java/dev/harbor/Playlist.java `
  checks/CheckPlaylist.java
java -cp build/checks dev.harbor.CheckPlaylist
```

### Compiled APK manifest check (`checks/CheckManifest.ps1`)
Requires `ANDROID_HOME` (or pass `-Aapt` and `-Apk` explicitly):
```powershell
.\checks\CheckManifest.ps1 -Apk app\build\outputs\apk\release\app-release-unsigned.apk
```

## Signing

No signing keys, keystores, passwords, or machine-local configuration are included in this repository.

To sign release builds:
1. Generate your own release keystore locally **outside** this repository (for example, using `keytool`).
2. Set all four environment variables before running `.\gradlew.bat :app:assembleRelease`:
   - `HARBOR_KEYSTORE` — path to your keystore file
   - `HARBOR_STORE_PASSWORD` — keystore password
   - `HARBOR_KEY_ALIAS` — key alias
   - `HARBOR_KEY_PASSWORD` — key password

   Omitting all four builds an unsigned APK at `app/build/outputs/apk/release/app-release-unsigned.apk`. Setting only a subset or pointing `HARBOR_KEYSTORE` to a missing file fails the build.
3. Never commit `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.key`, `*.pem`, or credential files.

## Credits

- Blocklists powered by [HaGeZi's DNS Blocklists](https://github.com/hagezi/dns-blocklists).
- YouTube extraction powered by [yt-dlp](https://github.com/yt-dlp/yt-dlp) via [youtubedl-android](https://github.com/yausername/youtubedl-android) and QuickJS.

## License

Harbor Browser is licensed under the **GNU General Public License v3.0**. Derivative works and modified versions distributed to others must also be released under GPL-3.0. See [LICENSE](LICENSE) for the full license text.
