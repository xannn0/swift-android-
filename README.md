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
| Rust: Java runtime manager (catalog, safe .tar.xz install, discovery, flag parsing) | Done, 24 tests incl. real-archive check, traversal/symlink/size attacks. Catalog has Java 21 arm64 (Zalith's build, commit-pinned, SHA-256 verified). Install button in Settings > Java (CI-compiled, not yet run on a device) |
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
