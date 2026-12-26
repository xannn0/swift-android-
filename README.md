# Swift Android

Minecraft: Java Edition launcher for Android (arm64-v8a), landscape-first. Rust core, Kotlin/Compose shell.
Licence: GPL-3.0-or-later (see `docs/ARCHITECTURE.md` for third-party licence notes).

## Status (honest)

| Area | State |
|---|---|
| Rust: settings, directories | Done, 5 unit tests |
| Rust: performance engine (profiles, heap, JVM flags) | Done, 16 tests. Thresholds are starting heuristics, to be calibrated on real devices |
| Rust: resumable downloader | Done, 10 tests against a local server (resume, retry, checksum, cancel) |
| Rust: manifest, rules, Java selection, download plan | Done, 12 tests |
| Rust: JNI bridge | Host-tested logic (5 tests). The JNI glue itself is **not yet run on a device** |
| Android cross-compile | CI job written, **not yet run** |
| Rust: Java runtime manager (catalog, safe .tar.xz install, discovery, flag parsing) | Done, 24 tests incl. real-archive check, traversal/symlink/size attacks. Catalog has Java 17, 21 and 25 arm64 (Zalith's builds, commit-pinned, SHA-256 verified; each installed from its real archive in a host test). Java 8 is not offered yet: its archive stores the class library as pack200 (`rt.jar.pack`), which needs an `unpack200` step we haven't built, so Minecraft up to 1.16.5 can't run. Install buttons in Settings > Game (CI-compiled, not yet run on a device) |
| Kotlin/Compose UI | Written: landscape shell, Home, Performance (live data from Rust), Settings (Java profile + heap). Syntax-checked only; **never compiled or run** (no Android SDK in the authoring environment). CI workflow `android.yml` builds it |
| Rendering, game launch, Microsoft login | Not started. **Minecraft cannot be launched yet** |

## What the UI deliberately does not show

No account, version, mod loader or download controls, and the Play button is disabled with an explanation, because none of
those exist yet. Settings lists only options wired to real behaviour (performance profile, heap size).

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
