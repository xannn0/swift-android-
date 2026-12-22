use crate::{DeviceInfo, Profile};
use serde::Serialize;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum HeapWarning {
    /// Free memory is below what Minecraft comfortably needs; the game may be killed by Android.
    LowAvailableMemory,
    /// The requested heap leaves too little for Android and the game's native memory.
    OverCommitted,
    /// A 32-bit-style tiny heap was requested.
    TooSmall,
}

#[derive(Clone, Debug, Serialize)]
pub struct HeapPlan {
    pub min_mb: u32,
    pub max_mb: u32,
    /// Largest heap Swift considers safe right now.
    pub recommended_max_mb: u32,
    /// Memory held back for Android, the launcher and the game's native allocations (GL, audio, JNI).
    pub reserved_mb: u32,
    pub warnings: Vec<HeapWarning>,
}

const MIN_HEAP_MB: u64 = 768;

fn profile_cap_mb(p: Profile) -> u64 {
    match p { Profile::LowEnd => 1536, Profile::Balanced => 2560, Profile::HighPerformance => 4096 }
}

/// Reserve for Android + native game memory: never less than 1.25 GB, and 20% of total RAM above that.
fn reserve_mb(total: u64) -> u64 { (total / 5).max(1280) }

fn round_down_128(v: u64) -> u64 { v / 128 * 128 }

/// Pick a heap from the *available* memory (not total), the profile cap and the reserve.
pub fn plan_heap(dev: &DeviceInfo, profile: Profile) -> HeapPlan {
    plan_heap_with(dev, profile, None, None)
}

/// Like [`plan_heap`] but honours user overrides; unsafe overrides are kept but flagged.
pub fn plan_heap_with(dev: &DeviceInfo, profile: Profile, user_max_mb: Option<u32>, user_min_mb: Option<u32>) -> HeapPlan {
    let total = dev.total_ram_mb;
    let reserved = reserve_mb(total);
    let budget = dev.available_ram_mb.saturating_sub(reserved);
    let recommended = round_down_128(budget.min(profile_cap_mb(profile))).max(MIN_HEAP_MB);

    let max = user_max_mb.map(u64::from).unwrap_or(recommended);
    // A small initial heap avoids reserving memory up front; the JVM grows it on demand.
    let min = user_min_mb.map(u64::from).unwrap_or_else(|| (max / 4).clamp(256, 1024)).min(max);

    let mut warnings = vec![];
    if dev.available_ram_mb != 0 && dev.available_ram_mb < reserved + MIN_HEAP_MB { warnings.push(HeapWarning::LowAvailableMemory); }
    if user_max_mb.is_some() && max + reserved > total && total != 0 { warnings.push(HeapWarning::OverCommitted); }
    if max < MIN_HEAP_MB { warnings.push(HeapWarning::TooSmall); }

    HeapPlan { min_mb: min as u32, max_mb: max as u32, recommended_max_mb: recommended as u32, reserved_mb: reserved as u32, warnings }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn dev(total: u64, avail: u64) -> DeviceInfo { DeviceInfo { total_ram_mb: total, available_ram_mb: avail, ..Default::default() } }

    #[test]
    fn never_half_of_ram_blindly() {
        let p = plan_heap(&dev(12_000, 8_000), Profile::HighPerformance);
        assert!(p.max_mb <= 4096 && (p.max_mb as u64) < 12_000 / 2 + 1);
        assert_eq!(p.max_mb % 128, 0);
    }
    #[test]
    fn follows_available_not_total() {
        let roomy = plan_heap(&dev(8_000, 6_000), Profile::HighPerformance);
        let busy = plan_heap(&dev(8_000, 2_500), Profile::HighPerformance);
        assert!(busy.max_mb < roomy.max_mb);
    }
    #[test]
    fn low_memory_warns_and_floors() {
        let p = plan_heap(&dev(3_000, 1_400), Profile::LowEnd);
        assert_eq!(p.max_mb, 768);
        assert!(p.warnings.contains(&HeapWarning::LowAvailableMemory));
    }
    #[test]
    fn overcommit_override_is_flagged_not_blocked() {
        let p = plan_heap_with(&dev(4_000, 2_500), Profile::Balanced, Some(3_800), None);
        assert_eq!(p.max_mb, 3_800);
        assert!(p.warnings.contains(&HeapWarning::OverCommitted));
    }
    #[test]
    fn min_never_exceeds_max() {
        let p = plan_heap_with(&dev(8_000, 6_000), Profile::Balanced, Some(1_024), Some(4_096));
        assert!(p.min_mb <= p.max_mb);
    }
}
