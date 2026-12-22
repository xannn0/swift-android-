use std::fs;
use std::path::{Path, PathBuf};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct InstalledRuntime { pub id: String, pub java_major: u32, pub path: PathBuf, pub libjvm: PathBuf }

/// `1.8.0_292` -> 8, `17.0.2` -> 17, `21` -> 21, `9-ea` -> 9.
pub fn parse_major(version: &str) -> Option<u32> {
    let v = version.trim().trim_matches('"');
    let mut parts = v.split(['.', '_', '-', '+']);
    let first: u32 = parts.next()?.parse().ok()?;
    if first == 1 { parts.next()?.parse().ok() } else { Some(first) }
}

/// Read `JAVA_VERSION` from the JRE's `release` file.
pub fn read_release_major(jre: &Path) -> Option<u32> {
    let text = fs::read_to_string(jre.join("release")).ok()?;
    text.lines().find_map(|l| l.strip_prefix("JAVA_VERSION=")).and_then(parse_major)
}

/// Locate `libjvm.so` (`lib/server/` on 9+, `lib/<arch>/server/` on 8), within a bounded depth.
pub fn find_libjvm(jre: &Path) -> Option<PathBuf> {
    fn walk(dir: &Path, depth: u32) -> Option<PathBuf> {
        for e in fs::read_dir(dir).ok()?.flatten() {
            let p = e.path();
            if p.is_file() && p.file_name().map_or(false, |n| n == "libjvm.so") { return Some(p); }
            if depth > 0 && p.is_dir() && !p.is_symlink() { if let Some(f) = walk(&p, depth - 1) { return Some(f); } }
        }
        None
    }
    walk(&jre.join("lib"), 3)
}

/// All usable runtimes under `<runtimes_dir>/<id>/`. Directories that are incomplete
/// (no `release`, no `libjvm.so`, leftover `.tmp`) are ignored rather than guessed at.
pub fn discover(runtimes_dir: &Path) -> Vec<InstalledRuntime> {
    let Ok(rd) = fs::read_dir(runtimes_dir) else { return vec![] };
    let mut out: Vec<_> = rd.flatten().filter_map(|e| {
        let path = e.path();
        let id = e.file_name().to_string_lossy().into_owned();
        if !path.is_dir() || id.ends_with(".tmp") || id.starts_with('.') { return None; }
        let java_major = read_release_major(&path)?;
        let libjvm = find_libjvm(&path)?;
        Some(InstalledRuntime { id, java_major, path, libjvm })
    }).collect();
    out.sort_by(|a, b| a.java_major.cmp(&b.java_major).then(a.id.cmp(&b.id)));
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    pub fn fake_jre(root: &Path, id: &str, version: &str, libdir: &str) {
        let d = root.join(id);
        fs::create_dir_all(d.join(libdir)).unwrap();
        fs::write(d.join("release"), format!("JAVA_VERSION=\"{version}\"\nOS_ARCH=\"aarch64\"\n")).unwrap();
        fs::write(d.join(libdir).join("libjvm.so"), b"\x7fELF").unwrap();
    }
    #[test]
    fn majors() {
        assert_eq!(parse_major("1.8.0_292"), Some(8));
        assert_eq!(parse_major("\"17.0.2\""), Some(17));
        assert_eq!(parse_major("21"), Some(21));
        assert_eq!(parse_major("9-ea"), Some(9));
        assert_eq!(parse_major("junk"), None);
    }
    #[test]
    fn discovers_complete_runtimes_only() {
        let t = tempfile::tempdir().unwrap();
        fake_jre(t.path(), "jre8", "1.8.0_292", "lib/aarch64/server");
        fake_jre(t.path(), "jre17", "17.0.2", "lib/server");
        fs::create_dir_all(t.path().join("half")).unwrap();                 // no release
        fake_jre(t.path(), "jre21.tmp", "21.0.1", "lib/server");            // staging dir
        fs::create_dir_all(t.path().join("nolib")).unwrap();
        fs::write(t.path().join("nolib/release"), "JAVA_VERSION=\"17\"").unwrap(); // no libjvm
        let found: Vec<_> = discover(t.path()).into_iter().map(|r| (r.id, r.java_major)).collect();
        assert_eq!(found, [("jre8".to_string(), 8), ("jre17".to_string(), 17)]);
    }
    #[test]
    fn missing_dir_is_empty() { assert!(discover(Path::new("/nonexistent/x")).is_empty()); }
}
