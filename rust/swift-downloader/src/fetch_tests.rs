use super::*;
use sha2::{Digest, Sha256};
use std::io::{BufRead, BufReader};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::AtomicUsize;
use std::sync::Arc;
use std::thread;

#[derive(Clone, Copy)]
enum Mode { Normal, DropFirstAfter(usize), IgnoreRange, Status(u16), FailTwiceThenOk }

/// Tiny HTTP/1.1 server: one body, optional Range support, scripted failures.
struct Server { url: String, hits: Arc<AtomicUsize> }

fn serve(body: Vec<u8>, mode: Mode) -> Server {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/f", listener.local_addr().unwrap());
    let hits = Arc::new(AtomicUsize::new(0));
    let h2 = hits.clone();
    thread::spawn(move || {
        for stream in listener.incoming() {
            let Ok(stream) = stream else { break };
            let n = h2.fetch_add(1, Ordering::SeqCst);
            let body = body.clone();
            thread::spawn(move || handle(stream, &body, mode, n));
        }
    });
    Server { url, hits }
}

fn handle(mut s: TcpStream, body: &[u8], mode: Mode, nth: usize) {
    let mut r = BufReader::new(s.try_clone().unwrap());
    let mut range_start: Option<usize> = None;
    let mut line = String::new();
    loop {
        line.clear();
        if r.read_line(&mut line).unwrap_or(0) == 0 || line == "\r\n" { break; }
        if let Some(v) = line.to_ascii_lowercase().strip_prefix("range: bytes=") {
            range_start = v.trim().trim_end_matches('-').parse().ok();
        }
    }
    if let Mode::Status(code) = mode { let _ = write!(s, "HTTP/1.1 {code} X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return; }
    if let Mode::FailTwiceThenOk = mode { if nth < 2 { let _ = write!(s, "HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return; } }
    let honour = !matches!(mode, Mode::IgnoreRange);
    let (status, start) = match range_start { Some(st) if honour && st < body.len() => ("206 Partial Content", st), _ => ("200 OK", 0) };
    let slice = &body[start..];
    let _ = write!(s, "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", slice.len());
    if let (Mode::DropFirstAfter(cut), 0) = (mode, nth) { let _ = s.write_all(&slice[..cut.min(slice.len())]); return; } // truncated body
    let _ = s.write_all(slice);
}

fn data(n: usize) -> Vec<u8> { (0..n).map(|i| (i * 31 % 251) as u8).collect() }
fn sha(d: &[u8]) -> Checksum { Checksum::Sha256(hex::encode(Sha256::digest(d))) }
fn fast() -> Options<'static> { Options { backoff_base: Duration::from_millis(5), ..Options::default() } }

#[test]
fn downloads_and_verifies() {
    let d = data(300_000); let srv = serve(d.clone(), Mode::Normal);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("a/b.bin");
    assert_eq!(download(&srv.url, &dest, &sha(&d), &fast()).unwrap(), 300_000);
    assert_eq!(fs::read(&dest).unwrap(), d);
    assert!(!part_path(&dest).exists());
}

#[test]
fn skips_download_when_file_already_valid() {
    let d = data(1000); let srv = serve(d.clone(), Mode::Normal);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("x");
    fs::write(&dest, &d).unwrap();
    download(&srv.url, &dest, &sha(&d), &fast()).unwrap();
    assert_eq!(srv.hits.load(Ordering::SeqCst), 0);
}

#[test]
fn resumes_after_truncated_connection() {
    let d = data(400_000); let srv = serve(d.clone(), Mode::DropFirstAfter(150_000));
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("r");
    download(&srv.url, &dest, &sha(&d), &fast()).unwrap();
    assert_eq!(fs::read(&dest).unwrap(), d);
    assert!(srv.hits.load(Ordering::SeqCst) >= 2);
}

#[test]
fn resumes_existing_part_file_with_range() {
    let d = data(100_000); let srv = serve(d.clone(), Mode::Normal);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("p");
    fs::write(part_path(&dest), &d[..40_000]).unwrap();
    download(&srv.url, &dest, &sha(&d), &fast()).unwrap();
    assert_eq!(fs::read(&dest).unwrap(), d);
}

#[test]
fn server_ignoring_range_restarts_cleanly() {
    let d = data(100_000); let srv = serve(d.clone(), Mode::IgnoreRange);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("i");
    fs::write(part_path(&dest), &d[..40_000]).unwrap();
    download(&srv.url, &dest, &sha(&d), &fast()).unwrap();
    assert_eq!(fs::read(&dest).unwrap(), d);
}

#[test]
fn retries_transient_5xx() {
    let d = data(5000); let srv = serve(d.clone(), Mode::FailTwiceThenOk);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("t");
    download(&srv.url, &dest, &sha(&d), &fast()).unwrap();
    assert_eq!(srv.hits.load(Ordering::SeqCst), 3);
}

#[test]
fn permanent_404_is_not_retried() {
    let srv = serve(vec![], Mode::Status(404));
    let t = tempfile::tempdir().unwrap();
    let e = download(&srv.url, &t.path().join("n"), &Checksum::None, &fast()).unwrap_err();
    assert!(matches!(e, Error::Network(_)));
    assert_eq!(srv.hits.load(Ordering::SeqCst), 1);
}

#[test]
fn bad_checksum_is_refused_and_nothing_is_left_at_dest() {
    let d = data(2000); let srv = serve(d, Mode::Normal);
    let t = tempfile::tempdir().unwrap(); let dest = t.path().join("c");
    let e = download(&srv.url, &dest, &Checksum::Sha256("00".repeat(32)), &Options { max_attempts: 2, ..fast() }).unwrap_err();
    assert!(matches!(e, Error::Checksum { .. }), "{e:?}");
    assert!(!dest.exists());
}

#[test]
fn cancellation_stops_download() {
    let d = data(50_000); let srv = serve(d, Mode::Normal);
    let t = tempfile::tempdir().unwrap();
    let flag = AtomicBool::new(true);
    let e = download(&srv.url, &t.path().join("x"), &Checksum::None, &Options { cancel: Some(&flag), ..fast() }).unwrap_err();
    assert!(matches!(e, Error::Cancelled));
}

#[test]
fn reports_progress() {
    let d = data(500_000); let srv = serve(d.clone(), Mode::Normal);
    let t = tempfile::tempdir().unwrap();
    let last = std::cell::Cell::new(0u64);
    let cb = |p: Progress| { last.set(p.downloaded); };
    download(&srv.url, &t.path().join("g"), &sha(&d), &Options { on_progress: Some(&cb), ..fast() }).unwrap();
    assert_eq!(last.get(), 500_000);
}

#[test]
fn failures_are_visible_not_silent() {
    // A download that keeps failing must say why, instead of looking stuck.
    let srv = serve(vec![], Mode::Status(503));
    let dir = tempfile::tempdir().unwrap();
    let opts = Options { max_attempts: 2, ..fast() };
    assert!(download(&srv.url, &dir.path().join("f"), &Checksum::None, &opts).is_err());
    let note = last_note_local();
    assert!(note.contains("attempt 2/2 failed") && note.contains("503"), "{note}");
    // And the note is cleared by the next successful download.
    let ok = serve(b"hello".to_vec(), Mode::Normal);
    download(&ok.url, &dir.path().join("g"), &Checksum::None, &fast()).unwrap();
    assert_eq!(last_note_local(), "");
}
