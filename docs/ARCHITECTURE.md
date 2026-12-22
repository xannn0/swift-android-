# Architecture

Kotlin/Compose shell (UI, Android lifecycle, Surface, input) + Rust core (settings, performance, metadata, downloads, launch orchestration) joined by JNI (`rust/swift-jni`, JSON in/out).

Game runtime (planned, not implemented): Android-built OpenJDK + custom LWJGL3/GLFW stub + GL translation renderers, in the Pojav lineage, consumed as separate attributed libraries.
Licence notes (to verify per component before importing): PojavLauncher LGPLv3 (fork READMEs differ), Zalith Launcher 2 GPLv3 + extra terms (no code is copied), GL4ES/Mesa MIT, LWJGL3 BSD-3, OpenJDK GPLv2.

Crates: `swift-core` (errors, dirs, settings), `swift-performance`, `swift-minecraft`, `swift-downloader`, `swift-jni`.
