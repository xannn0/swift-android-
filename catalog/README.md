# Runtime catalog

`runtimes.json` lists the Android arm64 Java runtimes Swift Android may download. It is **empty on purpose**:
runtimes are native code, so each entry must pin an HTTPS URL, the SHA-256 of the archive, and its provenance and licence.
Which source to trust (own CI build, a third-party build, ...) is a project decision, see docs/ARCHITECTURE.md.

Entry format:
```json
{ "id": "jre17-arm64-20260101", "java_major": 17, "arch": "arm64-v8a",
  "url": "https://.../jre17.tar.xz", "sha256": "<64 hex>", "size": 38065004,
  "source": "who built it, from which commit, under which licence" }
```
Archives must be `.tar.xz` with a `release` file and `libjvm.so`; extraction rejects `..`, absolute paths, escaping symlinks and hard links.
