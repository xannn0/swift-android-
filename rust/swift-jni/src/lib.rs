//! JNI entry points for `dev.swift.android.NativeBridge`.
//! Keep this crate thin: all logic lives in `api` and the other crates.
pub mod api;
pub mod jvm;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Run `f`, converting panics and JNI errors into an `{"error": ...}` JSON string
/// so a bug in native code reports instead of crashing the app.
fn guarded(env: &mut JNIEnv, f: impl FnOnce(&mut JNIEnv) -> Result<String, jni::errors::Error>) -> jstring {
    let out = match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(Ok(s)) => s,
        Ok(Err(e)) => serde_json::json!({ "error": format!("jni: {e}") }).to_string(),
        Err(_) => serde_json::json!({ "error": "native panic" }).to_string(),
    };
    env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn arg(env: &mut JNIEnv, s: &JString) -> Result<String, jni::errors::Error> { Ok(env.get_string(s)?.into()) }

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeVersion(mut env: JNIEnv, _c: JClass) -> jstring {
    guarded(&mut env, |_| Ok(api::version()))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativePerformanceReport(mut env: JNIEnv, _c: JClass, request: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::performance_report(&arg(e, &request)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeMemoryFromMeminfo(mut env: JNIEnv, _c: JClass, text: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::memory_from_meminfo(&arg(e, &text)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeRequiredJava(mut env: JNIEnv, _c: JClass, version_json: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::required_java(&arg(e, &version_json)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeListReleases(mut env: JNIEnv, _c: JClass, manifest_json: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::list_releases(&arg(e, &manifest_json)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeListRuntimes(mut env: JNIEnv, _c: JClass, dir: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::list_runtimes(&arg(e, &dir)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeInstallRuntime(mut env: JNIEnv, _c: JClass, major: jni::sys::jint, arch: JString, dir: JString) -> jstring {
    guarded(&mut env, |e| { let (a, d) = (arg(e, &arch)?, arg(e, &dir)?); Ok(api::install_runtime(major.max(0) as u32, &a, &d)) })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeInstallProgress(mut env: JNIEnv, _c: JClass) -> jstring {
    guarded(&mut env, |_| Ok(api::install_progress()))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeCancelInstall(mut env: JNIEnv, _c: JClass) -> jstring {
    guarded(&mut env, |_| Ok(api::cancel_install()))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeCheckUpdate(mut env: JNIEnv, _c: JClass, releases_json: JString, current: JString) -> jstring {
    guarded(&mut env, |e| { let (j, c) = (arg(e, &releases_json)?, arg(e, &current)?); Ok(api::check_update(&j, &c)) })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeDownloadUpdate(mut env: JNIEnv, _c: JClass, apk_url: JString, sha_url: JString, apk_name: JString, dest: JString) -> jstring {
    guarded(&mut env, |e| {
        let (a, s, n, d) = (arg(e, &apk_url)?, arg(e, &sha_url)?, arg(e, &apk_name)?, arg(e, &dest)?);
        Ok(api::download_update(&a, &s, &n, &d))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeInstallVersion(mut env: JNIEnv, _c: JClass, id: JString, url: JString, sha1: JString, game_dir: JString) -> jstring {
    guarded(&mut env, |e| {
        let (i, u, s, d) = (arg(e, &id)?, arg(e, &url)?, arg(e, &sha1)?, arg(e, &game_dir)?);
        Ok(api::install_version(&i, &u, &s, &d))
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeBuildLaunch(mut env: JNIEnv, _c: JClass, request: JString) -> jstring {
    guarded(&mut env, |e| Ok(api::build_launch(&arg(e, &request)?)))
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeInstalledVersions(mut env: JNIEnv, _c: JClass, game_dir: JString) -> jstring {
    guarded(&mut env, |e| { let d = arg(e, &game_dir)?; Ok(api::installed_versions(&d)) })
}

/// Starts the Java runtime at `java_home` with `args` (one per line) and blocks until it ends.
/// Only call this from the throwaway `:jvm` process: see `jvm.rs`.
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeRunJava(mut env: JNIEnv, _c: JClass, java_home: JString, args: JString, log: JString) -> jstring {
    guarded(&mut env, |e| {
        let (home, args, log) = (arg(e, &java_home)?, arg(e, &args)?, arg(e, &log)?);
        let args: Vec<String> = args.lines().filter(|l| !l.is_empty()).map(String::from).collect();
        Ok(match jvm::run_java(std::path::Path::new(&home), &args, std::path::Path::new(&log)) {
            Ok(code) => serde_json::json!({ "ok": { "exit": code } }),
            Err(m) => serde_json::json!({ "error": m }),
        }.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeListComponents(mut env: JNIEnv, _c: JClass, dir: JString) -> jstring {
    guarded(&mut env, |e| { let d = arg(e, &dir)?; Ok(api::list_components(&d)) })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeInstallComponent(mut env: JNIEnv, _c: JClass, id: JString, dir: JString) -> jstring {
    guarded(&mut env, |e| { let (i, d) = (arg(e, &id)?, arg(e, &dir)?); Ok(api::install_component(&i, &d)) })
}

#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentSearchUrl(mut env: JNIEnv, _c: JClass, q: JString, kind: JString, mc: JString, loader: JString, offset: jni::sys::jint) -> jstring {
    guarded(&mut env, |e| { let (q, k, m, l) = (arg(e, &q)?, arg(e, &kind)?, arg(e, &mc)?, arg(e, &loader)?); Ok(api::content_search_url(&q, &k, &m, &l, offset.max(0) as u32)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentVersionsUrl(mut env: JNIEnv, _c: JClass, id: JString, mc: JString, loader: JString, kind: JString) -> jstring {
    guarded(&mut env, |e| { let (i, m, l, k) = (arg(e, &id)?, arg(e, &mc)?, arg(e, &loader)?, arg(e, &kind)?); Ok(api::content_versions_url(&i, &m, &l, &k)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentParseSearch(mut env: JNIEnv, _c: JClass, body: JString) -> jstring {
    guarded(&mut env, |e| { let b = arg(e, &body)?; Ok(api::content_parse_search(&b)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentPick(mut env: JNIEnv, _c: JClass, body: JString, kind: JString) -> jstring {
    guarded(&mut env, |e| { let (b, k) = (arg(e, &body)?, arg(e, &kind)?); Ok(api::content_pick(&b, &k)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentInstall(mut env: JNIEnv, _c: JClass, kind: JString, url: JString, filename: JString, sha512: JString, size: jni::sys::jlong, dir: JString) -> jstring {
    guarded(&mut env, |e| { let (k, u, f, h, d) = (arg(e, &kind)?, arg(e, &url)?, arg(e, &filename)?, arg(e, &sha512)?, arg(e, &dir)?); Ok(api::content_install(&k, &u, &f, &h, size.max(0) as u64, &d)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentList(mut env: JNIEnv, _c: JClass, dir: JString) -> jstring {
    guarded(&mut env, |e| { let d = arg(e, &dir)?; Ok(api::content_list(&d)) })
}
#[no_mangle]
pub extern "system" fn Java_dev_swift_android_NativeBridge_nativeContentRemove(mut env: JNIEnv, _c: JClass, dir: JString, name: JString) -> jstring {
    guarded(&mut env, |e| { let (d, n) = (arg(e, &dir)?, arg(e, &name)?); Ok(api::content_remove(&d, &n)) })
}
