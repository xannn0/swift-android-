use crate::{Dirs, Error, Result};
use serde::{Deserialize, Serialize};
use std::fs;

/// Persistent launcher settings. Every field here is consumed by the engine;
/// settings with no implementation are deliberately not listed.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub schema: u32,
    pub general: General,
    pub java: Java,
    pub video: Video,
    pub experimental: Experimental,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct General {
    pub theme: Theme,
    pub language: String,
    /// Absolute path of a user-chosen game directory; `None` = app-private storage.
    pub game_dir: Option<String>,
    pub max_parallel_downloads: u8,
    pub download_on_metered: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Theme { System, Dark, Black }

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Java {
    /// `None` = choose automatically from the Minecraft version.
    pub runtime_override: Option<String>,
    /// `None` = Swift recommends a heap from the detected hardware.
    pub max_heap_mb: Option<u32>,
    pub min_heap_mb: Option<u32>,
    pub custom_jvm_args: String,
    pub performance_profile: ProfileChoice,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ProfileChoice { Auto, LowEnd, Balanced, HighPerformance }

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Video {
    /// 50..=100 (% of native resolution).
    pub resolution_scale_percent: u8,
    /// `None` = uncapped (VSync decides).
    pub fps_cap: Option<u16>,
    pub vsync: bool,
    /// Renderer id from the renderer registry; `None` = automatic.
    pub renderer: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Experimental {
    pub debug_logging: bool,
    pub experimental_renderers: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self { schema: 1, general: General::default(), java: Java::default(), video: Video::default(), experimental: Experimental::default() }
    }
}
impl Default for General {
    fn default() -> Self { Self { theme: Theme::Dark, language: "en".into(), game_dir: None, max_parallel_downloads: 4, download_on_metered: true } }
}
impl Default for Java {
    fn default() -> Self { Self { runtime_override: None, max_heap_mb: None, min_heap_mb: None, custom_jvm_args: String::new(), performance_profile: ProfileChoice::Auto } }
}
impl Default for Video {
    fn default() -> Self { Self { resolution_scale_percent: 100, fps_cap: None, vsync: true, renderer: None } }
}
impl Default for Experimental {
    fn default() -> Self { Self { debug_logging: false, experimental_renderers: false } }
}

impl Settings {
    /// Clamp values to what the engine accepts so a hand-edited file cannot break a launch.
    pub fn sanitized(mut self) -> Self {
        self.video.resolution_scale_percent = self.video.resolution_scale_percent.clamp(50, 100);
        self.general.max_parallel_downloads = self.general.max_parallel_downloads.clamp(1, 8);
        if let Some(f) = self.video.fps_cap { self.video.fps_cap = Some(f.clamp(15, 240)); }
        if let (Some(min), Some(max)) = (self.java.min_heap_mb, self.java.max_heap_mb) {
            if min > max { self.java.min_heap_mb = Some(max); }
        }
        self
    }

    /// Missing file = defaults. A corrupt file is reported, not silently overwritten.
    pub fn load(dirs: &Dirs) -> Result<Self> {
        let path = dirs.settings_file();
        match fs::read_to_string(&path) {
            Ok(s) => Ok(serde_json::from_str::<Settings>(&s)?.sanitized()),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Settings::default()),
            Err(e) => Err(Error::io(path, e)),
        }
    }

    /// Atomic save: write a temp file, then rename over the target.
    pub fn save(&self, dirs: &Dirs) -> Result<()> {
        let path = dirs.settings_file();
        if let Some(p) = path.parent() { fs::create_dir_all(p).map_err(|e| Error::io(p, e))?; }
        let tmp = path.with_extension("json.tmp");
        let json = serde_json::to_string_pretty(&self.clone().sanitized())?;
        fs::write(&tmp, json).map_err(|e| Error::io(&tmp, e))?;
        fs::rename(&tmp, &path).map_err(|e| Error::io(&path, e))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn roundtrip_and_defaults() {
        let t = tempfile::tempdir().unwrap();
        let d = Dirs::new(t.path());
        assert_eq!(Settings::load(&d).unwrap(), Settings::default());
        let mut s = Settings::default();
        s.java.max_heap_mb = Some(2048);
        s.video.renderer = Some("gl4es".into());
        s.save(&d).unwrap();
        assert_eq!(Settings::load(&d).unwrap(), s);
    }
    #[test]
    fn partial_file_fills_defaults_and_clamps() {
        let t = tempfile::tempdir().unwrap();
        let d = Dirs::new(t.path());
        std::fs::create_dir_all(d.config()).unwrap();
        std::fs::write(d.settings_file(), r#"{"video":{"resolution_scale_percent":10},"general":{"max_parallel_downloads":99}}"#).unwrap();
        let s = Settings::load(&d).unwrap();
        assert_eq!(s.video.resolution_scale_percent, 50);
        assert_eq!(s.general.max_parallel_downloads, 8);
        assert!(s.video.vsync);
    }
    #[test]
    fn corrupt_file_is_an_error_not_a_reset() {
        let t = tempfile::tempdir().unwrap();
        let d = Dirs::new(t.path());
        std::fs::create_dir_all(d.config()).unwrap();
        std::fs::write(d.settings_file(), "{not json").unwrap();
        assert!(Settings::load(&d).is_err());
    }
}
