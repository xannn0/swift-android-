//! Installing a vanilla Minecraft version: version JSON, client jar, libraries, asset index and asset objects.
//!
//! Every file is checked against the SHA-1 Mojang publishes, downloads run in parallel, a half-finished install is
//! never listed as installed (the marker file is written last), and every URL must be on an allowed host.
pub mod components;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering::SeqCst};
use std::sync::Mutex;
use std::time::Duration;
use swift_core::{Error, Result};
use swift_downloader::{download, Checksum, Options, Progress};
use swift_minecraft::assets::parse_index;
use swift_minecraft::plan::{plan, safe_id};
use swift_minecraft::rules::TargetEnv;
use swift_minecraft::VersionJson;

pub const MARKER: &str = "swift-install.json";

/// Which servers an install may download from.
#[derive(Clone, Debug)]
pub enum Hosts {
    /// Mojang's own hosts, HTTPS only. The only choice the app uses.
    Mojang,
    /// An explicit list of hostnames (HTTP or HTTPS). For tests against a local server.
    Only(Vec<String>),
}

// launcher.mojang.com still hosts the game jars of older versions (1.12.2, 1.8.9 and so on).
const MOJANG_HOSTS: [&str; 6] = [
    "piston-meta.mojang.com", "piston-data.mojang.com", "launcher.mojang.com", "launchermeta.mojang.com", "libraries.minecraft.net",
    "resources.download.minecraft.net",
];

fn host_of(url: &str) -> Option<(&str, &str)> {
    let (scheme, rest) = url.split_once("://")?;
    let authority = rest.split(['/', '?', '#']).next()?;
    if authority.contains('@') { return None; }
    Some((scheme, authority.rsplit_once(':').map_or(authority, |(h, _)| h)))
}

impl Hosts {
    pub fn check(&self, url: &str) -> Result<()> {
        let bad = || Error::Parse(format!("download from a host that is not allowed: {url}"));
        let (scheme, host) = host_of(url).ok_or_else(bad)?;
        let ok = match self {
            Hosts::Mojang => scheme == "https" && MOJANG_HOSTS.contains(&host),
            Hosts::Only(list) => (scheme == "http" || scheme == "https") && list.iter().any(|h| h == host),
        };
        if ok { Ok(()) } else { Err(bad()) }
    }
}

#[derive(Clone, Debug)]
pub struct Config { pub hosts: Hosts, pub workers: usize, pub backoff: Duration, pub resources_url: String }

impl Config {
    pub fn mojang() -> Self { Config { hosts: Hosts::Mojang, workers: 6, backoff: Duration::from_millis(500), resources_url: swift_minecraft::assets::RESOURCES_URL.to_string() } }
}

/// The version's entry in Mojang's version manifest.
pub struct VersionRef<'a> { pub id: &'a str, pub url: &'a str, pub sha1: &'a str }

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct InstallProgress { pub bytes_done: u64, pub bytes_total: u64, pub files_done: u64, pub files_total: u64 }

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Installed { pub id: String, pub java_major: u32, pub main_class: String, pub asset_index: String }

/// Says which step failed, so a failure on a phone can be understood from the message alone.
fn step<T>(what: &str, r: Result<T>) -> Result<T> {
    r.map_err(|e| if matches!(e, Error::Cancelled) { e } else { Error::Other(format!("{what}: {e}")) })
}

struct Task { url: String, dest: PathBuf, sha1: Option<String>, size: u64 }

fn opts<'a>(cfg: &Config, stop: &'a AtomicBool, cb: Option<&'a dyn Fn(Progress)>) -> Options<'a> {
    Options { backoff_base: cfg.backoff, cancel: Some(stop), on_progress: cb, user_agent: "SwiftAndroid", ..Options::default() }
}

fn checksum(sha1: &Option<String>) -> Checksum { sha1.clone().map_or(Checksum::None, Checksum::Sha1) }

/// Downloads and verifies everything `v` needs under `game_dir`, then marks it installed.
/// `cancel` stops it early with [`Error::Cancelled`]. Safe to run again: files that are already valid are skipped,
/// so a cancelled or failed install resumes where it left off.
pub fn install_version(
    v: &VersionRef, game_dir: &Path, cfg: &Config, cancel: Option<&AtomicBool>, on_progress: Option<&(dyn Fn(InstallProgress) + Sync)>,
) -> Result<Installed> {
    let id = safe_id(v.id)?;
    cfg.hosts.check(v.url)?;
    let stop = AtomicBool::new(false);
    let user_cancelled = || cancel.map_or(false, |c| c.load(SeqCst));
    if user_cancelled() { return Err(Error::Cancelled); }

    // 1. Version JSON.
    let vdir = game_dir.join("versions").join(id);
    let json_path = vdir.join(format!("{id}.json"));
    step("version file", download(v.url, &json_path, &Checksum::Sha1(v.sha1.to_string()), &opts(cfg, &stop, None)))?;
    let ver = step("version file", VersionJson::parse(&fs::read_to_string(&json_path).map_err(|e| Error::io(&json_path, e))?))?;
    if ver.id != id { return Err(Error::Parse(format!("version file says {:?}, expected {id:?}", ver.id))); }
    if ver.inherits_from.is_some() { return Err(Error::Other("versions that build on another version are not supported by the vanilla installer".into())); }
    if !ver.downloads.contains_key("client") { return Err(Error::Other("this version has no client download".into())); }

    // 2. Asset index.
    let ai = ver.asset_index.clone().ok_or_else(|| Error::Parse("version has no asset index".into()))?;
    cfg.hosts.check(&ai.url)?;
    safe_id(&ai.id)?;
    let ai_path = game_dir.join("assets/indexes").join(format!("{}.json", ai.id));
    step("asset list", download(&ai.url, &ai_path, &checksum(&ai.sha1), &opts(cfg, &stop, None)))?;
    let objects = step("asset list", parse_index(&fs::read_to_string(&ai_path).map_err(|e| Error::io(&ai_path, e))?))?;

    // 3. Everything else, as one list.
    let p = step("file list", plan(&ver, &TargetEnv::android_arm64()))?;
    let mut tasks: Vec<Task> = vec![];
    for f in p.files {
        step("file list", cfg.hosts.check(&f.url))?;
        tasks.push(Task { url: f.url, dest: game_dir.join(&f.rel_path), sha1: f.sha1, size: f.size.unwrap_or(0) });
    }
    for o in &objects {
        let url = o.url_with(&cfg.resources_url);
        step("asset list", cfg.hosts.check(&url))?;
        tasks.push(Task { url, dest: game_dir.join(o.rel_path()), sha1: Some(o.hash.clone()), size: o.size });
    }
    let total = InstallProgress { bytes_total: tasks.iter().map(|t| t.size).sum(), files_total: tasks.len() as u64, ..Default::default() };

    // 4. Download in parallel.
    let bytes = AtomicU64::new(0);
    let files_done = AtomicU64::new(0);
    let next = AtomicUsize::new(0);
    let first_err: Mutex<Option<Error>> = Mutex::new(None);
    let finished = AtomicBool::new(false);
    let report = || { if let Some(cb) = on_progress { cb(InstallProgress { bytes_done: bytes.load(SeqCst), files_done: files_done.load(SeqCst), ..total }); } };
    report();
    std::thread::scope(|s| {
        // Turns the caller's cancel flag into the flag every download watches, so one failure can stop the rest too.
        s.spawn(|| while !finished.load(SeqCst) {
            if user_cancelled() { stop.store(true, SeqCst); }
            std::thread::sleep(Duration::from_millis(30));
        });
        let workers: Vec<_> = (0..cfg.workers.max(1)).map(|_| s.spawn(|| loop {
            if stop.load(SeqCst) { break; }
            let i = next.fetch_add(1, SeqCst);
            let Some(t) = tasks.get(i) else { break };
            let seen = std::cell::Cell::new(0u64);
            let cb = |p: Progress| {
                bytes.fetch_add(p.downloaded.saturating_sub(seen.get()), SeqCst);
                seen.set(p.downloaded.max(seen.get()));
                report();
            };
            match download(&t.url, &t.dest, &checksum(&t.sha1), &opts(cfg, &stop, Some(&cb))) {
                Ok(len) => {
                    bytes.fetch_add(len.saturating_sub(seen.get()), SeqCst); // files that were already valid, or unreported
                    files_done.fetch_add(1, SeqCst);
                    report();
                }
                Err(e) => {
                    let name = t.dest.file_name().map_or_else(String::new, |n| n.to_string_lossy().into_owned());
                    let e = step(&name, Err::<(), _>(e)).unwrap_err();
                    if let Ok(mut slot) = first_err.lock() { if slot.is_none() { *slot = Some(e); } }
                    stop.store(true, SeqCst);
                    break;
                }
            }
        })).collect();
        for w in workers { let _ = w.join(); }
        finished.store(true, SeqCst);
    });
    if user_cancelled() { return Err(Error::Cancelled); }
    if let Some(e) = first_err.into_inner().ok().flatten() { return Err(e); }

    // 5. Only now is it an installed version.
    let installed = Installed { id: id.to_string(), java_major: ver.java_version.as_ref().map_or(8, |j| j.major_version), main_class: ver.main_class.clone(), asset_index: ai.id };
    let marker = vdir.join(MARKER);
    let tmp = vdir.join(format!("{MARKER}.tmp"));
    fs::write(&tmp, serde_json::to_vec_pretty(&installed)?).map_err(|e| Error::io(&tmp, e))?;
    fs::rename(&tmp, &marker).map_err(|e| Error::io(&marker, e))?;
    Ok(installed)
}

/// Versions that finished installing, sorted by id. A folder without a valid marker is a failed install and is ignored.
pub fn list_installed(game_dir: &Path) -> Vec<Installed> {
    let mut out: Vec<Installed> = fs::read_dir(game_dir.join("versions")).into_iter().flatten().flatten()
        .filter_map(|e| fs::read_to_string(e.path().join(MARKER)).ok())
        .filter_map(|s| serde_json::from_str::<Installed>(&s).ok())
        .collect();
    out.sort_by(|a, b| a.id.cmp(&b.id));
    out
}

#[cfg(test)]
mod tests;
