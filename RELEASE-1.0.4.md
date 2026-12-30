# Harbor Browser v1.0.4 (`versionCode 39`)

## Overview

Harbor Browser `1.0.4` (`versionCode 39`) integrates the `1e9b705` interface performance optimizations (recycling `ListView` downloads cards, unchanged saved-row skip, deferred `WebView` creation for restored tabs, stable `Transfer.rowId`, and zero-regex media suffix detection), fixes all 6 regressions found during independent review, adds thumbnail caching, hardens browser Back/Forward controls, and fixes `Rules.type()` edge cases.

## What Changed

### Performance & Recycling
- **Recycled `ListView` downloads screen (`Main.java`, `Transfer.java`):** Only visible download cards stay attached; unchanged saved rows skip rebinding; each transfer carries a stable in-process `AtomicLong rowId`.
- **Deferred `WebView` creation (`Main.java`):** Restored and reopened tabs keep metadata (`url`, `savedTitle`, `group`) and create their `WebView` only on first selection.
- **Fast media suffix detection (`Rules.java`):** Replaces per-request regex compilation with a single-scan suffix lookup across all 21 media extensions.

### Bug Fixes & Hardening
- **Prevented wrong-file clicks after 500 ms `tick` rebinds (`Main.java`):** `DownloadRow` interactive controls capture `bindGen` + `Transfer` on `ACTION_DOWN` and cancel stale pressed state on rebind, while preserving TalkBack `performClick()` / `ACTION_CLICK` compatibility.
- **Fixed offscreen speed history (`Main.java`):** Moved `Transfer.recordSpeed()` into `refresh()` for every active transfer (even when scrolled offscreen or filtered out), and seeded `DownloadsGraph` from `speedHistory()` when scrolling back.
- **Fixed `queueSearch` focus/IME risk (`Main.java`):** Moved title, add, search, tabs, and filter controls into a fixed container above `ListView` so `notifyDataSetChanged()` never detaches the search box.
- **Fixed per-item drag-and-drop eligibility (`Main.java`):** Checks `order == 0` on `ACTION_DRAG_STARTED` and validates `t.state.equals("Queued") && order == 0` on hover/drop.
- **Fixed stale thumbnail queue & ABA race (`DownloadsPreview.java`):** Added `volatile int generation` + `volatile Uri uri`, pre-decode stale-task skipping, ABA-safe post checks, a **4 MiB `LruCache`**, a 2-thread daemon pool, null-dimension metadata guards, and `onAttachedToWindow()` retry.
- **Tab restoration polish (`Main.java`):** Preserves `savedTitle` until load completes/updates and adds a defensive `web == null` check in `Tab.tabUrl()`.
- **Hardened `Rules.type()` (`Rules.java`):** Safely handles `null`/`""`, `blob:`/`data:`, host-only `.mov` URLs (no trailing `/`), and single-scan `?`/`#` handling while keeping bare filenames working.
- **Browser Back/Forward guards (`BrowserBar.java`):** Kept Back (`‹`) and Forward (`›`) in slots 0–1 of the bottom toolbar (plus swipe right/left), adding tooltips and safe `!home` / `web != null` / `canGoForward()` guards.

## Release Downloads (Signed)

| File | Architectures | Size | SHA-256 |
|---|---|---:|---|
| `Harbor-1.0.4-arm64-v8a-release.apk` | `arm64-v8a` | `23.9 MB` (`25,044,148` B) | `AB786B38875BCBF38E28D0A7F070554E45E63D71F731795B7CEC5364AE574295` |
| `Harbor-1.0.4-universal-release.apk` | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` | `63.6 MB` (`66,706,414` B) | `EB358225CD62D6A033010A61ADF9695FD12AFDDEA4016D26E2F69161D6152A84` |

- **Signing certificate:** `CN=Harbor Browser` (SHA-256 `e7b834b7ac542cd0dc94676b9cd3f04dc795d0be18fb1771e33f38a793f61344`). Ready to install directly; if upgrading from an older debug-signed build, uninstall the debug build first.

## Verification
- `assembleRelease` (`-PharborPhone` and `-PharborUniversal`) + `assembleDebugAndroidTest`: **BUILD SUCCESSFUL**
- `lintRelease`: **0 errors, 26 warnings** (6 extra `ClickableViewAccessibility` notices from the passive `ACTION_DOWN` target guards that return `false`)
- `Check.java`: **5,000 rules, strict supplemental list, batch validation, `Rules.type()` edge cases passed**
- `CheckPlaylist`: **100 synthetic HLS playlist checks passed**
- `CheckManifest.ps1`: **passed on both APKs**
- **Note:** Device instrumentation tests (`ReuseTest`, `PasteTest`, `Smoke`) compiled cleanly; live runtime verification of `v1.0.4` on a device has not been run in this pass.

## License
GNU General Public License v3.0 — see [LICENSE](LICENSE).
