//! Extra files the game needs that Android doesn't provide: Android builds of LWJGL (jars and native
//! libraries), OpenAL and the GL translators. Each component is downloaded from a pinned URL,
//! checked against a pinned SHA-256, and only then swapped into place, so a half-finished download never
//! looks installed.
use crate::Hosts;
use serde::Deserialize;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use swift_core::{Error, Result};
use swift_downloader::{download, Checksum, Options};

#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Item {
    /// Saved as `<component>/<dest>`.
    File { url: String, sha256: String, size: u64, dest: String },
    /// A zip or AAR: files directly under `prefix` are saved into the folder `<component>/<dest>`.
    Zip { url: String, sha256: String, size: u64, prefix: String, dest: String },
}

impl Item {
    fn url(&self) -> &str { match self { Item::File { url, .. } | Item::Zip { url, .. } => url } }
    fn sha256(&self) -> &str { match self { Item::File { sha256, .. } | Item::Zip { sha256, .. } => sha256 } }
    fn size(&self) -> u64 { match self { Item::File { size, .. } | Item::Zip { size, .. } => *size } }
    fn dest(&self) -> &str { match self { Item::File { dest, .. } | Item::Zip { dest, .. } => dest } }
}

#[derive(Clone, Debug, Deserialize)]
pub struct Component {
    pub id: String,
    pub label: String,
    pub items: Vec<Item>,
    /// Where it came from and under which licence.
    #[serde(default)]
    pub source: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct Catalog { pub components: Vec<Component> }

fn bad(m: impl Into<String>) -> Error { Error::Parse(m.into()) }

fn plain_name(s: &str) -> bool {
    !s.is_empty() && s != "." && s != ".." && !s.contains(['/', '\\', '\0']) && !s.starts_with('.')
}

/// A relative path made only of plain names.
fn safe_rel(p: &str) -> bool { !p.is_empty() && p.split('/').all(plain_name) }

impl Catalog {
    pub fn parse(json: &str) -> Result<Self> {
        let c: Catalog = serde_json::from_str(json)?;
        for comp in &c.components { comp.validate()?; }
        Ok(c)
    }
    pub fn get(&self, id: &str) -> Option<&Component> { self.components.iter().find(|c| c.id == id) }
}

impl Component {
    /// Catalog entries must be pinned and safe: a bad entry fails loudly, never half-installs.
    pub fn validate(&self) -> Result<()> { self.validate_inner(false) }

    fn validate_inner(&self, allow_http: bool) -> Result<()> {
        if !plain_name(&self.id) { return Err(bad(format!("unsafe component id {:?}", self.id))); }
        if self.items.is_empty() { return Err(bad(format!("component {} has nothing to install", self.id))); }
        for it in &self.items {
            let s = it.sha256();
            if s.len() != 64 || !s.bytes().all(|b| b.is_ascii_hexdigit()) { return Err(bad(format!("{}: sha256 must be 64 hex digits", self.id))); }
            if !allow_http && !it.url().starts_with("https://") { return Err(bad(format!("{}: only https downloads", self.id))); }
            if !safe_rel(it.dest()) { return Err(bad(format!("{}: unsafe destination {:?}", self.id, it.dest()))); }
            if it.size() == 0 { return Err(bad(format!("{}: size missing", self.id))); }
            if let Item::Zip { prefix, .. } = it {
                if prefix.is_empty() || prefix.contains("..") || prefix.starts_with('/') || !prefix.ends_with('/') { return Err(bad(format!("{}: bad zip prefix {prefix:?}", self.id))); }
            }
        }
        Ok(())
    }
    pub fn total_bytes(&self) -> u64 { self.items.iter().map(Item::size).sum() }
}

#[derive(Clone, Copy, Debug)]
pub struct Progress { pub done: u64, pub total: u64 }

/// `<components_dir>/<id>` once fully installed.
pub fn installed_path(components_dir: &Path, id: &str) -> Option<PathBuf> {
    let p = components_dir.join(id);
    (plain_name(id) && p.join(".complete").is_file()).then_some(p)
}

fn extract_zip(archive: &Path, prefix: &str, out_dir: &Path) -> Result<usize> {
    let f = fs::File::open(archive).map_err(|e| Error::io(archive, e))?;
    let mut zip = zip::ZipArchive::new(f).map_err(|e| bad(format!("not a valid archive: {e}")))?;
    fs::create_dir_all(out_dir).map_err(|e| Error::io(out_dir, e))?;
    let mut n = 0;
    for i in 0..zip.len() {
        let mut e = zip.by_index(i).map_err(|e| bad(format!("archive entry: {e}")))?;
        if e.is_dir() { continue; }
        let Some(name) = e.name().strip_prefix(prefix).map(String::from) else { continue };
        if !plain_name(&name) { continue; } // only files directly under the prefix
        if e.size() > 64 << 20 { return Err(bad(format!("{name} is unexpectedly large"))); }
        let dest = out_dir.join(&name);
        let mut data = Vec::with_capacity(e.size() as usize);
        e.read_to_end(&mut data).map_err(|e| bad(format!("reading {name}: {e}")))?;
        let mut out = fs::File::create(&dest).map_err(|e| Error::io(&dest, e))?;
        out.write_all(&data).map_err(|e| Error::io(&dest, e))?;
        n += 1;
    }
    Ok(n)
}

pub fn install(comp: &Component, components_dir: &Path, cancel: Option<&AtomicBool>, on_progress: Option<&dyn Fn(Progress)>) -> Result<PathBuf> {
    comp.validate()?;
    install_with(comp, components_dir, &Hosts::Only(vec!["raw.githubusercontent.com".into()]), cancel, on_progress)
}

pub(crate) fn install_with(
    comp: &Component, components_dir: &Path, hosts: &Hosts, cancel: Option<&AtomicBool>, on_progress: Option<&dyn Fn(Progress)>,
) -> Result<PathBuf> {
    comp.validate_inner(true)?;
    for it in &comp.items { hosts.check(it.url())?; }
    fs::create_dir_all(components_dir).map_err(|e| Error::io(components_dir, e))?;
    let staging = components_dir.join(format!(".{}.tmp", comp.id));
    let _ = fs::remove_dir_all(&staging);
    fs::create_dir_all(&staging).map_err(|e| Error::io(&staging, e))?;
    let total = comp.total_bytes();
    let result = (|| -> Result<()> {
        let mut before = 0u64;
        for (i, it) in comp.items.iter().enumerate() {
            let base = before;
            let cb = |p: swift_downloader::Progress| { if let Some(f) = on_progress { f(Progress { done: base + p.downloaded, total }); } };
            let opts = Options { cancel, on_progress: Some(&cb), ..Options::default() };
            match it {
                Item::File { url, sha256, dest, .. } => {
                    let target = staging.join(dest);
                    if let Some(dir) = target.parent() { fs::create_dir_all(dir).map_err(|e| Error::io(dir, e))?; }
                    download(url, &target, &Checksum::Sha256(sha256.clone()), &opts).map_err(|e| if matches!(e, Error::Cancelled) { e } else { bad(format!("{dest}: {e}")) })?;
                }
                Item::Zip { url, sha256, prefix, dest, .. } => {
                    let tmp = staging.join(format!("archive{i}.download"));
                    download(url, &tmp, &Checksum::Sha256(sha256.clone()), &opts).map_err(|e| if matches!(e, Error::Cancelled) { e } else { bad(format!("{dest}: {e}")) })?;
                    let n = extract_zip(&tmp, prefix, &staging.join(dest))?;
                    let _ = fs::remove_file(&tmp);
                    if n == 0 { return Err(bad(format!("{dest}: the archive had no files under {prefix}"))); }
                }
            }
            before += it.size();
        }
        fs::write(staging.join(".complete"), b"ok").map_err(|e| Error::io(&staging, e))
    })();
    if let Err(e) = result { let _ = fs::remove_dir_all(&staging); return Err(e); }
    let final_dir = components_dir.join(&comp.id);
    let _ = fs::remove_dir_all(&final_dir);
    fs::rename(&staging, &final_dir).map_err(|e| Error::io(&final_dir, e))?;
    Ok(final_dir)
}

#[cfg(test)]
mod tests {
    use super::*;
    use sha2::{Digest, Sha256};
    use std::collections::HashMap;
    use std::io::{BufRead, BufReader};
    use std::net::TcpListener;

    fn sha(b: &[u8]) -> String { hex::encode(Sha256::digest(b)) }

    fn serve(files: HashMap<String, Vec<u8>>) -> String {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", l.local_addr().unwrap());
        std::thread::spawn(move || for s in l.incoming() {
            let Ok(mut s) = s else { break };
            let mut r = BufReader::new(s.try_clone().unwrap());
            let mut first = String::new(); r.read_line(&mut first).ok();
            loop { let mut x = String::new(); if r.read_line(&mut x).unwrap_or(0) == 0 || x == "\r\n" { break; } }
            let path = first.split_whitespace().nth(1).unwrap_or("/").to_string();
            match files.get(&path) {
                Some(b) => { let _ = write!(s, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", b.len()); let _ = s.write_all(b); }
                None => { let _ = write!(s, "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); }
            }
        });
        base
    }

    fn aar() -> Vec<u8> {
        let mut w = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
        let o = zip::write::SimpleFileOptions::default();
        for (n, d) in [("jni/arm64-v8a/libx.so", &b"x-lib"[..]), ("jni/arm64-v8a/liby.so", b"y-lib"), ("jni/x86/libx.so", b"wrong-arch"), ("jni/arm64-v8a/sub/deep.so", b"deep")] {
            w.start_file(n, o).unwrap(); w.write_all(d).unwrap();
        }
        w.finish().unwrap().into_inner()
    }

    fn comp(base: &str, jar: &[u8], aar: &[u8]) -> Component {
        Component {
            id: "demo".into(), label: "Demo".into(), source: String::new(),
            items: vec![
                Item::File { url: format!("{base}/a.jar"), sha256: sha(jar), size: jar.len() as u64, dest: "jars/a.jar".into() },
                Item::Zip { url: format!("{base}/n.aar"), sha256: sha(aar), size: aar.len() as u64, prefix: "jni/arm64-v8a/".into(), dest: "natives".into() },
            ],
        }
    }
    fn local() -> Hosts { Hosts::Only(vec!["127.0.0.1".into()]) }

    #[test]
    fn installs_files_and_extracts_only_the_wanted_folder() {
        let (jar, aar) = (b"jar-bytes".to_vec(), aar());
        let base = serve(HashMap::from([("/a.jar".to_string(), jar.clone()), ("/n.aar".to_string(), aar.clone())]));
        let d = tempfile::tempdir().unwrap();
        let p = install_with(&comp(&base, &jar, &aar), d.path(), &local(), None, None).unwrap();
        assert_eq!(fs::read(p.join("jars/a.jar")).unwrap(), jar);
        assert_eq!(fs::read(p.join("natives/libx.so")).unwrap(), b"x-lib");
        assert!(p.join("natives/liby.so").is_file());
        assert!(!p.join("natives/deep.so").exists(), "nested files and other architectures are not extracted");
        assert_eq!(installed_path(d.path(), "demo"), Some(p));
        assert!(!d.path().join(".demo.tmp").exists());
    }
    #[test]
    fn bad_checksum_installs_nothing() {
        let (jar, aar) = (b"jar-bytes".to_vec(), aar());
        let base = serve(HashMap::from([("/a.jar".to_string(), b"tampered".to_vec()), ("/n.aar".to_string(), aar.clone())]));
        let d = tempfile::tempdir().unwrap();
        let e = install_with(&comp(&base, &jar, &aar), d.path(), &local(), None, None).unwrap_err().to_string();
        assert!(e.contains("jars/a.jar"), "{e}");
        assert!(installed_path(d.path(), "demo").is_none());
        assert!(!d.path().join(".demo.tmp").exists() && !d.path().join("demo").exists());
    }
    #[test]
    fn a_reinstall_replaces_the_old_copy() {
        let (jar, aar) = (b"jar-bytes".to_vec(), aar());
        let base = serve(HashMap::from([("/a.jar".to_string(), jar.clone()), ("/n.aar".to_string(), aar.clone())]));
        let d = tempfile::tempdir().unwrap();
        let c = comp(&base, &jar, &aar);
        let p = install_with(&c, d.path(), &local(), None, None).unwrap();
        fs::write(p.join("stale.txt"), "x").unwrap();
        install_with(&c, d.path(), &local(), None, None).unwrap();
        assert!(!p.join("stale.txt").exists());
    }
    #[test]
    fn the_real_install_only_talks_to_github_raw() {
        let mut c = comp("https://example.com", b"j", &aar());
        assert!(install(&c, Path::new("/nonexistent/x"), None, None).unwrap_err().to_string().contains("not allowed"));
        c.items.clear();
        assert!(c.validate().is_err());
    }
    #[test]
    fn catalog_entries_are_validated() {
        let ok = r#"{"components":[{"id":"x","label":"X","items":[{"kind":"file","url":"https://raw.githubusercontent.com/a","sha256":"0000000000000000000000000000000000000000000000000000000000000000","size":1,"dest":"a/b.jar"}]}]}"#;
        assert!(Catalog::parse(ok).is_ok());
        for broken in [ok.replace("a/b.jar", "../b.jar"), ok.replace("https://", "http://"), ok.replace("\"x\",\"label", "\"../x\",\"label"), ok.replace("0000000000000000000000000000000000000000000000000000000000000000", "abc")] {
            assert!(Catalog::parse(&broken).is_err(), "{broken}");
        }
    }
    #[test]
    fn the_shipped_catalog_is_valid() {
        let c = Catalog::parse(include_str!("../../../catalog/components.json")).unwrap();
        for id in ["lwjgl-3.3.3", "openal-soft", "gl4es-114", "ng-gl4es", "mobileglues"] { assert!(c.get(id).is_some(), "{id}"); }
    }
}
