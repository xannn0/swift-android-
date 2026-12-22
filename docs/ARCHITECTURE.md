# Architecture

Kotlin/Compose shell (UI, Android lifecycle, Surface, input) + Rust core (settings, performance, metadata, downloads, launch orchestration) joined by JNI (`rust/swift-jni`, JSON in/out).

Game runtime (planned, not implemented): Android-built OpenJDK + custom LWJGL3/GLFW stub + GL translation renderers, in the Pojav lineage, consumed as separate attributed libraries.
Licence notes (to verify per component before importing): PojavLauncher LGPLv3 (fork READMEs differ), Zalith Launcher 2 GPLv3 + extra terms (no code is copied), GL4ES/Mesa MIT, LWJGL3 BSD-3, OpenJDK GPLv2.

Crates: `swift-core` (errors, dirs, settings), `swift-performance`, `swift-minecraft`, `swift-downloader`, `swift-jni`.

## Java runtimes (phase 4 findings)

- Android blocks executing binaries from app storage, so the JVM must be loaded in-process (dlopen `libjli`/`libjvm`) inside the `:game` process. Flag probing (`-XX:+PrintFlagsFinal`) therefore happens there at first launch, using `swift_runtime::flags::parse_print_flags_final`.
- Source options (checked 2026-12): `PojavLauncherTeam/android-openjdk-build-multiarch` is archived; its only Android arm64 release is Java 17 (2021), its Java 8 releases are iOS builds. `MojoLauncher/android-openjdk-build-multiarch` is active but publishes CI artifacts, not stable release URLs. `I-hope1/AndroidJBR` has Java 21 and 25 arm64 with SHA256SUMS (single maintainer); no Java 8/17.
- Recommended: build Java 8/17/21 in this project's own CI from the open build scripts and publish them as release assets with pinned SHA-256 in `catalog/runtimes.json`.
