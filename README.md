<div align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Mizz Logo" width="112" height="112" />
  <h1>Mizz — Feel Free</h1>
  <p>
    <strong>Pure OLED Black (<code>#000000</code>) open-source audiophile music player for Android</strong><br/>
    Native C++20 64-bit DSP engine · High-resolution local library · Optional keyless discovery · Zero trackers
  </p>

  <p>
    <a href="https://github.com/Danushkapramod/Mizz/releases/latest">
      <img src="https://img.shields.io/github/v/release/Danushkapramod/Mizz?style=flat-square&color=E5A93C&label=Release" alt="Latest Release" />
    </a>
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" alt="GPL-3.0 License" />
    </a>
    <img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%E2%80%9335)-34D399?style=flat-square" alt="Android 10+" />
    <img src="https://img.shields.io/badge/Trackers%20%26%20Ads-0-34D399?style=flat-square" alt="Zero Trackers" />
    <a href="https://github.com/sponsors/Danushkapramod">
      <img src="https://img.shields.io/badge/Sponsor-GitHub%20Sponsors-EA4AAA?style=flat-square&logo=githubsponsors&logoColor=white" alt="GitHub Sponsors" />
    </a>
  </p>

  <p>
    <a href="#features">Features</a> ·
    <a href="#installation">Installation</a> ·
    <a href="#privacy--transparency">Privacy</a> ·
    <a href="#architecture">Architecture</a> ·
    <a href="#building-from-source">Build</a> ·
    <a href="#support-development">Support</a>
  </p>
</div>

---

## Overview

**Mizz** is a free, open-source audiophile music player engineered for OLED displays, wired IEMs/USB DACs, and privacy-conscious listeners. Built around a modular Kotlin + Jetpack Compose interface and a dedicated **native C++20 64-bit floating-point DSP engine**, Mizz pairs uncompromising local high-resolution playback with optional, zero-API-key streaming and discovery.

- **Pure OLED Black Design:** True `#000000` canvas with disciplined neutral surface elevation, crisp `1dp` hairlines, and tabular monospace (`tnum`) audio telemetry readouts.
- **Strictly FOSS & Tracker-Free:** Zero Google Play Services, zero Firebase, zero ad networks, zero crash telemetry, and zero proprietary payment SDKs.
- **Offline-First Control:** Built-in **Strict Offline Mode (Zero Network)** disables every outbound request and turns Mizz into a 100% air-gapped local audiophile player.

---

## Screenshots

<div align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Now Playing" width="18%" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="Audio Signal Path" width="18%" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="Library" width="18%" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" alt="Parametric EQ" width="18%" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" alt="AudioMod" width="18%" />
</div>
<br/>
<div align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" alt="Playlists" width="18%" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" alt="Settings" width="18%" />
</div>

---

## Features

### Native C++20 Audio & 64-Bit DSP Engine
- **64-Bit Double-Precision Pipeline (`:native-engine`):** Minimizes quantization noise across EQ, gain staging, and studio effects.
- **Direct Output Backends:** Supports **AAudio Direct**, **USB UAC2** external DAC control, configurable isochronous buffers, **Pure Bit-Perfect Mode**, and **DSD** handling (`.dsf` / `.dff`).
- **Studio-Grade DSP Suite (`:core-dsp`):**
  - 10-band **Parametric EQ** (with AutoEQ profile import)
  - **AudioMod Studio Effects:** Slowed + Reverb (**7 selectable acoustic room presets**), Nightcore, Speed & Pitch modulation
  - **BS2B Crossfeed** for natural stereo imaging on IEMs
  - **ReplayGain**, **Lookahead Peak Limiter**, and **TPDF Dithering**
- **IEM & Hearing Protection:** Startup safe volume ceiling and click/pop ramp protection when connecting sensitive monitors.

### High-Resolution Local Library & Playlists
- **Broad Format Coverage:** FLAC, WAV, ALAC, DSD, MP3, AAC, and Opus with embedded cover art and **CUE sheet auto-splitting**.
- **Built-In Tag & Cover Art Editor:** Edit track title, artist, album, author, genre, and embedded cover artwork directly on-device.
- **Smart Library & Playlist Management:** Instant search, format/source filter chips, DataStore-persisted sorting with aligned flip direction, drag-to-reorder playlists, and local playlist cover management.

### Optional Keyless Explore & Stream
- **Zero API Keys & Zero Logins:** Discover charts, albums, playlists, and tracks across **YouTube Music** and **Spotify** metadata bridges with no account or key setup required.
- **Unified Playback & Downloads:** Direct YouTube and Spotify URL streaming, playlist refresh/recheck sync, and fast on-device downloads (zero-re-encode `.m4a` streaming + native `-O3` C `shine` MP3 encoding).

---

## Installation

### 1. GitHub Releases (Recommended Today)
Download the latest signed APK and verify its checksum from the **[Releases](https://github.com/Danushkapramod/Mizz/releases/latest)** page:

- **APK:** `Mizz-v*-universal.apk` (`arm64-v8a` + `armeabi-v7a`, ~10.5 MB)
- **Checksum Verification:**
  ```bash
  sha256sum -c Mizz-v2.0.0-universal.apk.sha256
  ```

### 2. Obtainium (Automatic Updates from GitHub)
1. Install [Obtainium](https://github.com/ImranR98/Obtainium).
2. Tap **Add App** and paste:
   ```text
   https://github.com/Danushkapramod/Mizz
   ```
3. Obtainium tracks new signed GitHub Releases automatically.

### 3. F-Droid & IzzyOnDroid Readiness
Mizz is packaged for F-Droid-compatible repositories (IzzyOnDroid, Droid-ify, Neo Store, and F-Droid):
- Strips Google's encrypted Signing Block (`dependenciesInfo { includeInApk = false }`)
- Ships full Fastlane store metadata under [`fastlane/metadata/android/en-US/`](fastlane/metadata/android/en-US/)
- Supports reproducible unsigned builds directly from source

---

## Privacy & Transparency

- **Zero Telemetry:** Mizz includes zero analytics SDKs, zero advertising libraries, and zero crash-reporting trackers.
- **On-Device Storage:** Library indices, tags, playlists, EQ profiles, and preferences remain strictly on your device.
- **Anti-Feature Disclosure (`NonFreeNet`):** When **Strict Offline Mode** is disabled, the optional **Explore** and **Stream** features connect to public third-party web services (YouTube Music and Spotify) to retrieve catalog metadata and audio streams. Enable **Settings → Strict Offline Mode (Zero Network)** at any time to block all network access completely.

---

## Architecture

```mermaid
flowchart LR
    UI[":app<br/>Jetpack Compose · Pure OLED UI"] --> AUDIO[":core-audio<br/>Playback · Keyless Explore & Stream"]
    UI --> LIB[":core-library<br/>Room DB · Scanner · Tag Editor"]
    UI --> DSP[":core-dsp<br/>PEQ · AudioMod · ReplayGain"]
    AUDIO --> NATIVE[":native-engine<br/>C++20 64-bit DSP · AAudio/UAC2 · shine"]
    DSP --> NATIVE
```

| Module | Language | Responsibility |
| :--- | :--- | :--- |
| [`:app`](app) | Kotlin / Compose | Pure OLED UI, Navigation, ViewModels, MediaSession service, Settings & Donate UI |
| [`:core-audio`](core-audio) | Kotlin | Unified audio engine repository, Media3 integration, keyless YouTube Music & Spotify discovery, downloader |
| [`:core-library`](core-library) | Kotlin / Room | Local library scanner, Room database & migrations, CUE splitter, tag/cover editor, playlist sync |
| [`:core-dsp`](core-dsp) | Kotlin | Parametric EQ biquad math, AutoEQ parser, AudioMod reverb/pitch presets, BS2B & limiter state |
| [`:native-engine`](native-engine) | C++20 / C / JNI | 64-bit double-precision DSP pipeline, AAudio & USB UAC2 sinks, vendored `shine` MP3 encoder |

---

## Building From Source

### Prerequisites
- **JDK 17 or 21** (`JAVA_HOME` pointing to JDK 17/21)
- **Android SDK** (Platform API 35, Build-Tools 35.0.0)
- **Android NDK `27.2.12479018`** and **CMake `3.22.1`**

### Build & Test
```bash
# Debug APK + full JVM unit test suite
./gradlew assembleDebug testDebugUnitTest

# Reproducible unsigned release APK (F-Droid / local verification)
./gradlew assembleRelease
```

### Signed Release Build
Copy [`keystore.properties.example`](keystore.properties.example) to `keystore.properties` (gitignored) or export `MIZZ_KEYSTORE_PATH`, `MIZZ_KEYSTORE_PASSWORD`, `MIZZ_KEY_ALIAS`, and `MIZZ_KEY_PASSWORD`, then run:
```bash
./gradlew assembleRelease
```

---

## Support Development

Mizz is **100% free and open source** — every feature stays unlocked with zero ads and zero paywalls. Voluntary donations help fund ongoing native DSP development, Android compatibility updates, and testing:

- **In-App:** Tap **Donate** at the top right of **Settings**
- **GitHub Sponsors (0% Platform Fee):** [github.com/sponsors/Danushkapramod](https://github.com/sponsors/Danushkapramod)
- **Direct Crypto (One-Tap Offline Copy in App):**

| Asset | Network | Address |
| :--- | :--- | :--- |
| **BTC** | Bitcoin (Native SegWit) | `bc1qc69r2866f2st6egjw03pa5evvlmwdyju3kcxh4` |
| **LTC** | Litecoin (Native SegWit) | `ltc1qy560fphm92dwrewwvjpu4lmsjzpgd6e9j9nudm` |
| **BNB** | BNB Smart Chain (BEP20) | `0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec` |
| **ETH** | Ethereum (ERC20) | `0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec` |

---

## Contributing & License

Contributions, bug reports, and pull requests are welcome — please read [CONTRIBUTING.md](CONTRIBUTING.md) first.

Copyright © 2026 Mizz Contributors.  
Mizz is free software licensed under the **GNU General Public License v3.0 ([LICENSE](LICENSE))**.  
See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for open-source dependency attributions (including vendored LGPL-2.0 `savonet/shine`).
