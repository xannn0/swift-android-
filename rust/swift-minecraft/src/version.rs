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
    /// Modern launch arguments (1.13+).
    #[serde(default)]
    pub arguments: Option<Arguments>,
    /// Legacy launch arguments (before 1.13): one string, split on spaces.
    #[serde(rename = "minecraftArguments")]
    pub minecraft_arguments: Option<String>,
    #[serde(rename = "type")]
    pub kind: Option<String>,
}

#[derive(Clone, Debug, Default, Deserialize)]
pub struct Arguments {
    #[serde(default)] pub game: Vec<Arg>,
    #[serde(default)] pub jvm: Vec<Arg>,
}

/// One entry of `arguments.game` / `arguments.jvm`: a plain string, or strings that apply only under rules.
#[derive(Clone, Debug, Deserialize)]
#[serde(untagged)]
pub enum Arg {
    Plain(String),
    Conditional { #[serde(default)] rules: Vec<Rule>, value: OneOrMany },
}

#[derive(Clone, Debug, Deserialize)]
#[serde(untagged)]
pub enum OneOrMany { One(String), Many(Vec<String>) }
impl OneOrMany {
    pub fn to_vec(&self) -> Vec<String> { match self { OneOrMany::One(s) => vec![s.clone()], OneOrMany::Many(v) => v.clone() } }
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
