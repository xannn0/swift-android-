use crate::checksum::Checksum;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};
use swift_core::{Error, Result};

#[derive(Clone, Copy, Debug)]
pub struct Progress {
    pub downloaded: u64,
    pub total: Option<u64>,
    pub bytes_per_sec: f64,
}

pub struct Options<'a> {
    pub max_attempts: u32,
    pub backoff_base: Duration,
    pub connect_timeout: Duration,
    pub read_timeout: Duration,
    pub cancel: Option<&'a AtomicBool>,
    pub on_progress: Option<&'a dyn Fn(Progress)>,
    pub user_agent: &'a str,
}

impl Default for Options<'_> {
    fn default() -> Self {
        Self {
            max_attempts: 5,
            backoff_base: Duration::from_millis(500),
            connect_timeout: Duration::from_secs(15),
            read_timeout: Duration::from_secs(30),
            cancel: None,
            on_progress: None,
            user_agent: "SwiftAndroid/0.1",
        }
    }
}

/// What the running download is doing when it is not making progress, e.g. "attempt 2/5 failed: <reason>".
/// Without this a failing network looks like a download stuck at 0%. One download runs at a time in the app.
static NOTE: Mutex<String> = Mutex::new(String::new());

pub fn last_note() -> String { NOTE.lock().map(|n| n.clone()).unwrap_or_default() }
fn set_note(s: String) {
    #[cfg(test)]
    LOCAL_NOTE.with(|l| *l.borrow_mut() = s.clone());
    if let Ok(mut n) = NOTE.lock() { *n = s; }
}

// Tests run in parallel threads and share NOTE; each test reads its own thread's copy instead.
#[cfg(test)]
thread_local! { static LOCAL_NOTE: std::cell::RefCell<String> = std::cell::RefCell::new(String::new()); }
#[cfg(test)]
pub(crate) fn last_note_local() -> String { LOCAL_NOTE.with(|l| l.borrow().clone()) }

fn part_path(dest: &Path) -> PathBuf {
    let mut s = dest.as_os_str().to_owned();
    s.push(".part");
    PathBuf::from(s)
}

fn is_cancelled(o: &Options) -> bool { o.cancel.map_or(false, |c| c.load(Ordering::Relaxed)) }

/// Download `url` to `dest`. Returns the number of bytes in the finished file.
/// Already-valid files are not downloaded again.
pub fn download(url: &str, dest: &Path, checksum: &Checksum, opts: &Options) -> Result<u64> {
    if let Some(parent) = dest.parent() { fs::create_dir_all(parent).map_err(|e| Error::io(parent, e))?; }
    if dest.is_file() && checksum.expected().is_some() && verify_file(dest, checksum).is_ok() {
        return Ok(fs::metadata(dest).map_err(|e| Error::io(dest, e))?.len());
    }
    set_note(String::new());
    let part = part_path(dest);
    let mut last_err = Error::Other("no attempts made".into());
    for attempt in 0..opts.max_attempts.max(1) {
        if is_cancelled(opts) { return Err(Error::Cancelled); }
        if attempt > 0 {
            sleep_cancellable(opts.backoff_base * 2u32.saturating_pow(attempt - 1), opts);
            if is_cancelled(opts) { return Err(Error::Cancelled); }
        }
        match attempt_once(url, &part, opts) {
            Ok(()) => match verify_file(&part, checksum) {
                Ok(()) => {
                    fs::rename(&part, dest).map_err(|e| Error::io(dest, e))?;
                    set_note(String::new());
                    return Ok(fs::metadata(dest).map_err(|e| Error::io(dest, e))?.len());
                }
                Err(e) => { let _ = fs::remove_file(&part); last_err = e; } // corrupt: start over next attempt
            },
            Err(Error::Cancelled) => return Err(Error::Cancelled),
            Err(e @ Error::Network(_)) if is_permanent(&e) => { set_note(format!("failed: {e}")); return Err(e); }
            Err(e) => last_err = e,
        }
        set_note(format!("attempt {}/{} failed: {}", attempt + 1, opts.max_attempts.max(1), last_err));
    }
    Err(last_err)
}

fn is_permanent(e: &Error) -> bool {
    // 4xx other than 408/429 will not get better by retrying.
    if let Error::Network(m) = e {
        if let Some(code) = m.strip_prefix("HTTP ").and_then(|r| r.split_whitespace().next()).and_then(|c| c.parse::<u16>().ok()) {
            return (400..500).contains(&code) && code != 408 && code != 429 && code != 416;
        }
    }
    false
}

fn sleep_cancellable(total: Duration, o: &Options) {
    let step = Duration::from_millis(50);
    let mut left = total;
    while left > Duration::ZERO && !is_cancelled(o) {
        let s = left.min(step);
        std::thread::sleep(s);
        left -= s;
    }
}

fn attempt_once(url: &str, part: &Path, opts: &Options) -> Result<()> {
    let have = fs::metadata(part).map(|m| m.len()).unwrap_or(0);
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(opts.connect_timeout)
        .timeout_read(opts.read_timeout)
        .user_agent(opts.user_agent)
        .build();
    let mut req = agent.get(url);
    if have > 0 { req = req.set("Range", &format!("bytes={have}-")); }
    let resp = match req.call() {
        Ok(r) => r,
        Err(ureq::Error::Status(416, _)) => { let _ = fs::remove_file(part); return Err(Error::Network("HTTP 416 stale partial file, restarting".into())); }
        Err(ureq::Error::Status(code, r)) => return Err(Error::Network(format!("HTTP {code} {}", r.status_text()))),
        Err(e) => return Err(Error::Network(e.to_string())),
    };
    let status = resp.status();
    let resume = status == 206 && have > 0;
    let content_len = resp.header("Content-Length").and_then(|v| v.parse::<u64>().ok());
    let total = content_len.map(|l| if resume { l + have } else { l });

    let mut file: File = if resume {
        OpenOptions::new().append(true).open(part).map_err(|e| Error::io(part, e))?
    } else {
        File::create(part).map_err(|e| Error::io(part, e))? // server ignored Range (200): restart from zero
    };
    let mut downloaded = if resume { have } else { 0 };
    let mut reader = resp.into_reader();
    let mut buf = vec![0u8; 64 * 1024];
    let start = Instant::now();
    let base = downloaded;
    let mut last_report = Instant::now() - Duration::from_secs(1);
    loop {
        if is_cancelled(opts) { return Err(Error::Cancelled); }
        let n = reader.read(&mut buf).map_err(|e| Error::Network(format!("read failed: {e}")))?;
        if n == 0 { break; }
        file.write_all(&buf[..n]).map_err(|e| Error::io(part, e))?;
        downloaded += n as u64;
        if last_report.elapsed() >= Duration::from_millis(100) {
            last_report = Instant::now();
            if let Some(cb) = opts.on_progress {
                let secs = start.elapsed().as_secs_f64().max(0.001);
                cb(Progress { downloaded, total, bytes_per_sec: (downloaded - base) as f64 / secs });
            }
        }
    }
    file.flush().map_err(|e| Error::io(part, e))?;
    if let Some(t) = total { if downloaded != t { return Err(Error::Network(format!("connection ended early: {downloaded} of {t} bytes"))); } }
    if let Some(cb) = opts.on_progress {
        let secs = start.elapsed().as_secs_f64().max(0.001);
        cb(Progress { downloaded, total: total.or(Some(downloaded)), bytes_per_sec: (downloaded - base) as f64 / secs });
    }
    Ok(())
}

fn verify_file(path: &Path, checksum: &Checksum) -> Result<()> {
    let Some(expected) = checksum.expected() else { return Ok(()) };
    let mut h = checksum.hasher();
    let mut f = File::open(path).map_err(|e| Error::io(path, e))?;
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).map_err(|e| Error::io(path, e))?;
        if n == 0 { break; }
        h.update(&buf[..n]);
    }
    let actual = h.finish();
    if actual.eq_ignore_ascii_case(expected) { Ok(()) } else {
        Err(Error::Checksum { what: path.display().to_string(), expected: expected.to_string(), actual })
    }
}

#[cfg(test)]
#[path = "fetch_tests.rs"]
mod tests;
