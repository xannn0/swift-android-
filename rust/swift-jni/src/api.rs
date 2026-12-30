//! JVM-independent API. Every function takes and returns JSON strings so the Kotlin side
//! stays thin and these functions can be unit-tested without a JVM.
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::HashSet;
use swift_minecraft::{java, manifest::VersionManifest, version::VersionJson};
use swift_performance::{build_report_with, device::parse_meminfo, DeviceInfo, Profile, RuntimeCaps};

pub fn version() -> String { env!("CARGO_PKG_VERSION").to_string() }

fn ok(v: Value) -> String { json!({ "ok": v }).to_string() }
fn err(e: impl std::fmt::Display) -> String { json!({ "error": e.to_string() }).to_string() }

#[derive(Deserialize)]
struct ReportRequest {
    device: DeviceInfo,
    /// `null` = automatic
    profile: Option<Profile>,
    java_major: u32,
    /// Flags probed from the real runtime; `null` = not probed
    supported_flags: Option<Vec<String>>,
    /// User heap overrides in MB; `null` = recommended
    #[serde(default)]
    max_heap_mb: Option<u32>,
    #[serde(default)]
    min_heap_mb: Option<u32>,
}

/// Request: `{device, profile, java_major, supported_flags}` -> `{ok: Report}`
pub fn performance_report(request_json: &str) -> String {
    let req: ReportRequest = match serde_json::from_str(request_json) { Ok(r) => r, Err(e) => return err(e) };
    let caps = RuntimeCaps { java_major: req.java_major, supported_flags: req.supported_flags.map(|v| v.into_iter().collect::<HashSet<_>>()) };
    match serde_json::to_value(build_report_with(&req.device, req.profile, &caps, req.max_heap_mb, req.min_heap_mb)) { Ok(v) => ok(v), Err(e) => err(e) }
}

/// `/proc/meminfo` text -> `{ok: {total_mb, available_mb}}`
pub fn memory_from_meminfo(text: &str) -> String {
    match parse_meminfo(text) {
        Some((t, a)) => ok(json!({ "total_mb": t, "available_mb": a })),
        None => err("could not read memory information"),
    }
}

/// Version JSON text -> `{ok: {required_java}}`
pub fn required_java(version_json: &str) -> String {
    match VersionJson::parse(version_json) { Ok(v) => ok(json!({ "required_java": java::required_major(&v) })), Err(e) => err(e) }
}

/// Manifest JSON text -> `{ok: {latest_release, releases:[ids]}}`
pub fn list_releases(manifest_json: &str) -> String {
    match VersionManifest::parse(manifest_json) {
        Ok(m) => ok(json!({ "latest_release": m.latest.release, "releases": m.releases().map(|v| v.id.clone()).collect::<Vec<_>>() })),
        Err(e) => err(e),
    }
}

const CATALOG_JSON: &str = include_str!("../../../catalog/runtimes.json");

/// Progress of the (single) running runtime install, readable from any thread.
pub mod install_state {
    use std::sync::atomic::{AtomicBool, AtomicU64};
    pub static RUNNING: AtomicBool = AtomicBool::new(false);
    pub static CANCEL: AtomicBool = AtomicBool::new(false);
    pub static DOWNLOADED: AtomicU64 = AtomicU64::new(0);
    pub static TOTAL: AtomicU64 = AtomicU64::new(0);
    pub static BPS: AtomicU64 = AtomicU64::new(0);
    pub static FILES_DONE: AtomicU64 = AtomicU64::new(0);
    pub static FILES_TOTAL: AtomicU64 = AtomicU64::new(0);
}

/// Blocking: download + install the catalog runtime for `java_major`/`arch`. Call from a background thread.
/// -> `{ok: {id, java_major}}` or `{error}`. Only one install runs at a time.
pub fn install_runtime(java_major: u32, arch: &str, runtimes_dir: &str) -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    if RUNNING.compare_exchange(false, true, SeqCst, SeqCst).is_err() { return err("an install is already running"); }
    CANCEL.store(false, SeqCst); DOWNLOADED.store(0, SeqCst); TOTAL.store(0, SeqCst); BPS.store(0, SeqCst);
    let out = (|| {
        let catalog = swift_runtime::Catalog::parse(CATALOG_JSON).map_err(|e| e.to_string())?;
        let entry = catalog.entry_for(java_major, arch).ok_or_else(|| format!("no Java {java_major} runtime for {arch} in the catalog"))?;
        let cb = |p: swift_runtime::install::InstallProgress| {
            DOWNLOADED.store(p.downloaded, SeqCst); TOTAL.store(p.total, SeqCst); BPS.store(p.bytes_per_sec as u64, SeqCst);
        };
        swift_runtime::install::install_entry(entry, std::path::Path::new(runtimes_dir), Some(&CANCEL), Some(&cb)).map_err(|e| e.to_string())
    })();
    RUNNING.store(false, SeqCst);
    match out { Ok(r) => ok(json!({ "id": r.id, "java_major": r.java_major, "path": r.path.to_string_lossy() })), Err(e) => err(e) }
}

pub fn install_progress() -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    ok(json!({ "running": RUNNING.load(SeqCst), "downloaded": DOWNLOADED.load(SeqCst), "total": TOTAL.load(SeqCst), "bytes_per_sec": BPS.load(SeqCst), "note": swift_downloader::last_note(), "files_done": FILES_DONE.load(SeqCst), "files_total": FILES_TOTAL.load(SeqCst) }))
}

pub fn cancel_install() -> String { install_state::CANCEL.store(true, std::sync::atomic::Ordering::SeqCst); ok(json!(true)) }

/// Blocking: install a Minecraft version (client, libraries, assets) from Mojang into `game_dir`.
/// `url`/`sha1` come from the version manifest. -> `{ok: {id, java_major}}` or `{error}`. Shares progress and cancel with
/// the other downloads, so only one runs at a time.
pub fn install_version(id: &str, url: &str, sha1: &str, game_dir: &str) -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    if RUNNING.compare_exchange(false, true, SeqCst, SeqCst).is_err() { return err("a download is already running"); }
    CANCEL.store(false, SeqCst); DOWNLOADED.store(0, SeqCst); TOTAL.store(0, SeqCst); BPS.store(0, SeqCst);
    FILES_DONE.store(0, SeqCst); FILES_TOTAL.store(0, SeqCst);
    let start = std::time::Instant::now();
    let cb = |p: swift_install::InstallProgress| {
        DOWNLOADED.store(p.bytes_done, SeqCst); TOTAL.store(p.bytes_total, SeqCst);
        FILES_DONE.store(p.files_done, SeqCst); FILES_TOTAL.store(p.files_total, SeqCst);
        BPS.store((p.bytes_done as f64 / start.elapsed().as_secs_f64().max(0.001)) as u64, SeqCst);
    };
    let out = swift_install::install_version(
        &swift_install::VersionRef { id, url, sha1 }, std::path::Path::new(game_dir), &swift_install::Config::mojang(), Some(&CANCEL), Some(&cb),
    );
    RUNNING.store(false, SeqCst);
    match out { Ok(i) => ok(json!({ "id": i.id, "java_major": i.java_major })), Err(e) => err(e) }
}

const COMPONENTS_JSON: &str = include_str!("../../../catalog/components.json");

/// Components in the catalog and whether each is installed -> `{ok: [{id, label, size, installed}]}`.
pub fn list_components(components_dir: &str) -> String {
    let cat = match swift_install::components::Catalog::parse(COMPONENTS_JSON) { Ok(c) => c, Err(e) => return err(e) };
    let dir = std::path::Path::new(components_dir);
    ok(Value::Array(cat.components.iter().map(|c| json!({
        "id": c.id, "label": c.label, "size": c.total_bytes(), "source": c.source,
        "installed": swift_install::components::installed_path(dir, &c.id).is_some(),
    })).collect()))
}

/// Blocking: download and install one catalog component. Shares progress and cancel with the other downloads.
pub fn install_component(id: &str, components_dir: &str) -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    if RUNNING.compare_exchange(false, true, SeqCst, SeqCst).is_err() { return err("a download is already running"); }
    CANCEL.store(false, SeqCst); DOWNLOADED.store(0, SeqCst); TOTAL.store(0, SeqCst); BPS.store(0, SeqCst);
    FILES_DONE.store(0, SeqCst); FILES_TOTAL.store(0, SeqCst);
    let start = std::time::Instant::now();
    let out = (|| -> Result<std::path::PathBuf, String> {
        let cat = swift_install::components::Catalog::parse(COMPONENTS_JSON).map_err(|e| e.to_string())?;
        let comp = cat.get(id).ok_or_else(|| format!("unknown component {id}"))?;
        let cb = |p: swift_install::components::Progress| {
            DOWNLOADED.store(p.done, SeqCst); TOTAL.store(p.total, SeqCst);
            BPS.store((p.done as f64 / start.elapsed().as_secs_f64().max(0.001)) as u64, SeqCst);
        };
        swift_install::components::install(comp, std::path::Path::new(components_dir), Some(&CANCEL), Some(&cb)).map_err(|e| e.to_string())
    })();
    RUNNING.store(false, SeqCst);
    match out { Ok(p) => ok(json!({ "id": id, "path": p.to_string_lossy() })), Err(e) => err(e) }
}

// ---- Modrinth content (mods, resource packs, shader packs) ----

fn content_kind(k: &str) -> Result<swift_content::Kind, String> { swift_content::Kind::parse(k).ok_or_else(|| format!("unknown content type {k}")) }
fn opt(s: &str) -> Option<&str> { if s.is_empty() { None } else { Some(s) } }

pub fn content_search_url(query: &str, kind: &str, mc: &str, loader: &str, offset: u32) -> String {
    match content_kind(kind).and_then(|k| swift_content::search_url(query, k, opt(mc), opt(loader), offset).map_err(|e| e.to_string())) { Ok(u) => ok(json!(u)), Err(e) => err(e) }
}
pub fn content_versions_url(id: &str, mc: &str, loader: &str, kind: &str) -> String {
    match content_kind(kind).and_then(|k| swift_content::versions_url(id, mc, opt(loader), k).map_err(|e| e.to_string())) { Ok(u) => ok(json!(u)), Err(e) => err(e) }
}
pub fn content_parse_search(body: &str) -> String {
    match swift_content::parse_search(body) {
        Ok(h) => ok(Value::Array(h.iter().map(|h| json!({ "id": h.id, "title": h.title, "description": h.description, "author": h.author, "downloads": h.downloads, "icon_url": h.icon_url })).collect())),
        Err(e) => err(e),
    }
}
pub fn content_pick(body: &str, kind: &str) -> String {
    match content_kind(kind).and_then(|k| swift_content::pick(body, k).map_err(|e| e.to_string())) {
        Ok(p) => ok(json!({ "version": p.version_name, "url": p.url, "filename": p.filename, "sha512": p.sha512, "size": p.size })),
        Err(e) => err(e),
    }
}
/// Blocking download of one picked file into `dir`. Shares progress and cancel with the other downloads.
pub fn content_install(kind: &str, url: &str, filename: &str, sha512: &str, size: u64, dir: &str) -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    if RUNNING.compare_exchange(false, true, SeqCst, SeqCst).is_err() { return err("a download is already running"); }
    CANCEL.store(false, SeqCst); DOWNLOADED.store(0, SeqCst); TOTAL.store(size, SeqCst); BPS.store(0, SeqCst);
    FILES_DONE.store(0, SeqCst); FILES_TOTAL.store(1, SeqCst);
    let start = std::time::Instant::now();
    let out = content_kind(kind).and_then(|k| {
        let pick = swift_content::Pick { version_name: String::new(), url: url.into(), filename: filename.into(), sha512: sha512.into(), size };
        let cb = |done: u64, total: u64| { DOWNLOADED.store(done, SeqCst); TOTAL.store(total, SeqCst); BPS.store((done as f64 / start.elapsed().as_secs_f64().max(0.001)) as u64, SeqCst); };
        swift_content::install(&pick, k, std::path::Path::new(dir), Some(&CANCEL), Some(&cb)).map_err(|e| e.to_string())
    });
    RUNNING.store(false, SeqCst);
    match out { Ok(()) => ok(json!({ "filename": filename })), Err(e) => err(e) }
}
pub fn content_list(dir: &str) -> String {
    ok(Value::Array(swift_content::list(std::path::Path::new(dir)).iter().map(|e| json!({ "name": e.name, "size": e.size })).collect()))
}
pub fn content_remove(dir: &str, name: &str) -> String {
    match swift_content::remove(std::path::Path::new(dir), name) { Ok(()) => ok(json!(true)), Err(e) => err(e) }
}

#[derive(Deserialize)]
struct LaunchReq {
    game_dir: String, version: String, instance_dir: String, natives_dir: String, lwjgl_jars: Vec<String>,
    username: String, uuid: String, access_token: String, user_type: String, width: u32, height: u32, launcher_version: String,
}

/// Build the command that starts an installed version -> `{ok: {args: [...], main_class}}`. Runs nothing.
pub fn build_launch(request: &str) -> String {
    let r: LaunchReq = match serde_json::from_str(request) { Ok(r) => r, Err(e) => return err(e) };
    let game = std::path::Path::new(&r.game_dir);
    let Ok(id) = swift_minecraft::plan::safe_id(&r.version) else { return err("bad version id") };
    let text = match std::fs::read_to_string(game.join("versions").join(id).join(format!("{id}.json"))) { Ok(t) => t, Err(e) => return err(format!("version json: {e}")) };
    let v = match VersionJson::parse(&text) { Ok(v) => v, Err(e) => return err(e) };
    let extra: Vec<std::path::PathBuf> = r.lwjgl_jars.iter().map(std::path::PathBuf::from).collect();
    let input = swift_minecraft::launch::LaunchInput {
        game_dir: game, instance_dir: std::path::Path::new(&r.instance_dir), natives_dir: std::path::Path::new(&r.natives_dir),
        username: &r.username, uuid: &r.uuid, access_token: &r.access_token, user_type: &r.user_type,
        width: r.width, height: r.height, launcher_version: &r.launcher_version, extra_classpath: &extra,
    };
    match swift_minecraft::launch::build(&v, &input) {
        Ok(c) => ok(json!({ "args": c.args(), "main_class": c.main_class })),
        Err(e) => err(e),
    }
}

/// Versions that finished installing under `game_dir` -> `{ok: [{id, java_major}]}`.
pub fn installed_versions(game_dir: &str) -> String {
    let list: Vec<Value> = swift_install::list_installed(std::path::Path::new(game_dir)).into_iter()
        .map(|i| json!({ "id": i.id, "java_major": i.java_major })).collect();
    ok(Value::Array(list))
}

/// GitHub releases JSON + running version -> `{ok: null | {version, title, notes, apk_name, apk_url, apk_size, sha256_url}}`.
/// Pre-releases count while every release is still a pre-release (the app is not out of early builds yet).
pub fn check_update(releases_json: &str, current_version: &str) -> String {
    match swift_core::update::find_update(releases_json, current_version, true) {
        Ok(Some(u)) => ok(serde_json::to_value(u).unwrap_or(Value::Null)),
        Ok(None) => ok(Value::Null),
        Err(e) => err(e),
    }
}

/// Download an update APK to `dest`, verified against the SHA-256 published beside it.
/// Both URLs must be this project's release files. Blocking; call from a background thread. Progress and cancel
/// share the install state, so an update and a runtime install never run at the same time.
pub fn download_update(apk_url: &str, sha256_url: &str, apk_name: &str, dest: &str) -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    use swift_downloader::{download, Checksum, Options};
    if !swift_core::update::is_trusted_url(apk_url) || !swift_core::update::is_trusted_url(sha256_url) {
        return err("update files must come from this project's GitHub releases");
    }
    if RUNNING.compare_exchange(false, true, SeqCst, SeqCst).is_err() { return err("a download is already running"); }
    CANCEL.store(false, SeqCst); DOWNLOADED.store(0, SeqCst); TOTAL.store(0, SeqCst); BPS.store(0, SeqCst);
    let out = (|| -> Result<(), String> {
        let dest = std::path::Path::new(dest);
        if let Some(dir) = dest.parent() { std::fs::create_dir_all(dir).map_err(|e| e.to_string())?; }
        let sha_file = dest.with_extension("apk.sha256");
        download(sha256_url, &sha_file, &Checksum::None, &Options { cancel: Some(&CANCEL), ..Options::default() }).map_err(|e| e.to_string())?;
        let text = std::fs::read_to_string(&sha_file).map_err(|e| e.to_string())?;
        let _ = std::fs::remove_file(&sha_file);
        let sha = swift_core::update::parse_sha256_file(&text, apk_name).ok_or("the published checksum file does not list this APK")?;
        let cb = |p: swift_downloader::Progress| {
            DOWNLOADED.store(p.downloaded, SeqCst); TOTAL.store(p.total.unwrap_or(0), SeqCst); BPS.store(p.bytes_per_sec as u64, SeqCst);
        };
        download(apk_url, dest, &Checksum::Sha256(sha), &Options { cancel: Some(&CANCEL), on_progress: Some(&cb), ..Options::default() })
            .map(|_| ()).map_err(|e| e.to_string())
    })();
    RUNNING.store(false, SeqCst);
    match out { Ok(()) => ok(json!(true)), Err(e) => err(e) }
}

/// Runtimes directory -> `{ok: [{id, java_major}]}` (only complete, usable runtimes).
pub fn list_runtimes(runtimes_dir: &str) -> String {
    let list: Vec<Value> = swift_runtime::discover(std::path::Path::new(runtimes_dir))
        .into_iter().map(|r| json!({ "id": r.id, "java_major": r.java_major, "path": r.path.to_string_lossy() })).collect();
    ok(Value::Array(list))
}

#[cfg(test)]
mod tests {
    use super::*;
    // The one-download-at-a-time state is process-wide, so tests that use it must not run at the same time.
    static DOWNLOAD_STATE: std::sync::Mutex<()> = std::sync::Mutex::new(());
    fn serial() -> std::sync::MutexGuard<'static, ()> { DOWNLOAD_STATE.lock().unwrap_or_else(|e| e.into_inner()) }
    #[test]
    fn install_without_catalog_entry_reports_error() {
        let _guard = serial();
        let v = parse(&install_runtime(7, "arm64-v8a", "/nonexistent/swift-rt"));
        assert!(v["error"].as_str().unwrap().contains("no Java 7"));
        assert_eq!(parse(&install_progress())["ok"]["running"], false); // guard released after failure
    }
    #[test]
    fn install_version_refuses_other_hosts_and_lists_nothing_at_first() {
        let _guard = serial();
        let dir = tempfile::tempdir().unwrap();
        let d = dir.path().to_str().unwrap();
        let bad = parse(&install_version("1.21.4", "https://evil.example/a.json", "aa", d));
        assert!(bad["error"].as_str().unwrap().contains("not allowed"), "{bad}");
        assert_eq!(parse(&installed_versions(d))["ok"].as_array().unwrap().len(), 0);
        assert_eq!(parse(&install_progress())["ok"]["running"], false, "a refused install must not leave the lock held");
    }
    #[test]
    fn update_check_and_download_guard() {
        let _guard = serial();
        let none = parse(&check_update("[]", "0.1.0"));
        assert!(none["ok"].is_null());
        assert!(parse(&check_update("nope", "0.1.0"))["error"].is_string());
        let bad = parse(&download_update("https://evil.example/a.apk", "https://evil.example/a.sha256", "a.apk", "/nonexistent/x/a.apk"));
        assert!(bad["error"].as_str().unwrap().contains("this project's GitHub releases"));
        assert_eq!(parse(&install_progress())["ok"]["running"], false);
    }
    #[test]
    fn runtimes_listing_handles_missing_dir() {
        assert_eq!(parse(&list_runtimes("/nonexistent/swift"))["ok"].as_array().unwrap().len(), 0);
    }
    #[test]
    fn components_list_shows_the_catalog_as_not_installed() {
        let _guard = serial();
        let d = tempfile::tempdir().unwrap();
        let v = parse(&list_components(d.path().to_str().unwrap()));
        let all = v["ok"].as_array().unwrap();
        assert!(all.iter().any(|c| c["id"] == "lwjgl-3.3.3") && all.iter().all(|c| c["installed"] == false));
        assert!(parse(&install_component("nope", d.path().to_str().unwrap()))["error"].as_str().unwrap().contains("unknown component"));
    }
    #[test]
    fn content_calls_return_urls_and_reject_bad_input() {
        let _guard = serial();
        let u = parse(&content_search_url("sodium", "mod", "1.21.4", "fabric", 0));
        assert!(u["ok"].as_str().unwrap().starts_with("https://api.modrinth.com/v2/search?query=sodium"));
        assert!(parse(&content_search_url("x", "virus", "", "", 0))["error"].as_str().unwrap().contains("unknown content type"));
        assert!(parse(&content_pick("[]", "mod"))["error"].is_string());
        let d = tempfile::tempdir().unwrap();
        let p = d.path().to_str().unwrap();
        assert_eq!(parse(&content_list(p))["ok"].as_array().unwrap().len(), 0);
        assert!(parse(&content_remove(p, "../x"))["error"].is_string());
        let bad = content_install("mod", "https://evil.example/a.jar", "a.jar", &"a".repeat(128), 1, p);
        assert!(parse(&bad)["error"].is_string());
    }
    fn parse(s: &str) -> Value { serde_json::from_str(s).unwrap() }

    #[test]
    fn report_roundtrip() {
        let req = r#"{"device":{"abi":"arm64-v8a","android_sdk":34,"cpu_cores":8,"max_freq_khz":3000000,"total_ram_mb":12000,"available_ram_mb":7000},
                      "profile":null,"java_major":21,"supported_flags":["UseG1GC","MaxGCPauseMillis"]}"#;
        let v = parse(&performance_report(req));
        assert_eq!(v["ok"]["profile"], "high_performance");
        let args = v["ok"]["jvm_args"].as_array().unwrap();
        assert!(args.iter().any(|a| a == "-XX:+UseG1GC"));
    }
    #[test]
    fn heap_override() {
        let req = r#"{"device":{"total_ram_mb":8000,"available_ram_mb":6000},"profile":"balanced","java_major":17,"supported_flags":null,"max_heap_mb":3072}"#;
        assert_eq!(parse(&performance_report(req))["ok"]["heap"]["max_mb"], 3072);
    }
    #[test]
    fn bad_input_is_an_error_not_a_panic() {
        assert!(parse(&performance_report("nope"))["error"].is_string());
        assert!(parse(&memory_from_meminfo("x"))["error"].is_string());
    }
    #[test]
    fn meminfo_and_java() {
        assert_eq!(parse(&memory_from_meminfo("MemTotal: 4194304 kB\nMemAvailable: 1048576 kB"))["ok"]["total_mb"], 4096);
        assert_eq!(parse(&required_java(r#"{"id":"a","mainClass":"m"}"#))["ok"]["required_java"], 8);
    }
    #[test]
    fn releases() {
        let m = r#"{"latest":{"release":"1.21.4","snapshot":"s"},"versions":[{"id":"1.21.4","type":"release","url":"u","releaseTime":"t"}]}"#;
        assert_eq!(parse(&list_releases(m))["ok"]["releases"][0], "1.21.4");
    }

    #[test]
    fn build_launch_reads_the_installed_version_json() {
        let d = std::env::temp_dir().join(format!("swift-launch-{}", std::process::id()));
        let vd = d.join("versions/1.8.9");
        std::fs::create_dir_all(&vd).unwrap();
        std::fs::write(vd.join("1.8.9.json"), r#"{"id":"1.8.9","type":"release","mainClass":"net.minecraft.client.main.Main","assets":"1.8",
          "libraries":[],"minecraftArguments":"--username ${auth_player_name} --version ${version_name}"}"#).unwrap();
        let req = json!({"game_dir": d, "version": "1.8.9", "instance_dir": d, "natives_dir": "/n", "lwjgl_jars": ["/l/lwjgl.jar"],
          "username": "Steve", "uuid": "u", "access_token": "0", "user_type": "legacy", "width": 800, "height": 600, "launcher_version": "x"});
        let out: Value = serde_json::from_str(&build_launch(&req.to_string())).unwrap();
        let args: Vec<&str> = out["ok"]["args"].as_array().unwrap().iter().map(|a| a.as_str().unwrap()).collect();
        assert_eq!(args[0], "-Djava.library.path=/n");
        assert!(args.contains(&"net.minecraft.client.main.Main") && args.contains(&"Steve"));
        let bad = json!({"game_dir": d, "version": "../x", "instance_dir": d, "natives_dir": "/n", "lwjgl_jars": [], "username": "a", "uuid": "u",
          "access_token": "0", "user_type": "l", "width": 1, "height": 1, "launcher_version": "x"});
        assert!(build_launch(&bad.to_string()).contains("error"));
        std::fs::remove_dir_all(&d).ok();
    }
}
