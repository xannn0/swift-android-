use serde::Deserialize;
use swift_core::Result;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VersionKind { Release, Snapshot, OldBeta, OldAlpha, #[serde(other)] Other }

#[derive(Clone, Debug, Deserialize)]
pub struct VersionEntry {
    pub id: String,
    #[serde(rename = "type")]
    pub kind: VersionKind,
    pub url: String,
    pub sha1: Option<String>,
    #[serde(rename = "releaseTime")]
    pub release_time: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct Latest { pub release: String, pub snapshot: String }

#[derive(Clone, Debug, Deserialize)]
pub struct VersionManifest { pub latest: Latest, pub versions: Vec<VersionEntry> }

pub const MANIFEST_URL: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

impl VersionManifest {
    pub fn parse(json: &str) -> Result<Self> { Ok(serde_json::from_str(json)?) }
    pub fn find(&self, id: &str) -> Option<&VersionEntry> { self.versions.iter().find(|v| v.id == id) }
    pub fn releases(&self) -> impl Iterator<Item = &VersionEntry> { self.versions.iter().filter(|v| v.kind == VersionKind::Release) }
}

#[cfg(test)]
mod tests {
    use super::*;
    const M: &str = r#"{"latest":{"release":"1.21.4","snapshot":"25w02a"},"versions":[
      {"id":"25w02a","type":"snapshot","url":"https://x/a.json","sha1":"aa","releaseTime":"2025-01-08T00:00:00+00:00"},
      {"id":"1.21.4","type":"release","url":"https://x/b.json","sha1":"bb","releaseTime":"2024-12-03T00:00:00+00:00"},
      {"id":"b1.7.3","type":"old_beta","url":"https://x/c.json","sha1":"cc","releaseTime":"2011-07-08T00:00:00+00:00"},
      {"id":"weird","type":"future_kind","url":"https://x/d.json","releaseTime":"2030-01-01T00:00:00+00:00"}]}"#;
    #[test]
    fn parses_and_filters() {
        let m = VersionManifest::parse(M).unwrap();
        assert_eq!(m.latest.release, "1.21.4");
        assert_eq!(m.releases().map(|v| v.id.as_str()).collect::<Vec<_>>(), ["1.21.4"]);
        assert_eq!(m.find("weird").unwrap().kind, VersionKind::Other);
        assert!(m.find("nope").is_none());
    }
    #[test]
    fn bad_json_is_an_error() { assert!(VersionManifest::parse("{").is_err()); }
}
