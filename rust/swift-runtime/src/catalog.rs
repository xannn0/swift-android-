use serde::{Deserialize, Serialize};
use swift_core::{Error, Result};

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct RuntimeEntry {
    /// Unique directory name, e.g. "jre17-arm64-20210825".
    pub id: String,
    pub java_major: u32,
    pub arch: String,
    pub url: String,
    pub sha256: String,
    pub size: u64,
    /// Free-text provenance and licence note shown to the user.
    #[serde(default)]
    pub source: String,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Catalog { pub runtimes: Vec<RuntimeEntry> }

impl Catalog {
    /// Parse and validate. Entries without a pinned digest, with a non-HTTPS URL or an
    /// id that is not a plain directory name are rejected: a bad catalog fails loudly.
    pub fn parse(json: &str) -> Result<Self> {
        let c: Catalog = serde_json::from_str(json)?;
        for e in &c.runtimes { e.validate()?; }
        Ok(c)
    }

    pub fn entry_for(&self, java_major: u32, arch: &str) -> Option<&RuntimeEntry> {
        self.runtimes.iter().filter(|e| e.java_major == java_major && e.arch == arch).last()
    }
}

impl RuntimeEntry {
    pub fn validate(&self) -> Result<()> {
        let bad = |m: &str| Err(Error::Parse(format!("runtime catalog entry {:?}: {m}", self.id)));
        if self.id.is_empty() || self.id.len() > 64 || !self.id.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.')) || self.id.starts_with('.') {
            return bad("invalid id");
        }
        if !self.url.starts_with("https://") { return bad("url must be https"); }
        if self.sha256.len() != 64 || !self.sha256.chars().all(|c| c.is_ascii_hexdigit()) { return bad("sha256 must be 64 hex characters"); }
        if self.java_major == 0 { return bad("java_major missing"); }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn entry(extra: &str) -> String {
        format!(r#"{{"runtimes":[{{"id":"jre17-arm64","java_major":17,"arch":"arm64-v8a","url":"https://example.com/a.tar.xz","sha256":"{}","size":1{extra}}}]}}"#, "ab".repeat(32))
    }
    #[test]
    fn valid_and_lookup() {
        let c = Catalog::parse(&entry("")).unwrap();
        assert!(c.entry_for(17, "arm64-v8a").is_some());
        assert!(c.entry_for(21, "arm64-v8a").is_none());
        assert!(c.entry_for(17, "x86_64").is_none());
    }
    #[test]
    fn empty_catalog_is_valid() { assert!(Catalog::parse(r#"{"runtimes":[]}"#).unwrap().runtimes.is_empty()); }
    #[test]
    fn rejects_unpinned_or_unsafe_entries() {
        assert!(Catalog::parse(&entry("").replace("https://", "http://")).is_err());
        assert!(Catalog::parse(&entry("").replace(&"ab".repeat(32), "abc")).is_err());
        assert!(Catalog::parse(&entry("").replace("jre17-arm64", "../x")).is_err());
        assert!(Catalog::parse(&entry("").replace("\"java_major\":17", "\"java_major\":0")).is_err());
    }
}
