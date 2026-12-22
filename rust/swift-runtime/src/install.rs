use crate::catalog::RuntimeEntry;
use crate::discover::{discover, find_libjvm, read_release_major, InstalledRuntime};
use std::fs::{self, File};
use std::io::{self, BufReader};
use std::path::{Component, Path, PathBuf};
use swift_core::{Error, Result};
use swift_downloader::{download, Checksum, Options};
use swift_minecraft::plan::safe_rel;

/// Bounds that stop a hostile or corrupt archive from filling the device.
#[derive(Clone, Copy, Debug)]
pub struct Limits { pub max_total_bytes: u64, pub max_entries: usize }
impl Default for Limits { fn default() -> Self { Self { max_total_bytes: 1 << 30, max_entries: 50_000 } } }

fn other(m: impl Into<String>) -> Error { Error::Other(m.into()) }

/// Lexically resolve `target` against the link's parent; true if it stays inside the root.
fn symlink_stays_inside(link_rel: &Path, target: &Path) -> bool {
    if target.is_absolute() { return false; }
    let mut depth: i64 = link_rel.parent().map_or(0, |p| p.components().count() as i64);
    for c in target.components() {
        match c {
            Component::ParentDir => { depth -= 1; if depth < 0 { return false; } }
            Component::Normal(_) => depth += 1,
            Component::CurDir => {}
            _ => return false,
        }
    }
    true
}

/// Refuse to write through a symlinked directory that an earlier entry created.
fn parents_are_real_dirs(root: &Path, rel: &Path) -> bool {
    let mut cur = root.to_path_buf();
    if let Some(parent) = rel.parent() {
        for c in parent.components() {
            cur.push(c);
            if let Ok(m) = fs::symlink_metadata(&cur) { if m.file_type().is_symlink() { return false; } }
        }
    }
    true
}

fn extract_tar_xz(archive: &Path, dest: &Path, limits: Limits) -> Result<()> {
    let f = File::open(archive).map_err(|e| Error::io(archive, e))?;
    let dec = xz2::read::XzDecoder::new(BufReader::new(f));
    let mut tar = tar::Archive::new(dec);
    let (mut total, mut count) = (0u64, 0usize);
    for entry in tar.entries().map_err(|e| other(format!("not a readable tar.xz: {e}")))? {
        let mut entry = entry.map_err(|e| other(format!("corrupt archive: {e}")))?;
        count += 1;
        if count > limits.max_entries { return Err(other("archive has too many entries")); }
        let raw = entry.path().map_err(|e| other(format!("bad entry path: {e}")))?.into_owned();
        let name = raw.to_string_lossy().into_owned();
        let rel = safe_rel(name.trim_start_matches("./")).map_err(|_| other(format!("unsafe path in archive: {name:?}")))?;
        if rel.as_os_str().is_empty() { continue; }
        if !parents_are_real_dirs(dest, &rel) { return Err(other(format!("entry writes through a symlink: {name:?}"))); }
        let out = dest.join(&rel);
        let kind = entry.header().entry_type();
        if kind.is_dir() {
            fs::create_dir_all(&out).map_err(|e| Error::io(&out, e))?;
        } else if kind.is_file() {
            total = total.saturating_add(entry.size());
            if total > limits.max_total_bytes { return Err(other("archive is larger than the allowed size")); }
            if let Some(p) = out.parent() { fs::create_dir_all(p).map_err(|e| Error::io(p, e))?; }
            let mut f = File::create(&out).map_err(|e| Error::io(&out, e))?;
            io::copy(&mut entry, &mut f).map_err(|e| Error::io(&out, e))?;
            #[cfg(unix)] {
                use std::os::unix::fs::PermissionsExt;
                let exec = entry.header().mode().unwrap_or(0o644) & 0o111 != 0;
                let _ = fs::set_permissions(&out, fs::Permissions::from_mode(if exec { 0o755 } else { 0o644 }));
            }
        } else if kind.is_symlink() {
            let target = entry.link_name().map_err(|e| other(format!("bad link: {e}")))?.ok_or_else(|| other("symlink without target"))?.into_owned();
            if !symlink_stays_inside(&rel, &target) { return Err(other(format!("symlink escapes the runtime: {name:?} -> {target:?}"))); }
            if let Some(p) = out.parent() { fs::create_dir_all(p).map_err(|e| Error::io(p, e))?; }
            #[cfg(unix)] std::os::unix::fs::symlink(&target, &out).map_err(|e| Error::io(&out, e))?;
        } else if kind.is_hard_link() {
            return Err(other(format!("hard links are not accepted: {name:?}")));
        } // devices, fifos, pax headers: ignored
    }
    Ok(())
}

/// The runtime root is the staging dir, or its single child directory when the archive has a top-level folder.
fn find_root(staging: &Path) -> Result<PathBuf> {
    if staging.join("release").is_file() { return Ok(staging.to_path_buf()); }
    let dirs: Vec<_> = fs::read_dir(staging).map_err(|e| Error::io(staging, e))?.flatten().map(|e| e.path()).filter(|p| p.is_dir()).collect();
    if dirs.len() == 1 && dirs[0].join("release").is_file() { return Ok(dirs[0].clone()); }
    Err(other("archive is not a Java runtime (no `release` file)"))
}

/// Single-archive convenience wrapper around [`install_from_archives`].
pub fn install_from_archive(archive: &Path, runtimes_dir: &Path, id: &str, limits: Limits) -> Result<InstalledRuntime> {
    install_from_archives(&[archive], runtimes_dir, id, limits)
}

/// Android's bundled FreeType is shipped as `libfreetype.so.6`; the JDK loads `libfreetype.so`.
fn post_prepare(root: &Path) -> Result<()> {
    for dir in [root.join("lib"), root.join("jre/lib")] {
        let (from, to) = (dir.join("libfreetype.so.6"), dir.join("libfreetype.so"));
        if from.is_file() && !to.exists() { fs::rename(&from, &to).map_err(|e| Error::io(&from, e))?; }
    }
    Ok(())
}

/// Overlay one or more `.tar.xz` parts (later parts override earlier ones) into
/// `<runtimes_dir>/<id>`, replacing any previous install.
/// Nothing is visible under the final name until the whole runtime has extracted and validated.
pub fn install_from_archives(archives: &[&Path], runtimes_dir: &Path, id: &str, limits: Limits) -> Result<InstalledRuntime> {
    if archives.is_empty() { return Err(other("no archives to install")); }
    safe_rel(id)?; // id must be a plain name
    if id.contains(['/', '\\']) || id.starts_with('.') { return Err(other(format!("invalid runtime id {id:?}"))); }
    fs::create_dir_all(runtimes_dir).map_err(|e| Error::io(runtimes_dir, e))?;
    let staging = runtimes_dir.join(format!("{id}.tmp"));
    let final_dir = runtimes_dir.join(id);
    let _ = fs::remove_dir_all(&staging);
    fs::create_dir_all(&staging).map_err(|e| Error::io(&staging, e))?;

    let result = (|| -> Result<()> {
        for archive in archives { extract_tar_xz(archive, &staging, limits)?; }
        let root = find_root(&staging)?;
        post_prepare(&root)?;
        read_release_major(&root).ok_or_else(|| other("runtime `release` file has no readable JAVA_VERSION"))?;
        find_libjvm(&root).ok_or_else(|| other("runtime has no libjvm.so"))?;
        let old = runtimes_dir.join(format!("{id}.old"));
        let _ = fs::remove_dir_all(&old);
        if final_dir.exists() { fs::rename(&final_dir, &old).map_err(|e| Error::io(&final_dir, e))?; }
        fs::rename(&root, &final_dir).map_err(|e| Error::io(&final_dir, e))?;
        let _ = fs::remove_dir_all(&old);
        Ok(())
    })();
    let _ = fs::remove_dir_all(&staging);
    result?;
    discover(runtimes_dir).into_iter().find(|r| r.id == id).ok_or_else(|| other("installed runtime was not usable"))
}

/// Progress for a whole runtime install (all parts together).
#[derive(Clone, Copy, Debug)]
pub struct InstallProgress { pub downloaded: u64, pub total: u64, pub bytes_per_sec: f64 }

/// Download every part (SHA-256 verified) and overlay them in order. Does not require HTTPS so tests
/// can use a local server; [`install_entry`] is the public path and validates the catalog entry first.
pub fn install_parts(
    id: &str,
    parts: &[crate::catalog::Part],
    runtimes_dir: &Path,
    cancel: Option<&std::sync::atomic::AtomicBool>,
    on_progress: Option<&dyn Fn(InstallProgress)>,
) -> Result<InstalledRuntime> {
    fs::create_dir_all(runtimes_dir).map_err(|e| Error::io(runtimes_dir, e))?;
    let total: u64 = parts.iter().map(|p| p.size).sum();
    let files: Vec<PathBuf> = (0..parts.len()).map(|i| runtimes_dir.join(format!("{id}.part{i}.download"))).collect();
    let result = (|| {
        let mut done_before = 0u64;
        for (part, file) in parts.iter().zip(&files) {
            let base = done_before;
            let cb = |p: swift_downloader::Progress| {
                if let Some(f) = on_progress { f(InstallProgress { downloaded: base + p.downloaded, total, bytes_per_sec: p.bytes_per_sec }); }
            };
            let opts = Options { cancel, on_progress: Some(&cb), ..Options::default() };
            download(&part.url, file, &Checksum::Sha256(part.sha256.clone()), &opts)?;
            done_before += part.size;
        }
        let refs: Vec<&Path> = files.iter().map(PathBuf::as_path).collect();
        install_from_archives(&refs, runtimes_dir, id, Limits::default())
    })();
    for f in &files { let _ = fs::remove_file(f); }
    result
}

/// Install a catalog entry (validated: HTTPS only, pinned digests).
pub fn install_entry(
    entry: &RuntimeEntry,
    runtimes_dir: &Path,
    cancel: Option<&std::sync::atomic::AtomicBool>,
    on_progress: Option<&dyn Fn(InstallProgress)>,
) -> Result<InstalledRuntime> {
    entry.validate()?;
    install_parts(&entry.id, &entry.parts, runtimes_dir, cancel, on_progress)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tar::{Builder, EntryType, Header};
    use xz2::write::XzEncoder;

    struct Ar { b: Builder<Vec<u8>> }
    impl Ar {
        fn new() -> Self { Ar { b: Builder::new(Vec::new()) } }
        fn file(mut self, path: &str, data: &[u8], mode: u32) -> Self {
            let mut h = Header::new_gnu(); h.set_size(data.len() as u64); h.set_mode(mode); h.set_entry_type(EntryType::Regular);
            self.b.append_data(&mut h, path, data).unwrap(); self
        }
        /// Writes the name bytes directly so `..` and absolute paths survive.
        fn raw_file(mut self, path: &str, data: &[u8]) -> Self {
            let mut h = Header::new_gnu(); h.set_size(data.len() as u64); h.set_mode(0o644); h.set_entry_type(EntryType::Regular);
            h.as_old_mut().name[..path.len()].copy_from_slice(path.as_bytes()); h.set_cksum();
            self.b.append(&h, data).unwrap(); self
        }
        fn symlink(mut self, path: &str, target: &str) -> Self {
            let mut h = Header::new_gnu(); h.set_size(0); h.set_entry_type(EntryType::Symlink); h.set_mode(0o777);
            self.b.append_link(&mut h, path, target).unwrap(); self
        }
        fn jre(self, libdir: &str) -> Self {
            self.file("release", b"JAVA_VERSION=\"17.0.2\"\n", 0o644).file(&format!("{libdir}/libjvm.so"), b"\x7fELF", 0o755).file("bin/java", b"#!", 0o755)
        }
        fn write(self, dir: &Path, name: &str) -> PathBuf {
            let raw = self.b.into_inner().unwrap();
            let p = dir.join(name);
            let mut enc = XzEncoder::new(File::create(&p).unwrap(), 1);
            io::Write::write_all(&mut enc, &raw).unwrap(); enc.finish().unwrap(); p
        }
    }
    fn run(a: PathBuf, rt: &Path, id: &str) -> Result<InstalledRuntime> { install_from_archive(&a, rt, id, Limits::default()) }

    #[test]
    fn installs_a_valid_runtime() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("runtimes");
        let a = Ar::new().jre("lib/server").write(t.path(), "a.tar.xz");
        let r = run(a, &rt, "jre17").unwrap();
        assert_eq!((r.id.as_str(), r.java_major), ("jre17", 17));
        assert!(rt.join("jre17/bin/java").is_file());
        assert!(!rt.join("jre17.tmp").exists());
        #[cfg(unix)] { use std::os::unix::fs::PermissionsExt; assert_eq!(fs::metadata(rt.join("jre17/bin/java")).unwrap().permissions().mode() & 0o111, 0o111); }
    }
    #[test]
    fn handles_top_level_folder_and_replacement() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let a = Ar::new().file("jre/release", b"JAVA_VERSION=\"21\"", 0o644).file("jre/lib/server/libjvm.so", b"x", 0o644).write(t.path(), "n.tar.xz");
        assert_eq!(run(a, &rt, "j").unwrap().java_major, 21);
        let b = Ar::new().jre("lib/server").write(t.path(), "m.tar.xz");
        assert_eq!(run(b, &rt, "j").unwrap().java_major, 17); // replaced
        assert_eq!(fs::read_dir(&rt).unwrap().count(), 1);
    }
    #[test]
    fn overlays_universal_and_bin_parts_like_a_real_split_runtime() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        // universal: shared data (no libjvm, no release); bin: native libs + release
        let uni = Ar::new().file("lib/modules", &vec![7u8; 4096], 0o644).file("conf/security/java.security", b"x", 0o644).write(t.path(), "universal.tar.xz");
        let bin = Ar::new().file("release", b"JAVA_VERSION=\"21.0.13.1\"\n", 0o644).file("lib/server/libjvm.so", b"\x7fELF", 0o755).file("lib/libfreetype.so.6", b"ft", 0o644).write(t.path(), "bin.tar.xz");
        // either part alone is not a runtime
        assert!(install_from_archive(&uni, &rt, "solo", Limits::default()).is_err());
        let r = install_from_archives(&[&uni, &bin], &rt, "jre21", Limits::default()).unwrap();
        assert_eq!(r.java_major, 21);
        assert!(rt.join("jre21/lib/modules").is_file());
        assert!(rt.join("jre21/lib/libfreetype.so").is_file() && !rt.join("jre21/lib/libfreetype.so.6").exists());
    }
    #[test]
    fn later_parts_override_earlier_ones() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let a = Ar::new().jre("lib/server").file("conf/x", b"old", 0o644).write(t.path(), "a.tar.xz");
        let b = Ar::new().file("conf/x", b"new", 0o644).write(t.path(), "b.tar.xz");
        install_from_archives(&[&a, &b], &rt, "j", Limits::default()).unwrap();
        assert_eq!(fs::read(rt.join("j/conf/x")).unwrap(), b"new");
    }
    #[test]
    fn rejects_path_traversal() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let a = Ar::new().jre("lib/server").raw_file("../../evil.txt", b"x").write(t.path(), "e.tar.xz");
        let e = run(a, &rt, "j").unwrap_err().to_string();
        assert!(e.contains("unsafe path"), "{e}");
        assert!(!t.path().join("evil.txt").exists());
        assert!(discover(&rt).is_empty() && !rt.join("j.tmp").exists());
    }
    #[test]
    fn rejects_absolute_paths() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let a = Ar::new().raw_file("/tmp/abs.txt", b"x").write(t.path(), "e.tar.xz");
        let e = run(a, &rt, "j").unwrap_err().to_string();
        assert!(e.contains("unsafe path"), "{e}");
    }
    #[cfg(unix)]
    #[test]
    fn rejects_symlink_escape_and_write_through_symlink() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let a = Ar::new().jre("lib/server").symlink("lib/out", "../../../etc").write(t.path(), "s.tar.xz");
        let e = run(a, &rt, "j").unwrap_err().to_string();
        assert!(e.contains("symlink escapes"), "{e}");
        let b = Ar::new().jre("lib/server").symlink("lnk", "lib").file("lnk/pwn.txt", b"x", 0o644).write(t.path(), "w.tar.xz");
        let e = run(b, &rt, "j2").unwrap_err().to_string();
        assert!(e.contains("through a symlink"), "{e}");
        let ok = Ar::new().jre("lib/server").symlink("lib/alias", "server").write(t.path(), "ok.tar.xz");
        assert!(run(ok, &rt, "j3").is_ok()); // inside-root relative link is fine
    }
    #[test]
    fn rejects_incomplete_runtimes_and_cleans_up() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let no_lib = Ar::new().file("release", b"JAVA_VERSION=\"17\"", 0o644).write(t.path(), "a.tar.xz");
        assert!(run(no_lib, &rt, "a").is_err());
        let no_rel = Ar::new().file("lib/server/libjvm.so", b"x", 0o644).write(t.path(), "b.tar.xz");
        assert!(run(no_rel, &rt, "b").is_err());
        assert_eq!(fs::read_dir(&rt).unwrap().count(), 0);
    }
    #[test]
    fn enforces_size_limit_and_rejects_garbage() {
        let t = tempfile::tempdir().unwrap(); let rt = t.path().join("rt");
        let big = Ar::new().jre("lib/server").file("blob", &vec![0u8; 5000], 0o644).write(t.path(), "big.tar.xz");
        let e = install_from_archive(&big, &rt, "j", Limits { max_total_bytes: 1000, max_entries: 100 }).unwrap_err().to_string();
        assert!(e.contains("larger than the allowed"), "{e}");
        let junk = t.path().join("junk.tar.xz"); fs::write(&junk, b"not an archive").unwrap();
        assert!(run(junk, &rt, "j").is_err());
    }
    #[test]
    fn bad_ids_are_rejected() {
        let t = tempfile::tempdir().unwrap();
        let a = Ar::new().jre("lib/server").write(t.path(), "a.tar.xz");
        for id in ["../x", "a/b", ".hidden", ""] { assert!(run(a.clone(), &t.path().join("rt"), id).is_err(), "{id}"); }
    }

    /// Real-archive check, skipped unless pointed at downloaded parts:
    /// `SWIFT_REAL_JRE_PARTS="universal.tar.xz:bin-arm64.tar.xz" cargo test -p swift-runtime -- --ignored real_runtime`
    #[test]
    #[ignore]
    fn real_runtime() {
        let parts = std::env::var("SWIFT_REAL_JRE_PARTS").expect("set SWIFT_REAL_JRE_PARTS");
        let paths: Vec<PathBuf> = parts.split(':').map(PathBuf::from).collect();
        let refs: Vec<&Path> = paths.iter().map(PathBuf::as_path).collect();
        let t = tempfile::tempdir().unwrap();
        let r = install_from_archives(&refs, t.path(), "real", Limits::default()).unwrap();
        eprintln!("installed: major={} libjvm={}", r.java_major, r.libjvm.display());
        assert!(r.path.join("lib/modules").is_file());
        assert!(r.libjvm.is_file());
    }

    // ---- end-to-end: download two parts from a local server, verify, overlay, install ----
    use std::io::{BufRead, Write as _};
    use std::net::TcpListener;
    use std::sync::atomic::{AtomicBool, Ordering};

    fn serve(files: Vec<(String, Vec<u8>)>) -> String {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", l.local_addr().unwrap());
        std::thread::spawn(move || for s in l.incoming().flatten() {
            let files = files.clone();
            std::thread::spawn(move || {
                let mut r = io::BufReader::new(s.try_clone().unwrap()); let mut s = s;
                let mut first = String::new(); r.read_line(&mut first).unwrap();
                let path = first.split_whitespace().nth(1).unwrap_or("/").to_string();
                loop { let mut h = String::new(); if r.read_line(&mut h).unwrap_or(0) == 0 || h == "\r\n" { break; } }
                match files.iter().find(|(p, _)| *p == path) {
                    Some((_, b)) => { let _ = write!(s, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", b.len()); let _ = s.write_all(b); }
                    None => { let _ = write!(s, "HTTP/1.1 404 NF\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); }
                }
            });
        });
        base
    }
    fn sha(b: &[u8]) -> String { use sha2::{Digest, Sha256}; hex::encode(Sha256::digest(b)) }
    fn part(url: String, b: &[u8]) -> crate::catalog::Part { crate::catalog::Part { url, sha256: sha(b), size: b.len() as u64 } }
    fn read(p: PathBuf) -> Vec<u8> { fs::read(p).unwrap() }

    #[test]
    fn downloads_verifies_and_installs_two_parts() {
        let t = tempfile::tempdir().unwrap();
        let uni = read(Ar::new().file("lib/modules", &vec![1u8; 20_000], 0o644).write(t.path(), "u.tar.xz"));
        let bin = read(Ar::new().file("release", b"JAVA_VERSION=\"21.0.13.1\"", 0o644).file("lib/server/libjvm.so", b"\x7fELF", 0o755).write(t.path(), "b.tar.xz"));
        let base = serve(vec![("/u".into(), uni.clone()), ("/b".into(), bin.clone())]);
        let parts = [part(format!("{base}/u"), &uni), part(format!("{base}/b"), &bin)];
        let rt = t.path().join("rt");
        let last = std::cell::Cell::new(0u64);
        let cb = |p: InstallProgress| { assert!(p.downloaded <= p.total); last.set(p.downloaded); };
        let r = install_parts("jre21", &parts, &rt, None, Some(&cb)).unwrap();
        assert_eq!(r.java_major, 21);
        assert_eq!(last.get(), (uni.len() + bin.len()) as u64);
        assert!(rt.join("jre21/lib/modules").is_file());
        assert!(fs::read_dir(&rt).unwrap().flatten().all(|e| !e.file_name().to_string_lossy().contains("download")), "temp downloads cleaned");
    }
    #[test]
    fn tampered_part_is_refused_and_nothing_installed() {
        let t = tempfile::tempdir().unwrap();
        let uni = read(Ar::new().file("lib/modules", b"x", 0o644).write(t.path(), "u.tar.xz"));
        let bin = read(Ar::new().file("release", b"JAVA_VERSION=\"21\"", 0o644).file("lib/server/libjvm.so", b"x", 0o644).write(t.path(), "b.tar.xz"));
        let mut evil = bin.clone(); let n = evil.len() / 2; evil[n] ^= 0xFF;
        let base = serve(vec![("/u".into(), uni.clone()), ("/b".into(), evil)]);
        let parts = [part(format!("{base}/u"), &uni), part(format!("{base}/b"), &bin)]; // digest of the genuine file
        let rt = t.path().join("rt");
        let e = install_parts("j", &parts, &rt, None, None).unwrap_err();
        assert!(matches!(e, Error::Checksum { .. }), "{e:?}");
        assert!(discover(&rt).is_empty());
        assert!(fs::read_dir(&rt).unwrap().count() == 0);
    }
    #[test]
    fn cancel_stops_install() {
        let t = tempfile::tempdir().unwrap();
        let uni = read(Ar::new().file("lib/modules", b"x", 0o644).write(t.path(), "u.tar.xz"));
        let base = serve(vec![("/u".into(), uni.clone())]);
        let flag = AtomicBool::new(true);
        let e = install_parts("j", &[part(format!("{base}/u"), &uni)], &t.path().join("rt"), Some(&flag), None).unwrap_err();
        assert!(matches!(e, Error::Cancelled));
        flag.store(false, Ordering::Relaxed);
    }
    #[test]
    fn install_entry_refuses_plain_http() {
        let t = tempfile::tempdir().unwrap();
        let e = RuntimeEntry { id: "j".into(), java_major: 21, arch: "arm64-v8a".into(), parts: vec![part("http://x/u".into(), b"x")], source: String::new() };
        assert!(install_entry(&e, t.path(), None, None).is_err());
    }
}
