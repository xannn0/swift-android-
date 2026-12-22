# Architecture

Kotlin/Compose shell (UI, Android lifecycle, Surface, input) + Rust core (settings, performance, metadata, downloads, launch orchestration) joined by JNI (`rust/swift-jni`, JSON in/out).

Game runtime (planned, not implemented): Android-built OpenJDK + custom LWJGL3/GLFW stub + GL translation renderers, in the Pojav lineage, consumed as separate attributed libraries.
Licence notes (to verify per component before importing): PojavLauncher LGPLv3 (fork READMEs differ), Zalith Launcher 2 GPLv3 + extra terms (no code is copied), GL4ES/Mesa MIT, LWJGL3 BSD-3, OpenJDK GPLv2.

Crates: `swift-core` (errors, dirs, settings), `swift-performance`, `swift-minecraft`, `swift-downloader`, `swift-jni`.

## Java runtimes (phase 4 findings)

- Android blocks executing binaries from app storage, so the JVM must be loaded in-process (dlopen `libjli`/`libjvm`) inside the `:game` process. Flag probing (`-XX:+PrintFlagsFinal`) therefore happens there at first launch, using `swift_runtime::flags::parse_print_flags_final`.
- Source options (checked 2026-12): `PojavLauncherTeam/android-openjdk-build-multiarch` is archived; its only Android arm64 release is Java 17 (2021), its Java 8 releases are iOS builds. `MojoLauncher/android-openjdk-build-multiarch` is active but publishes CI artifacts, not stable release URLs. `I-hope1/AndroidJBR` has Java 21 and 25 arm64 with SHA256SUMS (single maintainer); no Java 8/17.
- Recommended: build Java 8/17/21 in this project's own CI from the open build scripts and publish them as release assets with pinned SHA-256 in `catalog/runtimes.json`.

## Java 21 runtime: how Zalith Launcher 2 does it (reference, read 2026-12-23)

Observed in `ZalithLauncher/ZalithLauncher2` (GPL-3.0 + extra terms; we read it for design only and copy no code):

- Runtimes ship **inside the APK** as assets, `runtimes/jre-<n>/`: `bin-<abi>.tar.xz` (native libs, `release`, `bin/`), `universal.tar.xz` (`lib/modules`, `conf`, `legal`, fonts) and a `version` file. Java 21 arm64 = 4.8 MB + 19 MB compressed, about 120 MB installed.
- First run: overlay `universal` then `bin-<abi>` into `<app files>/runtimes/<name>`, write `version`, run a post-step (rename `libfreetype.so.6` to `libfreetype.so`). Re-install when the bundled `version` differs from the installed one.
- Start: the game runs in-process; a JNI C file `dlopen("libjli.so")` and calls `JLI_Launch`. No `exec` of `bin/java`.
- Provenance: the runtime's `release` says `IMPLEMENTOR="N/A"`, `JAVA_RUNTIME_VERSION="21.0.13.1-internal-adhoc.runner.openjdk"`, `SOURCE=".:git:7a7090bd432d+"` (CI-built, no named builder). Licence inside: GPLv2 with Assembly Exception (OpenJDK).
- Pinned reference for the Java 21 arm64 parts (Zalith commit `8b4ce4466a73`, 2026-12-22): universal sha256 `7ceefa93...bbc1dd`, bin-arm64 sha256 `e303d71a...cd4d5b`. Our installer unpacks and validates both (ignored test `real_runtime`).

Swift Android mirrors the layout (two-part overlay, post-prepare, version check) in `swift-runtime`.
