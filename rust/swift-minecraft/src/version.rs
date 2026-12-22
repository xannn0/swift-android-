use crate::rules::{allowed, Rule, TargetEnv};
use serde::Deserialize;
use std::collections::HashMap;
use swift_core::Result;

#[derive(Clone, Debug, Deserialize)]
pub struct FileRef {
    pub url: String,
    pub sha1: Option<String>,
    pub size: Option<u64>,
    pub path: Option<String>,
}

#[derive(Clone, Debug, Deserialize)]
pub struct AssetIndexRef {
    pub id: String,
    pub url: String,
    pub sha1: Option<String>,
    pub size: Option<u64>,
}

#[derive(Clone, Debug, Deserialize)]
pub struct JavaVersion {
    pub component: Option<String>,
    #[serde(rename = "majorVersion")]
    pub major_version: u32,
}

#[derive(Clone, Debug, Deserialize)]
pub struct LibraryArtifacts { pub artifact: Option<FileRef>, #[serde(default)] pub classifiers: HashMap<String, FileRef> }

#[derive(Clone, Debug, Deserialize)]
pub struct Library {
    pub name: String,
    pub downloads: Option<LibraryArtifacts>,
    #[serde(default)]
    pub rules: Vec<Rule>,
    /// Old-style natives map, e.g. {"linux":"natives-linux"}
    #[serde(default)]
    pub natives: HashMap<String, String>,
}

#[derive(Clone, Debug, Deserialize)]
pub struct VersionJson {
    pub id: String,
    #[serde(rename = "mainClass")]
    pub main_class: String,
    #[serde(rename = "assetIndex")]
    pub asset_index: Option<AssetIndexRef>,
    pub assets: Option<String>,
    #[serde(default)]
    pub downloads: HashMap<String, FileRef>,
    #[serde(default)]
    pub libraries: Vec<Library>,
    #[serde(rename = "javaVersion")]
    pub java_version: Option<JavaVersion>,
    #[serde(rename = "inheritsFrom")]
    pub inherits_from: Option<String>,
}

impl VersionJson {
    pub fn parse(json: &str) -> Result<Self> { Ok(serde_json::from_str(json)?) }

    /// Libraries that apply to this environment (rules evaluated).
    pub fn active_libraries<'a>(&'a self, env: &'a TargetEnv) -> impl Iterator<Item = &'a Library> + 'a {
        self.libraries.iter().filter(move |l| allowed(&l.rules, env))
    }
}

impl Library {
    /// LWJGL jars are replaced by Android-specific builds, so the installer must not use Mojang's desktop natives.
    pub fn is_lwjgl(&self) -> bool { self.name.starts_with("org.lwjgl") }
    pub fn is_native_classifier_only(&self) -> bool {
        self.name.rsplit(':').next().map_or(false, |c| c.starts_with("natives-"))
    }
}
