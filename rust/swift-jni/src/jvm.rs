//! Starts a installed Java runtime inside the current process, the same way the `java` command does:
//! load `libjvm.so` and `libjli.so` from the runtime and call `JLI_Launch`.
//!
//! This must only run in a throwaway process (the app runs it in a separate `:jvm` process), because the
//! Java launcher may call `exit()` and the JVM keeps the process once it has started.
//! Output (stdout and stderr) goes to the log file, followed by a final `exit=<code>` line.
//! Every failure comes back as an error string with the reason from the system loader.
use std::ffi::{CStr, CString};
use std::fs;
use std::path::{Path, PathBuf};

/// First file called `name` under `dir`, looking at most `depth` folders down.
pub fn find_lib(dir: &Path, name: &str, depth: u32) -> Option<PathBuf> {
    for e in fs::read_dir(dir).ok()?.flatten() {
        let p = e.path();
        if p.is_file() && p.file_name().map_or(false, |n| n == name) { return Some(p); }
        if depth > 0 && p.is_dir() && !p.is_symlink() { if let Some(f) = find_lib(&p, name, depth - 1) { return Some(f); } }
    }
    None
}

/// What the launcher needs from a runtime folder, or why it can't be used.
pub fn locate(java_home: &Path) -> Result<(PathBuf, PathBuf), String> {
    if !java_home.join("release").is_file() { return Err(format!("{} is not a Java runtime (no release file)", java_home.display())); }
    let lib = java_home.join("lib");
    let jvm = find_lib(&lib, "libjvm.so", 3).ok_or("libjvm.so not found in the runtime")?;
    let jli = find_lib(&lib, "libjli.so", 3).ok_or("libjli.so not found in the runtime")?;
    Ok((jvm, jli))
}

/// Parse `exit=<code>` from the end of a log written by [`run_java`].
pub fn exit_code_from_log(log: &str) -> Option<i32> {
    log.lines().rev().find_map(|l| l.strip_prefix("exit=")).and_then(|c| c.trim().parse().ok())
}

#[cfg(unix)]
pub fn run_java(java_home: &Path, args: &[String], log: &Path) -> Result<i32, String> {
    use std::os::raw::{c_char, c_int, c_void};
    let (jvm, jli) = locate(java_home)?;

    // Send everything the JVM prints to the log file.
    let log_c = CString::new(log.to_string_lossy().as_bytes()).map_err(|_| "bad log path")?;
    unsafe {
        let fd = libc::open(log_c.as_ptr(), libc::O_WRONLY | libc::O_CREAT | libc::O_APPEND, 0o644);
        if fd < 0 { return Err(format!("can't open log {}", log.display())); }
        libc::dup2(fd, 1);
        libc::dup2(fd, 2);
        libc::close(fd);
    }

    let home = java_home.to_string_lossy().into_owned();
    let mut ld = vec![];
    for p in [jvm.parent(), jli.parent(), Some(java_home.join("lib").as_path())].into_iter().flatten() { ld.push(p.to_string_lossy().into_owned()); }
    std::env::set_var("JAVA_HOME", &home);
    // -Dswift.env.NAME=VALUE becomes an environment variable (renderer libraries read their settings from it).
    for a in args { if let Some(kv) = a.strip_prefix("-Dswift.env.") { if let Some((k, v)) = kv.split_once('=') { if !k.is_empty() { std::env::set_var(k, v); } } } }
    // Minecraft writes logs/, crash-reports/ and options.txt relative to the working directory, and a process
    // starts in "/". The launcher passes the game folder as -Duser.dir; make it the working directory too.
    if let Some(dir) = args.iter().find_map(|a| a.strip_prefix("-Duser.dir=")) { let _ = std::env::set_current_dir(dir); }
    // The patched LWJGL we use reads this variable in glfwCreateWindow to choose its OpenGL path. Anything other than
    // vulkan_zink / gallium_virgl / opengles3 means the plain gl4es (OpenGL 2.1 over GLES 2) path Swift ships.
    if std::env::var_os("POJAV_RENDERER").is_none() { std::env::set_var("POJAV_RENDERER", "opengles2"); }
    std::env::set_var("LD_LIBRARY_PATH", ld.join(":"));

    unsafe fn open(path: &Path) -> Result<*mut c_void, String> {
        let c = CString::new(path.to_string_lossy().as_bytes()).map_err(|_| "bad path")?;
        let h = libc::dlopen(c.as_ptr(), libc::RTLD_NOW | libc::RTLD_GLOBAL);
        if h.is_null() {
            let e = libc::dlerror();
            let why = if e.is_null() { "unknown".to_string() } else { CStr::from_ptr(e).to_string_lossy().into_owned() };
            return Err(format!("can't load {}: {why}", path.file_name().map(|n| n.to_string_lossy()).unwrap_or_default()));
        }
        Ok(h)
    }

    /// Android's linker looks for a library's dependencies in places fixed when the process started, so
    /// `libnio.so` can't find `libnet.so` sitting right next to it. Loading the runtime's own libraries first,
    /// by full path, makes them known by name, and the dependencies then resolve.
    unsafe fn preload_runtime_libs(java_home: &Path) -> usize {
        const SKIP: [&str; 15] = ["sleef", "awt", "splash", "font", "lcms", "jpeg", "mlib", "jsound", "freetype", "harfbuzz", "saproc", "attach", "jdwp", "dt_", "j2pcsc"];
        let mut todo: Vec<PathBuf> = vec![];
        for dir in [java_home.join("lib"), java_home.join("lib/server")] {
            for e in fs::read_dir(&dir).into_iter().flatten().flatten() {
                let p = e.path();
                let n = p.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                if p.is_file() && n.ends_with(".so") && n != "libjvm.so" && n != "libjli.so" && !SKIP.iter().any(|k| n.contains(k)) { todo.push(p); }
            }
        }
        todo.sort();
        let mut loaded = 0;
        for _ in 0..4 {
            let before = todo.len();
            todo.retain(|p| match CString::new(p.to_string_lossy().as_bytes()) {
                Ok(c) => libc::dlopen(c.as_ptr(), libc::RTLD_NOW | libc::RTLD_GLOBAL).is_null(),
                Err(_) => false,
            });
            loaded += before - todo.len();
            if todo.is_empty() || todo.len() == before { break; }
        }
        loaded
    }

    type JliLaunch = unsafe extern "C" fn(
        c_int, *const *const c_char, c_int, *const *const c_char, c_int, *const *const c_char,
        *const c_char, *const c_char, *const c_char, *const c_char, u8, u8, u8, i32,
    ) -> c_int;

    let code = unsafe {
        // libjvm first: libjava, libnet and others list it as a dependency, so they can't load before it.
        // Java 25's libjvm.so needs the C++ runtime (libc++_shared.so, shipped in the app's native libraries).
        { let c = CString::new("libc++_shared.so").unwrap(); let h = libc::dlopen(c.as_ptr(), libc::RTLD_NOW | libc::RTLD_GLOBAL); println!("[swift] c++ runtime: {}", if h.is_null() { "not found (Java 25 needs it)" } else { "loaded" }); }
        println!("[swift] loading libjvm.so");
        open(&jvm)?;
        println!("[swift] libjvm.so loaded");
        let n = preload_runtime_libs(java_home);
        println!("[swift] loaded {n} runtime libraries by path");
        let h = open(&jli)?;
        println!("[swift] starting Java");
        let sym = CString::new("JLI_Launch").unwrap();
        let f = libc::dlsym(h, sym.as_ptr());
        if f.is_null() { return Err("JLI_Launch not found in libjli.so".into()); }
        let launch: JliLaunch = std::mem::transmute(f);

        let mut argv_c: Vec<CString> = vec![CString::new("java").unwrap()];
        for a in args { argv_c.push(CString::new(a.as_str()).map_err(|_| "argument contains a NUL byte")?); }
        let argv: Vec<*const c_char> = argv_c.iter().map(|c| c.as_ptr()).collect();
        let (full, dot, pname, lname) = (CString::new("1.8.0-internal").unwrap(), CString::new("1.8").unwrap(), CString::new("java").unwrap(), CString::new("openjdk").unwrap());
        let code = launch(argv.len() as c_int, argv.as_ptr(), 0, std::ptr::null(), 0, std::ptr::null(), full.as_ptr(), dot.as_ptr(), pname.as_ptr(), lname.as_ptr(), 0, 1, 0, 0);
        libc::fflush(std::ptr::null_mut());
        code
    };
    let line = CString::new(format!("\nexit={code}\n")).unwrap();
    unsafe { libc::write(1, line.as_ptr() as *const c_void, line.as_bytes().len()); }
    Ok(code)
}

#[cfg(not(unix))]
pub fn run_java(_: &Path, _: &[String], _: &Path) -> Result<i32, String> { Err("Java can only start on Android".into()) }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn locate_finds_both_libraries_or_says_which_is_missing() {
        let d = tempfile::tempdir().unwrap();
        let h = d.path();
        assert!(locate(h).unwrap_err().contains("not a Java runtime"));
        fs::write(h.join("release"), "JAVA_VERSION=\"21\"").unwrap();
        fs::create_dir_all(h.join("lib/server")).unwrap();
        fs::write(h.join("lib/server/libjvm.so"), b"x").unwrap();
        assert!(locate(h).unwrap_err().contains("libjli"));
        fs::write(h.join("lib/libjli.so"), b"x").unwrap();
        let (jvm, jli) = locate(h).unwrap();
        assert!(jvm.ends_with("lib/server/libjvm.so") && jli.ends_with("lib/libjli.so"));
    }
    #[test]
    fn exit_code_is_read_from_the_last_line() {
        assert_eq!(exit_code_from_log("openjdk version\n\nexit=0\n"), Some(0));
        assert_eq!(exit_code_from_log("boom\nexit=1\n"), Some(1));
        assert_eq!(exit_code_from_log("started but never finished"), None);
    }
    #[test]
    fn a_runtime_that_cannot_load_reports_instead_of_crashing() {
        let d = tempfile::tempdir().unwrap();
        let h = d.path().join("jre");
        fs::create_dir_all(h.join("lib/server")).unwrap();
        fs::write(h.join("release"), "JAVA_VERSION=\"21\"").unwrap();
        fs::write(h.join("lib/server/libjvm.so"), b"not an elf").unwrap();
        fs::write(h.join("lib/libjli.so"), b"not an elf").unwrap();
        // Run in a child so redirecting fds 1/2 can't disturb the test harness.
        if std::env::var("SWIFT_JVM_CHILD").is_ok() {
            let r = run_java(&h, &["-version".into()], &d.path().join("log.txt"));
            assert!(r.unwrap_err().contains("can't load libjvm.so"));
            return;
        }
        let exe = std::env::current_exe().unwrap();
        let out = std::process::Command::new(exe).env("SWIFT_JVM_CHILD", "1").args(["--exact", "jvm::tests::a_runtime_that_cannot_load_reports_instead_of_crashing", "--nocapture"]).output().unwrap();
        // The child redirects its own stdout, so judge it by exit status.
        assert!(out.status.success(), "child failed: {}", String::from_utf8_lossy(&out.stderr));
    }
}
