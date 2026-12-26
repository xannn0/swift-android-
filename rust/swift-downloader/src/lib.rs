//! Resumable, verifying downloader.
//!
//! * downloads to `<dest>.part` and renames only after the checksum passes
//! * resumes with HTTP `Range` when the server supports it, restarts cleanly when it does not
//! * retries transient failures with exponential backoff
//! * cooperative cancellation and progress callbacks (bytes, total, speed)
mod checksum;
mod fetch;

pub use checksum::Checksum;
pub use fetch::{download, last_note, Options, Progress};
