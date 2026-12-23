# Runtime catalog

`runtimes.json` lists the Android arm64 Java runtimes Swift Android may download. Runtimes are native code, so each entry pins
HTTPS URLs and the SHA-256 of every archive, and records provenance and licence. Nothing unpinned is ever installed.

Current entries: Java 17 (17.0.21.1), 21 (21.0.13.1) and 25 (25.0.6), downloaded from Zalith Launcher 2's repository at a fixed commit (not copied into this repo).
If that repo or commit ever disappears the download fails cleanly; switch the URLs to a mirror or our own release assets and keep the same hashes.

A runtime is an ordered list of `parts` overlaid into one folder: `universal` (shared `lib/modules`, `conf`, `legal`) then `bin-arm64` (native libraries + `release`).
Extraction rejects `..`, absolute paths, escaping symlinks and hard links, and caps total size.

Java 8 (1.8.0_482) exists in the same Zalith directory but is not listed: its `lib/*.jar.pack` files are pack200-compressed and Zalith unpacks them on-device with a bundled `unpack200` binary. Add it once Swift can do that step.
