use std::path::{Path, PathBuf};

/// Directory layout under the app's private storage root (or a user-chosen game directory).
///
/// ```text
/// <root>/
///   config/settings.json
///   runtimes/<name>/        installed Java runtimes
///   logs/
///   game/                   shared assets, libraries, versions (game directory)
///   instances/<id>/         isolated per-instance saves, mods, resourcepacks
/// ```
#[derive(Clone, Debug)]
pub struct Dirs { root: PathBuf }

impl Dirs {
    pub fn new(root: impl Into<PathBuf>) -> Self { Self { root: root.into() } }
    pub fn root(&self) -> &Path { &self.root }
    pub fn config(&self) -> PathBuf { self.root.join("config") }
    pub fn settings_file(&self) -> PathBuf { self.config().join("settings.json") }
    pub fn runtimes(&self) -> PathBuf { self.root.join("runtimes") }
    pub fn logs(&self) -> PathBuf { self.root.join("logs") }
    pub fn game(&self) -> PathBuf { self.root.join("game") }
    pub fn versions(&self) -> PathBuf { self.game().join("versions") }
    pub fn libraries(&self) -> PathBuf { self.game().join("libraries") }
    pub fn assets(&self) -> PathBuf { self.game().join("assets") }

    /// Instance ids become directory names, so only a conservative set is accepted.
    pub fn instance(&self, id: &str) -> crate::Result<PathBuf> {
        let ok = !id.is_empty()
            && id.len() <= 64
            && id != "." && id != ".."
            && id.chars().all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.'));
        if !ok { return Err(crate::Error::Other(format!("invalid instance id: {id:?}"))); }
        Ok(self.root.join("instances").join(id))
    }

    pub fn create_all(&self) -> crate::Result<()> {
        for d in [self.config(), self.runtimes(), self.logs(), self.versions(), self.libraries(), self.assets()] {
            std::fs::create_dir_all(&d).map_err(|e| crate::Error::io(&d, e))?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rejects_path_traversal_ids() {
        let d = Dirs::new("/data");
        for bad in ["", "..", ".", "a/b", "a\\b", "../x", "a b", &"x".repeat(65)] {
            assert!(d.instance(bad).is_err(), "{bad:?} should be rejected");
        }
        assert!(d.instance("1.21.4-fabric_a").is_ok());
    }
    #[test]
    fn create_all_makes_tree() {
        let t = tempfile::tempdir().unwrap();
        let d = Dirs::new(t.path());
        d.create_all().unwrap();
        assert!(d.assets().is_dir() && d.runtimes().is_dir());
    }
}
