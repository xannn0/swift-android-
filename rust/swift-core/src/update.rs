//! App self-update: decide whether a GitHub release is newer than the running app and which files to fetch.
//! Pure logic (no network), so it is fully testable on the host.
use crate::{Error, Result};
use serde::{Deserialize, Serialize};

/// Where releases are published. Update files are only ever fetched from under [`RELEASE_URL_PREFIX`].
pub const RELEASES_API: &str = "https://api.github.com/repos/xannn0/swift-android-/releases?per_page=10";
pub const RELEASE_URL_PREFIX: &str = "https://github.com/xannn0/swift-android-/releases/download/";
const APK_SUFFIX: &str = "-arm64-v8a.apk";

/// A plain `X.Y.Z` version, optionally written with a leading `v`. Anything else (suffixes like `-beta`) is rejected,
/// so a malformed tag is ignored instead of being misread.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub struct Version(pub u64, pub u64, pub u64);

impl Version {
    pub fn parse(s: &str) -> Option<Version> {
        let s = s.trim();
        let s = s.strip_prefix('v').or_else(|| s.strip_prefix('V')).unwrap_or(s);
        let mut it = s.split('.');
        let (a, b, c) = (it.next()?, it.next()?, it.next()?);
        if it.next().is_some() { return None; }
        let num = |p: &str| if !p.is_empty() && p.bytes().all(|c| c.is_ascii_digit()) { p.parse::<u64>().ok() } else { None };
        Some(Version(num(a)?, num(b)?, num(c)?))
    }
}

#[derive(Deserialize)]
struct Asset { name: String, browser_download_url: String, #[serde(default)] size: u64 }

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    #[serde(default)] name: Option<String>,
    #[serde(default)] body: Option<String>,
    #[serde(default)] draft: bool,
    #[serde(default)] prerelease: bool,
    #[serde(default)] assets: Vec<Asset>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Update {
    pub version: String,
    pub title: String,
    pub notes: String,
    pub apk_name: String,
    pub apk_url: String,
    pub apk_size: u64,
    pub sha256_url: String,
}

/// Newest release that is newer than `current`, has an arm64 APK and its `.sha256` file, with both files hosted
/// under this project's release URL. Drafts are skipped; pre-releases only when `include_prerelease`.
pub fn find_update(releases_json: &str, current: &str, include_prerelease: bool) -> Result<Option<Update>> {
    let current = Version::parse(current).ok_or_else(|| Error::Parse(format!("current version {current:?} is not X.Y.Z")))?;
    let releases: Vec<Release> = serde_json::from_str(releases_json)?;
    let mut best: Option<(Version, Update)> = None;
    for r in releases {
        if r.draft || (r.prerelease && !include_prerelease) { continue; }
        let Some(v) = Version::parse(&r.tag_name) else { continue };
        if v <= current || best.as_ref().map_or(false, |(b, _)| v <= *b) { continue; }
        let Some(apk) = r.assets.iter().find(|a| a.name.ends_with(APK_SUFFIX) && is_trusted_url(&a.browser_download_url)) else { continue };
        let sha_name = format!("{}.sha256", apk.name);
        let Some(sha) = r.assets.iter().find(|a| a.name == sha_name && is_trusted_url(&a.browser_download_url)) else { continue };
        best = Some((v, Update {
            version: format!("{}.{}.{}", v.0, v.1, v.2),
            title: r.name.filter(|n| !n.trim().is_empty()).unwrap_or_else(|| r.tag_name.clone()),
            notes: r.body.unwrap_or_default(),
            apk_name: apk.name.clone(),
            apk_url: apk.browser_download_url.clone(),
            apk_size: apk.size,
            sha256_url: sha.browser_download_url.clone(),
        }));
    }
    Ok(best.map(|(_, u)| u))
}

/// Only this project's GitHub release downloads are accepted as update sources.
pub fn is_trusted_url(url: &str) -> bool {
    url.starts_with(RELEASE_URL_PREFIX) && !url.contains("..") && !url.contains('@') && url.len() < 512
}

/// Reads the SHA-256 for `file_name` out of a `sha256sum`-style file (`<64 hex>  <name>` or `<64 hex> *<name>`).
pub fn parse_sha256_file(text: &str, file_name: &str) -> Option<String> {
    text.lines().find_map(|line| {
        let (hash, rest) = line.trim().split_once(char::is_whitespace)?;
        let name = rest.trim().trim_start_matches('*');
        (name == file_name && hash.len() == 64 && hash.bytes().all(|c| c.is_ascii_hexdigit())).then(|| hash.to_ascii_lowercase())
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const P: &str = RELEASE_URL_PREFIX;
    fn release(tag: &str, prerelease: bool, draft: bool, with_sha: bool, host: &str) -> String {
        let apk = format!("Swift-Android-{tag}-arm64-v8a.apk");
        let mut assets = vec![format!(r#"{{"name":"{apk}","browser_download_url":"{host}{tag}/{apk}","size":10000000}}"#)];
        if with_sha { assets.push(format!(r#"{{"name":"{apk}.sha256","browser_download_url":"{host}{tag}/{apk}.sha256","size":100}}"#)); }
        format!(r#"{{"tag_name":"{tag}","name":"Swift Android {tag}","body":"notes {tag}","draft":{draft},"prerelease":{prerelease},"assets":[{}]}}"#, assets.join(","))
    }
    fn list(items: &[String]) -> String { format!("[{}]", items.join(",")) }

    #[test]
    fn version_parsing() {
        assert_eq!(Version::parse("v0.2.0"), Some(Version(0, 2, 0)));
        assert_eq!(Version::parse("1.10.3"), Some(Version(1, 10, 3)));
        for bad in ["", "v1", "1.2", "1.2.3.4", "1.2.x", "v1.2.3-beta", "1..3", "-1.0.0", "1.2.3 "] {
            // trailing space is trimmed, so only that one is valid
            if bad == "1.2.3 " { assert!(Version::parse(bad).is_some()); } else { assert_eq!(Version::parse(bad), None, "{bad:?}"); }
        }
    }

    #[test]
    fn versions_compare_numerically_not_as_text() {
        assert!(Version::parse("0.10.0") > Version::parse("0.9.0"));
        assert!(Version::parse("1.0.0") > Version::parse("0.99.99"));
    }

    #[test]
    fn newer_release_is_offered() {
        let j = list(&[release("v0.2.0", true, false, true, P)]);
        let u = find_update(&j, "0.1.0", true).unwrap().unwrap();
        assert_eq!(u.version, "0.2.0");
        assert_eq!(u.notes, "notes v0.2.0");
        assert_eq!(u.apk_name, "Swift-Android-v0.2.0-arm64-v8a.apk");
        assert!(u.sha256_url.ends_with(".apk.sha256"));
    }

    #[test]
    fn same_or_older_is_not_offered() {
        let j = list(&[release("v0.1.0", false, false, true, P)]);
        assert_eq!(find_update(&j, "0.1.0", true).unwrap(), None);
        assert_eq!(find_update(&j, "0.2.0", true).unwrap(), None);
    }

    #[test]
    fn picks_the_newest_regardless_of_order() {
        let j = list(&[release("v0.2.0", false, false, true, P), release("v0.10.0", false, false, true, P), release("v0.3.0", false, false, true, P)]);
        assert_eq!(find_update(&j, "0.1.0", true).unwrap().unwrap().version, "0.10.0");
    }

    #[test]
    fn drafts_and_unwanted_prereleases_are_skipped() {
        let j = list(&[release("v0.3.0", false, true, true, P), release("v0.2.0", true, false, true, P)]);
        assert_eq!(find_update(&j, "0.1.0", false).unwrap(), None);
        assert_eq!(find_update(&j, "0.1.0", true).unwrap().unwrap().version, "0.2.0");
    }

    #[test]
    fn release_without_checksum_file_is_not_offered() {
        let j = list(&[release("v0.2.0", false, false, false, P)]);
        assert_eq!(find_update(&j, "0.1.0", true).unwrap(), None);
    }

    #[test]
    fn files_hosted_elsewhere_are_refused() {
        for host in ["https://evil.example/releases/download/", "http://github.com/xannn0/swift-android-/releases/download/",
                     "https://github.com/someone-else/swift-android-/releases/download/"] {
            let j = list(&[release("v0.2.0", false, false, true, host)]);
            assert_eq!(find_update(&j, "0.1.0", true).unwrap(), None, "{host}");
        }
        assert!(!is_trusted_url(&format!("{P}../../x")));
        assert!(!is_trusted_url(&format!("{P}v1@evil.example/x")));
    }

    #[test]
    fn a_broken_release_does_not_hide_a_good_one() {
        let j = list(&[release("v0.3.0", false, false, false, P), release("not-a-version", false, false, true, P), release("v0.2.0", false, false, true, P)]);
        assert_eq!(find_update(&j, "0.1.0", true).unwrap().unwrap().version, "0.2.0");
    }

    #[test]
    fn bad_input_is_an_error_not_a_panic() {
        assert!(find_update("not json", "0.1.0", true).is_err());
        assert!(find_update("[]", "banana", true).is_err());
        assert_eq!(find_update("[]", "0.1.0", true).unwrap(), None);
    }

    #[test]
    fn sha256_file_parsing() {
        let h = "a".repeat(64);
        assert_eq!(parse_sha256_file(&format!("{h}  app.apk\n"), "app.apk"), Some(h.clone()));
        assert_eq!(parse_sha256_file(&format!("{}  *app.apk", h.to_uppercase()), "app.apk"), Some(h.clone()));
        assert_eq!(parse_sha256_file(&format!("{h}  other.apk\n"), "app.apk"), None);
        assert_eq!(parse_sha256_file("abc  app.apk", "app.apk"), None);
        assert_eq!(parse_sha256_file(&format!("{}zz  app.apk", "a".repeat(62)), "app.apk"), None);
    }
}
