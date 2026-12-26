use super::*;
use sha1::{Digest, Sha1};
use std::collections::HashMap;
use std::io::{BufRead, BufReader, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Arc;
use std::thread;

fn sha1(b: &[u8]) -> String { hex::encode(Sha1::digest(b)) }

/// A tiny HTTP server that serves a fixed set of paths and counts requests.
struct Server { base: String, hits: Arc<AtomicUsize> }

fn serve(files: HashMap<String, Vec<u8>>, base_listener: TcpListener) -> Server {
    let base = format!("http://{}", base_listener.local_addr().unwrap());
    let hits = Arc::new(AtomicUsize::new(0));
    let (h2, files) = (hits.clone(), Arc::new(files));
    thread::spawn(move || {
        for stream in base_listener.incoming() {
            let Ok(stream) = stream else { break };
            h2.fetch_add(1, SeqCst);
            let files = files.clone();
            thread::spawn(move || handle(stream, &files));
        }
    });
    Server { base, hits }
}

fn handle(mut s: TcpStream, files: &HashMap<String, Vec<u8>>) {
    let mut r = BufReader::new(s.try_clone().unwrap());
    let mut first = String::new();
    r.read_line(&mut first).ok();
    loop { let mut l = String::new(); if r.read_line(&mut l).unwrap_or(0) == 0 || l == "\r\n" { break; } }
    let path = first.split_whitespace().nth(1).unwrap_or("/").to_string();
    match files.get(&path) {
        Some(b) => { let _ = write!(s, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", b.len()); let _ = s.write_all(b); }
        None => { let _ = write!(s, "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); }
    }
}

const SOUND: &[u8] = b"sound-one";
const TEXTURE: &[u8] = b"texture";

struct Fixture { srv: Server, dir: tempfile::TempDir, version_sha1: String, cfg: Config }

/// A fake 1.21.4 served from localhost. `tweak` can change the served files or the version JSON text.
fn fixture(tweak: impl FnOnce(&mut HashMap<String, Vec<u8>>, &mut String, &str)) -> Fixture {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let (client, lib) = (b"client-jar".to_vec(), b"lib-a".to_vec());
    let (h_sound, h_tex) = (sha1(SOUND), sha1(TEXTURE));
    let index = format!(r#"{{"objects":{{"sounds/a.ogg":{{"hash":"{h_sound}","size":{}}},"sounds/b.ogg":{{"hash":"{h_sound}","size":{}}},"tex.png":{{"hash":"{h_tex}","size":{}}}}}}}"#,
        SOUND.len(), SOUND.len(), TEXTURE.len());
    let mut version = format!(r#"{{"id":"1.21.4","mainClass":"net.minecraft.client.main.Main",
      "assetIndex":{{"id":"19","url":"{base}/index.json","sha1":"{}","size":{}}},
      "downloads":{{"client":{{"url":"{base}/client.jar","sha1":"{}","size":{}}}}},
      "javaVersion":{{"component":"java-runtime-delta","majorVersion":21}},
      "libraries":[
        {{"name":"com.example:a:1","downloads":{{"artifact":{{"path":"com/example/a/1/a-1.jar","url":"{base}/a.jar","sha1":"{}","size":{}}}}}}},
        {{"name":"org.lwjgl:lwjgl:3.3.3","downloads":{{"artifact":{{"path":"org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3.jar","url":"{base}/lwjgl.jar","sha1":"aa","size":1}}}}}}]}}"#,
        sha1(index.as_bytes()), index.len(), sha1(&client), client.len(), sha1(&lib), lib.len());
    let mut files = HashMap::new();
    files.insert("/client.jar".to_string(), client);
    files.insert("/a.jar".to_string(), lib);
    files.insert("/index.json".to_string(), index.into_bytes());
    files.insert(format!("/{}/{h_sound}", &h_sound[..2]), SOUND.to_vec());
    files.insert(format!("/{}/{h_tex}", &h_tex[..2]), TEXTURE.to_vec());
    tweak(&mut files, &mut version, &base);
    let version_sha1 = sha1(version.as_bytes());
    files.insert("/1.21.4.json".to_string(), version.into_bytes());
    let srv = serve(files, listener);
    let cfg = Config { hosts: Hosts::Only(vec!["127.0.0.1".into()]), workers: 3, backoff: Duration::from_millis(2), resources_url: srv.base.clone() };
    Fixture { srv, dir: tempfile::tempdir().unwrap(), version_sha1, cfg }
}

impl Fixture {
    fn run(&self, cancel: Option<&AtomicBool>, cb: Option<&(dyn Fn(InstallProgress) + Sync)>) -> Result<Installed> {
        let url = format!("{}/1.21.4.json", self.srv.base);
        install_version(&VersionRef { id: "1.21.4", url: &url, sha1: &self.version_sha1 }, self.dir.path(), &self.cfg, cancel, cb)
    }
    fn read(&self, rel: &str) -> Vec<u8> { fs::read(self.dir.path().join(rel)).unwrap() }
    fn exists(&self, rel: &str) -> bool { self.dir.path().join(rel).exists() }
}

#[test]
fn installs_everything_and_marks_it_installed() {
    let f = fixture(|_, _, _| {});
    let last = Mutex::new(InstallProgress::default());
    let cb = |p: InstallProgress| *last.lock().unwrap() = p;
    let r = f.run(None, Some(&cb)).unwrap();
    assert_eq!((r.id.as_str(), r.java_major, r.asset_index.as_str()), ("1.21.4", 21, "19"));
    assert_eq!(f.read("versions/1.21.4/1.21.4.jar"), b"client-jar");
    assert_eq!(f.read("libraries/com/example/a/1/a-1.jar"), b"lib-a");
    assert_eq!(f.read(&format!("assets/objects/{}/{}", &sha1(SOUND)[..2], sha1(SOUND))), SOUND);
    assert!(f.exists("assets/indexes/19.json"));
    assert!(!f.exists("libraries/org/lwjgl"), "LWJGL comes from Android, not from Mojang");
    assert_eq!(list_installed(f.dir.path()), vec![r]);
    // client + lib + 2 unique assets (three names, two hashes)
    let p = *last.lock().unwrap();
    assert_eq!(p.files_total, 4);
    assert_eq!(p.files_done, 4);
    assert_eq!(p.bytes_done, p.bytes_total);
    assert_eq!(p.bytes_total, (b"client-jar".len() + b"lib-a".len() + SOUND.len() + TEXTURE.len()) as u64);
}

#[test]
fn installing_again_downloads_nothing() {
    let f = fixture(|_, _, _| {});
    f.run(None, None).unwrap();
    let before = f.srv.hits.load(SeqCst);
    f.run(None, None).unwrap();
    // Every file, the two JSONs included, is already valid, so nothing is fetched.
    assert_eq!(f.srv.hits.load(SeqCst) - before, 0, "valid files, including the JSONs, must not be fetched again");
}

#[test]
fn a_file_that_fails_its_checksum_fails_the_install_and_it_is_not_listed() {
    let f = fixture(|files, _, _| { files.insert("/a.jar".into(), b"tampered!".to_vec()); });
    let e = f.run(None, None).unwrap_err().to_string().to_lowercase();
    assert!(e.contains("checksum") || e.contains("sha"), "{e}");
    assert!(e.contains("a-1.jar"), "the message must name the failing file: {e}");
    assert!(list_installed(f.dir.path()).is_empty());
    assert!(!f.exists("versions/1.21.4/swift-install.json"));
}

#[test]
fn a_missing_file_fails_cleanly() {
    let f = fixture(|files, _, _| { files.remove("/client.jar"); });
    assert!(f.run(None, None).is_err());
    assert!(list_installed(f.dir.path()).is_empty());
}

#[test]
fn a_failed_install_can_be_finished_by_running_it_again() {
    let f = fixture(|_, _, _| {});
    // Plant a corrupt library, as an interrupted download would leave behind.
    let lib = f.dir.path().join("libraries/com/example/a/1/a-1.jar");
    fs::create_dir_all(lib.parent().unwrap()).unwrap();
    fs::write(&lib, b"corrupt").unwrap();
    f.run(None, None).unwrap();
    assert_eq!(fs::read(&lib).unwrap(), b"lib-a");
}

#[test]
fn cancel_stops_it_and_nothing_is_marked_installed() {
    let f = fixture(|_, _, _| {});
    let cancel = AtomicBool::new(true);
    assert!(matches!(f.run(Some(&cancel), None), Err(Error::Cancelled)));
    assert!(list_installed(f.dir.path()).is_empty());
    // And cancelling part way through, from the progress callback.
    let cancel = AtomicBool::new(false);
    let cb = |p: InstallProgress| if p.files_done >= 1 { cancel.store(true, SeqCst); };
    let r = f.run(Some(&cancel), Some(&cb));
    assert!(matches!(r, Err(Error::Cancelled)), "{r:?}");
    assert!(list_installed(f.dir.path()).is_empty());
}

#[test]
fn a_library_on_another_host_is_refused_before_it_is_downloaded() {
    let f = fixture(|_, v, base| { *v = v.replace(&format!("{base}/a.jar"), "http://evil.example/a.jar"); });
    let e = f.run(None, None).unwrap_err().to_string();
    assert!(e.contains("not allowed"), "{e}");
    assert!(!f.exists("versions/1.21.4/1.21.4.jar"), "nothing should have been downloaded");
    assert!(list_installed(f.dir.path()).is_empty());
}

#[test]
fn a_hostile_library_path_is_refused() {
    let f = fixture(|_, v, _| { *v = v.replace("com/example/a/1/a-1.jar", "../../escape.jar"); });
    assert!(f.run(None, None).is_err());
    assert!(!f.dir.path().parent().unwrap().join("escape.jar").exists());
}

#[test]
fn legacy_assets_inherited_and_mismatched_versions_are_reported() {
    let f = fixture(|files, v, _| {
        let legacy = br#"{"objects":{},"virtual":true}"#.to_vec();
        *v = v.replace(&sha1(files.get("/index.json").unwrap()), &sha1(&legacy));
        files.insert("/index.json".into(), legacy);
    });
    assert!(f.run(None, None).unwrap_err().to_string().contains("legacy asset layout"));

    let f = fixture(|_, v, _| { *v = v.replacen(r#""mainClass""#, r#""inheritsFrom":"1.20","mainClass""#, 1); });
    assert!(f.run(None, None).unwrap_err().to_string().contains("build on another version"));

    let f = fixture(|_, v, _| { *v = v.replacen(r#""id":"1.21.4""#, r#""id":"1.99""#, 1); });
    assert!(f.run(None, None).unwrap_err().to_string().contains("expected"));
}

#[test]
fn a_folder_without_a_marker_is_not_an_installed_version() {
    let d = tempfile::tempdir().unwrap();
    fs::create_dir_all(d.path().join("versions/1.20.1")).unwrap();
    fs::write(d.path().join("versions/1.20.1/1.20.1.json"), "{}").unwrap();
    fs::create_dir_all(d.path().join("versions/1.19")).unwrap();
    fs::write(d.path().join("versions/1.19").join(MARKER), "not json").unwrap();
    assert!(list_installed(d.path()).is_empty());
    assert!(list_installed(&d.path().join("nowhere")).is_empty());
}

#[test]
fn unsafe_version_ids_are_refused() {
    let d = tempfile::tempdir().unwrap();
    for id in ["../x", "a/b", "", ".."] {
        let r = install_version(&VersionRef { id, url: "https://piston-meta.mojang.com/x.json", sha1: "aa" }, d.path(), &Config::mojang(), None, None);
        assert!(r.is_err(), "{id:?}");
    }
}

#[test]
fn mojang_host_policy() {
    let h = Hosts::Mojang;
    for ok in ["https://piston-meta.mojang.com/v1/packages/a.json", "https://piston-data.mojang.com/x", "https://launcher.mojang.com/v1/objects/abc/client.jar", "https://launchermeta.mojang.com/v1/packages/a/1.8.json", "https://libraries.minecraft.net/a/b.jar",
               "https://resources.download.minecraft.net/ab/abcd"] {
        assert!(h.check(ok).is_ok(), "{ok}");
    }
    for bad in ["http://piston-meta.mojang.com/a", "https://evil.example/a", "https://piston-meta.mojang.com.evil.example/a",
                "https://piston-meta.mojang.com@evil.example/a", "https://evil.example/https://piston-meta.mojang.com/", "ftp://libraries.minecraft.net/a", "piston-meta.mojang.com/a", ""] {
        assert!(h.check(bad).is_err(), "{bad}");
    }
}
