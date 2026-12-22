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
    match out { Ok(r) => ok(json!({ "id": r.id, "java_major": r.java_major })), Err(e) => err(e) }
}

pub fn install_progress() -> String {
    use std::sync::atomic::Ordering::SeqCst;
    use install_state::*;
    ok(json!({ "running": RUNNING.load(SeqCst), "downloaded": DOWNLOADED.load(SeqCst), "total": TOTAL.load(SeqCst), "bytes_per_sec": BPS.load(SeqCst) }))
}

pub fn cancel_install() -> String { install_state::CANCEL.store(true, std::sync::atomic::Ordering::SeqCst); ok(json!(true)) }

/// Runtimes directory -> `{ok: [{id, java_major}]}` (only complete, usable runtimes).
pub fn list_runtimes(runtimes_dir: &str) -> String {
    let list: Vec<Value> = swift_runtime::discover(std::path::Path::new(runtimes_dir))
        .into_iter().map(|r| json!({ "id": r.id, "java_major": r.java_major })).collect();
    ok(Value::Array(list))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn install_without_catalog_entry_reports_error() {
        let v = parse(&install_runtime(7, "arm64-v8a", "/nonexistent/swift-rt"));
        assert!(v["error"].as_str().unwrap().contains("no Java 7"));
        assert_eq!(parse(&install_progress())["ok"]["running"], false); // guard released after failure
    }
    #[test]
    fn runtimes_listing_handles_missing_dir() {
        assert_eq!(parse(&list_runtimes("/nonexistent/swift"))["ok"].as_array().unwrap().len(), 0);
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
}
