//! Asset index: the list of sounds, textures and language files a version needs.
//! Objects are stored by content hash under `assets/objects/<first two hex>/<hash>`.
use serde::Deserialize;
use std::collections::{BTreeMap, HashMap};
use std::path::PathBuf;
use swift_core::{Error, Result};

pub const RESOURCES_URL: &str = "https://resources.download.minecraft.net";

#[derive(Deserialize)]
struct RawObject { hash: String, size: u64 }

#[derive(Deserialize)]
struct RawIndex {
    objects: HashMap<String, RawObject>,
    #[serde(default, rename = "virtual")]
    virtual_: bool,
    #[serde(default)]
    map_to_resources: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AssetObject { pub hash: String, pub size: u64 }

impl AssetObject {
    pub fn url(&self) -> String { self.url_with(RESOURCES_URL) }
    pub fn url_with(&self, base: &str) -> String { format!("{}/{}/{}", base.trim_end_matches('/'), &self.hash[..2], self.hash) }
    /// Relative to the game directory.
    pub fn rel_path(&self) -> PathBuf { PathBuf::from(format!("assets/objects/{}/{}", &self.hash[..2], self.hash)) }
}

/// Unique objects of an index (many names share one hash), sorted by hash so the order is stable.
/// Indexes of very old versions (`virtual` / `map_to_resources`) need files copied to extra places; that is not
/// supported yet, and saying so beats installing a version that then launches without its sounds.
pub fn parse_index(json: &str) -> Result<Vec<AssetObject>> {
    let raw: RawIndex = serde_json::from_str(json)?;
    if raw.virtual_ || raw.map_to_resources {
        return Err(Error::Other("this version uses the legacy asset layout (before 1.7), which is not supported yet".into()));
    }
    let mut unique = BTreeMap::new();
    for (name, o) in raw.objects {
        let ok = o.hash.len() == 40 && o.hash.bytes().all(|c| c.is_ascii_hexdigit());
        if !ok { return Err(Error::Parse(format!("asset {name:?} has an invalid hash"))); }
        unique.insert(o.hash.to_ascii_lowercase(), o.size);
    }
    Ok(unique.into_iter().map(|(hash, size)| AssetObject { hash, size }).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    const H1: &str = "aaaaaaaaaabbbbbbbbbbccccccccccdddddddddd";
    const H2: &str = "0123456789abcdef0123456789abcdef01234567";

    #[test]
    fn dedups_by_hash_and_sorts() {
        let j = format!(r#"{{"objects":{{"b.ogg":{{"hash":"{H1}","size":5}},"a.ogg":{{"hash":"{H1}","size":5}},"c.png":{{"hash":"{H2}","size":9}}}}}}"#);
        let o = parse_index(&j).unwrap();
        assert_eq!(o, vec![AssetObject { hash: H2.into(), size: 9 }, AssetObject { hash: H1.into(), size: 5 }]);
    }
    #[test]
    fn url_and_path_use_the_two_letter_prefix() {
        let o = AssetObject { hash: H1.into(), size: 1 };
        assert_eq!(o.url(), format!("https://resources.download.minecraft.net/aa/{H1}"));
        assert_eq!(o.rel_path(), PathBuf::from(format!("assets/objects/aa/{H1}")));
    }
    #[test]
    fn bad_hashes_are_refused() {
        for bad in ["short", "../../../../etc/passwdxxxxxxxxxxxxxxxxxxxxxxxxxxx", "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"] {
            let j = format!(r#"{{"objects":{{"x":{{"hash":"{bad}","size":1}}}}}}"#);
            assert!(parse_index(&j).is_err(), "{bad}");
        }
    }
    #[test]
    fn legacy_layout_is_reported_not_half_installed() {
        let e = parse_index(r#"{"objects":{},"virtual":true}"#).unwrap_err().to_string();
        assert!(e.contains("legacy asset layout"), "{e}");
        assert!(parse_index(r#"{"objects":{},"map_to_resources":true}"#).is_err());
    }
    #[test]
    fn malformed_json_is_an_error() { assert!(parse_index("{").is_err()); assert!(parse_index(r#"{"nope":1}"#).is_err()); }
}
