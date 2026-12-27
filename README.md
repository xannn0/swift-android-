# Swift Android

Minecraft: Java Edition launcher for Android (arm64-v8a), landscape-first. Rust core, Kotlin/Compose shell.
Licence: GPL-3.0-or-later (see `docs/ARCHITECTURE.md` for third-party licence notes).

## Status (honest)

"Verified on a phone" means a person ran it on a Redmi Note 14 Pro+ and saw it work. "Host-tested" means Rust unit tests on a PC.
Releases are on the Releases page; the current ones are pre-releases because **Minecraft cannot be launched yet**.

| Area | State |
|---|---|
| App installs, runs, native Rust library loads | Verified on a phone |
| UI: Home, Download, Accounts, Settings, Performance | Verified on a phone (look and layout). Being reworked, see `docs/ROADMAP.md` |
| Download > Game: Mojang's live version list | Verified on a phone |
| Offline accounts (stored locally) | Built, used on a phone |
| Update check (GitHub releases) | Verified on a phone: the button appears for a newer release |
| Update download and install | Fixed in 0.2.2 (HTTPS had no trusted certificates). **Not yet verified on a phone** |
| Install a Minecraft version (client, libraries, assets, SHA-1 checked, parallel, resumable) | Host-tested against a local server (12 tests). **Not yet verified on a phone or against Mojang's real servers** |
| Java runtimes 17, 21, 25 (Zalith's builds, commit-pinned, SHA-256 checked) | Host-tested with the real archives. Download path **not yet verified on a phone**. Java 8 not offered (pack200 archive needs an `unpack200` step) |
| Performance engine (profiles, heap, JVM flags) | Host-tested (16 tests). Thresholds are starting guesses, to be tuned on devices |
| Renderer, input, launching the game | Not started |
| Microsoft sign-in, mods, modpacks, resource/shader packs, profiles | Not started |

Rust host tests: `cd rust && cargo test --workspace`.

## Your data

Accounts, the selected account, the performance profile and the memory setting live in the app's private settings file. They survive closing the app and updating it (updates install over the old version, signed with the same key). Only that file is included in Android backup; game files, runtimes and components are not. Future Microsoft tokens will be stored separately and excluded from backup.

## What the UI deliberately does not show

Settings lists only options that are wired to real behaviour. Anything not built says so ("Not built yet") instead of showing a dead control.
The Play button is disabled with an explanation.

## Build the app

```
cd rust && cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release -p swift-jni
cd .. && gradle :app:assembleDebug     # needs JDK 17 and the Android SDK; or push to GitHub and use the Actions artifact
```

## Build the Rust core

```
cd rust
cargo test --workspace
# Android library (needs Android NDK r27c and cargo-ndk):
cargo ndk -t arm64-v8a build --release -p swift-jni
```

## Icons

`app/src/main/res/mipmap-*` is generated from the Windows Swift Launcher icon (`assets/swift-icon.png.b64`, 48x48).
The source is small, so the 512/1024 versions are soft. Replace `app/src/main/ic-source/` with a larger master when available.

## Installing, and the Android warning

Download the APK from the Releases page and install it. Android and Google Play Protect may warn about it ("unknown developer" or "Harmful app blocked") because it does not come from the Play Store and the developer is new to Google. Tap the small **Install anyway** text. The source is in this repository, every release is built by GitHub Actions from it, and each APK has a `.sha256` file to compare against. Signing certificate (SHA-256): `1A:72:18:41:73:44:31:78:9D:5E:05:B5:26:11:B2:82:FC:D4:8A:CA:A4:01:55:9B:70:4E:8A:C9:A0:8F:A6:CA`.
