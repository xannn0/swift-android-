//! Shared types for Swift Android: errors, directory layout and persistent settings.
pub mod dirs;
pub mod error;
pub mod settings;
pub mod update;

pub use dirs::Dirs;
pub use error::{Error, Result};

pub const APP_NAME: &str = "Swift Android";
pub const PACKAGE: &str = "dev.swift.android";
