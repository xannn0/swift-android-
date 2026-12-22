//! Hardware-aware performance engine: device model, profile recommendation,
//! heap planning and JVM argument selection.
//!
//! Numbers in `memory` and `profile` are conservative starting heuristics. They are
//! calibrated against real devices in the final testing phase; they are not benchmarks.
pub mod device;
pub mod jvm;
pub mod memory;
pub mod profile;

pub use device::{DeviceInfo, GpuInfo};
pub use jvm::{JvmPlan, RuntimeCaps};
pub use memory::{HeapPlan, HeapWarning};
pub use profile::Profile;

use serde::Serialize;

/// Everything the performance dashboard shows, computed in one call.
#[derive(Clone, Debug, Serialize)]
pub struct Report {
    pub profile: Profile,
    pub recommended_profile: Profile,
    pub heap: HeapPlan,
    pub jvm_args: Vec<String>,
    pub dropped_jvm_args: Vec<String>,
}

/// `manual_profile = None` means "use the recommendation".
pub fn build_report(dev: &DeviceInfo, manual_profile: Option<Profile>, java: &RuntimeCaps) -> Report {
    build_report_with(dev, manual_profile, java, None, None)
}

/// Like [`build_report`] with optional user heap overrides (unsafe overrides are kept but flagged).
pub fn build_report_with(dev: &DeviceInfo, manual_profile: Option<Profile>, java: &RuntimeCaps, user_max_mb: Option<u32>, user_min_mb: Option<u32>) -> Report {
    let recommended = profile::recommend(dev);
    let profile = manual_profile.unwrap_or(recommended);
    let heap = memory::plan_heap_with(dev, profile, user_max_mb, user_min_mb);
    let jvm = jvm::build(profile, &heap, java);
    Report { profile, recommended_profile: recommended, heap, jvm_args: jvm.args, dropped_jvm_args: jvm.dropped }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn report_end_to_end() {
        let dev = DeviceInfo { abi: "arm64-v8a".into(), android_sdk: 34, cpu_cores: 8, max_freq_khz: Some(3_000_000), total_ram_mb: 12_000, available_ram_mb: 7_000, ..Default::default() };
        let r = build_report(&dev, None, &RuntimeCaps { java_major: 21, supported_flags: None });
        assert_eq!(r.profile, Profile::HighPerformance);
        assert_eq!(r.profile, r.recommended_profile);
        let manual = build_report(&dev, Some(Profile::LowEnd), &RuntimeCaps::default());
        assert_eq!(manual.profile, Profile::LowEnd);
        assert!(manual.heap.max_mb <= 1536);
    }

    #[test]
    fn user_heap_override_flows_through() {
        let dev = DeviceInfo { total_ram_mb: 4_000, available_ram_mb: 2_500, ..Default::default() };
        let r = build_report_with(&dev, Some(Profile::Balanced), &RuntimeCaps::default(), Some(3_800), None);
        assert_eq!(r.heap.max_mb, 3_800);
        assert!(r.jvm_args.contains(&"-Xmx3800M".to_string()));
        assert!(!r.heap.warnings.is_empty());
    }
}
