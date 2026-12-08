# Mizz — Feel Free

**Pure OLED Black (`#000000`) open-source audiophile music player for Android**, featuring a native C++20 64-bit DSP engine, local high-resolution library management, and optional keyless music discovery.

- **License:** GNU General Public License v3.0 ([LICENSE](LICENSE))
- **Privacy:** Zero ads, zero analytics, zero trackers, zero proprietary Play Services or Firebase SDKs
- **Offline First:** Includes a dedicated **Strict Offline Mode (Zero Network)** switch in Settings

---

## Features

- **Native C++20 Audio & 64-Bit DSP (`:native-engine`, `:core-dsp`):**
  - 64-bit double-precision floating-point DSP chain with AAudio Direct & USB UAC2 support
  - 10-band Parametric EQ, Lookahead Peak Limiter, BS2B Crossfeed, ReplayGain, and TPDF Dithering
  - AudioMod studio effects: Slowed + Reverb (7 selectable acoustic room presets), Nightcore, Speed & Pitch control
  - IEM & Headphone hearing protection (startup safe volume ceiling and click/pop ramp)
- **Local Audiophile Library (`:core-library`):**
  - Supports FLAC, WAV, ALAC, DSD, MP3, AAC, Opus, CUE sheet auto-splitting, and embedded artwork
  - Built-in Track Tag & Cover Art Editor (title, artist, album, author, genre, cover photo)
  - Custom playlists with drag-to-reorder, search, source filtering, and persisted sorting
- **Optional Keyless Explore & Stream (`:core-audio`):**
  - Zero API keys and zero user logins required
  - Discover, stream, sync playlists, and download audio from YouTube Music and Spotify metadata bridges
  - Completely disabled when **Strict Offline Mode** is toggled on

---

## Installation (Open-Source Channels)

1. **GitHub Releases (Direct APK):**
   Download the latest signed `Mizz-v*-universal.apk` (with `.sha256` checksum) from the [Releases](../../releases) page.
2. **Obtainium (Automatic GitHub Updates):**
   Add this repository URL in [Obtainium](https://github.com/ImranR98/Obtainium) to receive automatic signed APK updates directly from GitHub Releases.
3. **IzzyOnDroid / F-Droid Clients (Droid-ify, Neo Store, F-Droid):**
   Packaged with Fastlane metadata (`fastlane/metadata/android/en-US/`), stripped Google `dependenciesInfo`, and zero trackers for F-Droid-compatible repositories.

> **Transparency Note (`NonFreeNet`):** When Strict Offline Mode is off, the optional Explore and Stream tabs connect to public third-party web endpoints (YouTube Music / Spotify) to retrieve catalog metadata and streams. All library data, playlists, and settings stay strictly on-device.

---

## Building From Source

### Requirements
- **JDK 17 or 21** (`JAVA_HOME` pointing to JDK 17/21)
- **Android SDK** (API 35)
- **Android NDK `27.2.12479018`** and **CMake `3.22.1`** (for `:native-engine` C++20 DSP & `shine` MP3 encoder)

### Debug Build & Unit Tests
```bash
./gradlew assembleDebug testDebugUnitTest
```

### Signed Release Build
Copy `keystore.properties.example` to `keystore.properties` (gitignored) and fill in your release signing details, or provide `MIZZ_KEYSTORE_PATH`, `MIZZ_KEYSTORE_PASSWORD`, `MIZZ_KEY_ALIAS`, and `MIZZ_KEY_PASSWORD` as environment variables:
```bash
./gradlew assembleRelease
```
When signing variables are omitted (such as on official F-Droid build servers), Gradle cleanly produces an unsigned reproducible release APK.

---

## Support Development

Mizz is 100% free and open source — no ads, no paywalls, and no locked features. Voluntary support helps maintain the native DSP engine, keyless extractors, and Android updates:

- **In-App:** Tap **Donate** at the top of the **Settings** screen
- **GitHub Sponsors:** [github.com/sponsors/Danushkapramod](https://github.com/sponsors/Danushkapramod)
- **Direct Crypto (BTC / LTC / BNB BEP20 / ETH ERC20):** Available for one-tap offline copy inside **Settings -> Donate**
  - **BTC:** `bc1qc69r2866f2st6egjw03pa5evvlmwdyju3kcxh4`
  - **LTC:** `ltc1qy560fphm92dwrewwvjpu4lmsjzpgd6e9j9nudm`
  - **BNB (BEP20):** `0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec`
  - **ETH (ERC20):** `0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec`

---

## Architecture

| Module | Responsibility |
| :--- | :--- |
| `:app` | Pure OLED Jetpack Compose UI, Navigation, ViewModels, MediaSession service |
| `:core-audio` | Unified playback engine, keyless YouTube Music / Spotify discovery, streaming & downloads |
| `:core-library` | Room database, local audio scanner, CUE splitter, tag/cover editor, playlist sync |
| `:core-dsp` | Parametric EQ, AudioMod reverb/pitch presets, BS2B crossfeed, ReplayGain, limiter models |
| `:native-engine` | C++20 JNI bridge, 64-bit DSP pipeline, AAudio/USB UAC2 sinks, vendored `shine` MP3 encoder |

---

## License

Copyright (C) 2026 Mizz Contributors.  
Distributed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for details.
