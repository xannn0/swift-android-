//! Minecraft metadata: version manifest, per-version JSON, library rules,
//! Java runtime selection and the file list a launch needs.
pub mod assets;
pub mod java;
pub mod launch;
pub mod manifest;
pub mod plan;
pub mod rules;
pub mod version;

pub use manifest::{VersionKind, VersionManifest};
pub use version::VersionJson;
