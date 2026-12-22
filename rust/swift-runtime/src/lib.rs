//! Java runtime management: a pinned catalog, safe archive installation,
//! discovery of installed runtimes and JVM flag probing.
//!
//! Runtimes are native code, so nothing is installed unless the catalog pins its SHA-256.
//! The catalog is data: choosing *where* runtimes come from is a project decision, not code.
pub mod catalog;
pub mod discover;
pub mod flags;
pub mod install;

pub use catalog::{Catalog, Part, RuntimeEntry};
pub use discover::{discover, InstalledRuntime};
