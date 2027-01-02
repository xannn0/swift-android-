//! Mods, resource packs, shader packs and modpacks from Modrinth (public API, no key needed).
//! This crate only builds URLs, reads Modrinth's JSON, picks a file and downloads it to a profile folder.
//! The app does the HTTP for JSON; downloads go through the checked downloader, to one host only.
use serde::Deserialize;
use std::fs;
use std::path::Path;
use std::sync::atomic::AtomicBool;
use swift_core::{Error, Result};
use swift_downloader::{download, Checksum, Options};

pub const API: &str = "https://api.modrinth.com/v2";
pub const CDN: &str = "https://cdn.modrinth.com/";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind { Mod, ResourcePack, ShaderPack, Modpack }

impl Kind {
    pub fn parse(s: &str) -> Option<Kind> {
        Some(match s { "mod" => Kind::Mod, "resourcepack" => Kind::ResourcePack, "shader" => Kind::ShaderPack, "modpack" => Kind::Modpack, _ => return None })
    }
    pub fn project_type(self) -> &'static str { match self { Kind::Mod => "mod", Kind::ResourcePack => "resourcepack", Kind::ShaderPack => "shader", Kind::Modpack => "modpack" } }
    /// Folder inside a profile.
    pub fn folder(self) -> &'static str { match self { Kind::Mod => "mods", Kind::ResourcePack => "resourcepacks", Kind::ShaderPack => "shaderpacks", Kind::Modpack => "modpacks" } }
    fn extensions(self) -> &'static [&'static str] { match self { Kind::Mod => &[".jar"], Kind::Modpack => &[".mrpack"], _ => &[".zip"] } }
}

fn bad(m: impl Into<String>) -> Error { Error::Parse(m.into()) }

/// Percent-encode everything except unreserved characters.
pub fn encode(s: &str) -> String {
    let mut o = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') { o.push(b as char) } else { o.push_str(&format!("%{b:02X}")) }
    }
    o
}

/// Characters allowed in a game version or loader name used in a query.
fn plain(s: &str) -> bool { !s.is_empty() && s.len() <= 40 && s.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-' | b'_')) }

pub fn search_url(query: &str, kind: Kind, mc_version: Option<&str>, loader: Option<&str>, offset: u32) -> Result<String> {
    let mut facets = vec![format!("[\"project_type:{}\"]", kind.project_type())];
    if let Some(v) = mc_version { if !plain(v) { return Err(bad("bad game version")); } facets.push(format!("[\"versions:{v}\"]")); }
    if let (Some(l), Kind::Mod | Kind::Modpack) = (loader, kind) { if !plain(l) { return Err(bad("bad loader")); } facets.push(format!("[\"categories:{l}\"]")); }
    Ok(format!("{API}/search?query={}&facets={}&limit=20&offset={offset}&index=relevance", encode(query.trim()), encode(&format!("[{}]", facets.join(",")))))
}

pub fn versions_url(project_id: &str, mc_version: &str, loader: Option<&str>, kind: Kind) -> Result<String> {
    if !plain(project_id) || !plain(mc_version) { return Err(bad("bad project or game version")); }
    let mut u = format!("{API}/project/{project_id}/version?game_versions={}", encode(&format!("[\"{mc_version}\"]")));
    if let (Some(l), Kind::Mod | Kind::Modpack) = (loader, kind) { if !plain(l) { return Err(bad("bad loader")); } u.push_str(&format!("&loaders={}", encode(&format!("[\"{l}\"]")))); }
    Ok(u)
}

#[derive(Debug, PartialEq, Eq)]
pub struct Hit { pub id: String, pub title: String, pub description: String, pub author: String, pub downloads: u64, pub icon_url: Option<String> }

#[derive(Deserialize)] struct SearchResp { hits: Vec<RawHit> }
#[derive(Deserialize)] struct RawHit { project_id: String, title: String, #[serde(default)] description: String, #[serde(default)] author: String, #[serde(default)] downloads: u64, icon_url: Option<String> }

pub fn parse_search(json: &str) -> Result<Vec<Hit>> {
    let r: SearchResp = serde_json::from_str(json).map_err(|e| bad(format!("search result: {e}")))?;
    Ok(r.hits.into_iter().filter(|h| plain(&h.project_id)).map(|h| Hit {
        id: h.project_id, title: h.title, description: h.description, author: h.author, downloads: h.downloads,
        icon_url: h.icon_url.filter(|u| u.starts_with(CDN)),
    }).collect())
}

#[derive(Debug, PartialEq, Eq)]
pub struct Pick { pub version_name: String, pub url: String, pub filename: String, pub sha512: String, pub size: u64 }

#[derive(Deserialize)] struct Ver { name: String, #[serde(default)] version_type: String, files: Vec<VFile> }
#[derive(Deserialize)] struct VFile { url: String, filename: String, #[serde(default)] primary: bool, #[serde(default)] size: u64, hashes: Hashes }
#[derive(Deserialize)] struct Hashes { #[serde(default)] sha512: String }

/// A file name that is just a name: no folders, no dots at the start, a known extension.
pub fn safe_filename(name: &str, kind: Kind) -> bool {
    !name.is_empty() && name.len() <= 150 && !name.starts_with('.') && !name.contains(['/', '\\', '\0'])
        && kind.extensions().iter().any(|e| name.to_ascii_lowercase().ends_with(e))
}

/// The newest release (or newest of anything if no release exists), and its main file.
/// If a version's file can't be used (odd name, no hash), the next newest version is tried before giving up.
pub fn pick(json: &str, kind: Kind) -> Result<Pick> {
    let vs: Vec<Ver> = serde_json::from_str(json).map_err(|e| bad(format!("version list: {e}")))?;
    if vs.is_empty() { return Err(bad("no version for this game version and loader")); }
    let ordered = vs.iter().filter(|v| v.version_type == "release").chain(vs.iter().filter(|v| v.version_type != "release"));
    let mut last = bad("version has no files");
    for v in ordered {
        let Some(f) = v.files.iter().find(|f| f.primary).or_else(|| v.files.first()) else { continue };
        // A file that is not from Modrinth or has a bad name is never skipped past: that is a reason to stop.
        if !f.url.starts_with(CDN) { return Err(bad("file is not hosted on Modrinth's CDN")); }
        if !safe_filename(&f.filename, kind) { return Err(bad(format!("unexpected file name {:?}", f.filename))); }
        // A version with no hash to check is skipped; the next newest one is tried.
        if f.hashes.sha512.len() != 128 { last = bad("file has no SHA-512 to check"); continue; }
        return Ok(Pick { version_name: v.name.clone(), url: f.url.clone(), filename: f.filename.clone(), sha512: f.hashes.sha512.clone(), size: f.size });
    }
    Err(last)
}

/// Download one picked file into `dir/<filename>` after checking it. Nothing is left behind on failure.
pub fn install(p: &Pick, kind: Kind, dir: &Path, cancel: Option<&AtomicBool>, on_progress: Option<&dyn Fn(u64, u64)>) -> Result<()> {
    if !p.url.starts_with(CDN) || !safe_filename(&p.filename, kind) { return Err(bad("refusing this download")); }
    fs::create_dir_all(dir).map_err(|e| Error::io(dir, e))?;
    let cb = |pr: swift_downloader::Progress| { if let Some(f) = on_progress { f(pr.downloaded, p.size.max(pr.downloaded)); } };
    let opts = Options { cancel, on_progress: Some(&cb), ..Options::default() };
    download(&p.url, &dir.join(&p.filename), &Checksum::Sha512(p.sha512.clone()), &opts)?;
    Ok(())
}

#[derive(Debug, PartialEq, Eq)]
pub struct Entry { pub name: String, pub size: u64 }

/// Files in a profile folder, newest name last. Only plain files.
pub fn list(dir: &Path) -> Vec<Entry> {
    let mut v: Vec<Entry> = fs::read_dir(dir).into_iter().flatten().flatten()
        .filter(|e| e.path().is_file()).filter_map(|e| {
            let name = e.file_name().into_string().ok()?;
            (!name.starts_with('.') && !name.ends_with(".part")).then(|| Entry { name, size: e.metadata().map(|m| m.len()).unwrap_or(0) })
        }).collect();
    v.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    v
}

pub fn remove(dir: &Path, name: &str) -> Result<()> {
    if name.is_empty() || name.starts_with('.') || name.contains(['/', '\\', '\0']) { return Err(bad("bad file name")); }
    let p = dir.join(name);
    if !p.is_file() { return Err(bad("file not found")); }
    fs::remove_file(&p).map_err(|e| Error::io(&p, e))
}

#[cfg(test)]
mod tests {
    use super::*;
    const SEARCH: &str = r#"{"hits":[{"project_id":"AANobbMI","slug":"sodium","title":"Sodium","description":"Modern rendering engine","author":"jellysquid3","downloads":12345,"icon_url":"https://cdn.modrinth.com/data/AANobbMI/icon.png"},
        {"project_id":"bad id!","title":"Evil","downloads":1},{"project_id":"gvQqBUqZ","title":"Lithium","icon_url":"https://evil.example/x.png"}],"offset":0,"limit":20,"total_hits":3}"#;
    fn hash() -> String { "a".repeat(128) }
    fn versions(url: &str, file: &str) -> String {
        format!(r#"[{{"name":"beta build","version_type":"beta","files":[{{"url":"{CDN}data/x/versions/b/b.jar","filename":"b.jar","primary":true,"size":1,"hashes":{{"sha512":"{h}"}}}}]}},
                   {{"name":"1.0 release","version_type":"release","files":[{{"url":"{CDN}data/x/versions/r/extra.jar","filename":"extra.jar","primary":false,"size":1,"hashes":{{"sha512":"{h}"}}}},
                      {{"url":"{url}","filename":"{file}","primary":true,"size":99,"hashes":{{"sha512":"{h}"}}}}]}}]"#, h = hash())
    }

    #[test]
    fn urls_are_built_and_encoded() {
        let u = search_url("fast render", Kind::Mod, Some("1.21.4"), Some("fabric"), 20).unwrap();
        assert!(u.starts_with("https://api.modrinth.com/v2/search?query=fast%20render&facets="));
        assert!(u.contains("project_type%3Amod") && u.contains("versions%3A1.21.4") && u.contains("categories%3Afabric") && u.ends_with("&index=relevance"));
        assert!(u.contains("offset=20"));
        // Loaders only filter mods and modpacks.
        assert!(!search_url("", Kind::ShaderPack, Some("1.21.4"), Some("fabric"), 0).unwrap().contains("categories"));
        assert!(search_url("x", Kind::Mod, Some("1.21\"],[\"x"), None, 0).is_err());
        let v = versions_url("AANobbMI", "1.21.4", Some("fabric"), Kind::Mod).unwrap();
        assert!(v.contains("/project/AANobbMI/version?game_versions=%5B%221.21.4%22%5D&loaders=%5B%22fabric%22%5D"));
        assert!(versions_url("../x", "1.21.4", None, Kind::Mod).is_err());
    }
    #[test]
    fn search_results_are_read_and_filtered() {
        let h = parse_search(SEARCH).unwrap();
        assert_eq!(h.len(), 2, "an id with odd characters is dropped");
        assert_eq!(h[0], Hit { id: "AANobbMI".into(), title: "Sodium".into(), description: "Modern rendering engine".into(), author: "jellysquid3".into(), downloads: 12345, icon_url: Some("https://cdn.modrinth.com/data/AANobbMI/icon.png".into()) });
        assert_eq!(h[1].icon_url, None, "icons only from Modrinth's CDN");
        assert!(parse_search("not json").is_err());
    }
    #[test]
    fn pick_prefers_release_and_its_primary_file() {
        let url = format!("{CDN}data/x/versions/r/mod-1.0.jar");
        let p = pick(&versions(&url, "mod-1.0.jar"), Kind::Mod).unwrap();
        assert_eq!((p.version_name.as_str(), p.filename.as_str(), p.size), ("1.0 release", "mod-1.0.jar", 99));
        assert_eq!(p.url, url);
        assert!(pick("[]", Kind::Mod).unwrap_err().to_string().contains("no version"));
    }
    #[test]
    fn pick_refuses_unsafe_files() {
        assert!(pick(&versions("https://evil.example/m.jar", "m.jar"), Kind::Mod).is_err());
        for name in ["../m.jar", "a/b.jar", ".hidden.jar", "m.exe", "m.jar.sh", ""] {
            assert!(pick(&versions(&format!("{CDN}m.jar"), name), Kind::Mod).is_err(), "{name}");
        }
        assert!(pick(&versions(&format!("{CDN}p.zip"), "pack.zip"), Kind::ResourcePack).is_ok());
        assert!(pick(&versions(&format!("{CDN}p.zip"), "pack.jar"), Kind::ResourcePack).is_err());
        let no_hash = versions(&format!("{CDN}m.jar"), "m.jar").replace(&hash(), "short");
        assert!(pick(&no_hash, Kind::Mod).unwrap_err().to_string().contains("SHA-512"));
    }
    #[test]
    fn list_and_remove_stay_inside_the_folder() {
        let d = tempfile::tempdir().unwrap();
        fs::write(d.path().join("B.jar"), b"bb").unwrap();
        fs::write(d.path().join("a.jar"), b"a").unwrap();
        fs::write(d.path().join("c.jar.part"), b"x").unwrap();
        fs::create_dir(d.path().join("sub")).unwrap();
        assert_eq!(list(d.path()), vec![Entry { name: "a.jar".into(), size: 1 }, Entry { name: "B.jar".into(), size: 2 }]);
        assert!(remove(d.path(), "../x").is_err() && remove(d.path(), "sub").is_err() && remove(d.path(), "nope.jar").is_err());
        remove(d.path(), "a.jar").unwrap();
        assert_eq!(list(d.path()).len(), 1);
        assert!(list(&d.path().join("missing")).is_empty());
    }
    #[test]
    fn install_refuses_other_hosts() {
        let d = tempfile::tempdir().unwrap();
        let p = Pick { version_name: "v".into(), url: "https://evil.example/m.jar".into(), filename: "m.jar".into(), sha512: hash(), size: 1 };
        assert!(install(&p, Kind::Mod, d.path(), None, None).is_err());
        assert!(list(d.path()).is_empty());
    }
}
