use crate::DeviceInfo;
use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Profile { LowEnd, Balanced, HighPerformance }

impl Profile {
    pub fn label(self) -> &'static str {
        match self { Self::LowEnd => "Low-end", Self::Balanced => "Balanced", Self::HighPerformance => "High performance" }
    }
}

/// Recommend a profile from RAM, core count, clock speed and GPU class.
/// The weakest signal wins: a fast CPU with 3 GB of RAM is still low-end for Minecraft.
pub fn recommend(dev: &DeviceInfo) -> Profile {
    let by_ram = match dev.total_ram_mb {
        0..=3999 => Profile::LowEnd,
        4000..=7499 => Profile::Balanced,
        _ => Profile::HighPerformance,
    };
    let by_cpu = if dev.cpu_cores != 0 && dev.cpu_cores < 6 { Profile::LowEnd }
        else if matches!(dev.max_freq_khz, Some(f) if f < 2_000_000) { Profile::LowEnd }
        else if matches!(dev.max_freq_khz, Some(f) if f < 2_600_000) { Profile::Balanced }
        else { Profile::HighPerformance };
    let by_android = if dev.android_sdk != 0 && dev.android_sdk < 26 { Profile::LowEnd } else { Profile::HighPerformance };
    [by_ram, by_cpu, by_android].into_iter().min_by_key(|p| rank(*p)).unwrap()
}

fn rank(p: Profile) -> u8 { match p { Profile::LowEnd => 0, Profile::Balanced => 1, Profile::HighPerformance => 2 } }

#[cfg(test)]
mod tests {
    use super::*;
    fn dev(ram: u64, cores: u32, khz: Option<u64>) -> DeviceInfo {
        DeviceInfo { abi: "arm64-v8a".into(), android_sdk: 34, cpu_cores: cores, max_freq_khz: khz, total_ram_mb: ram, available_ram_mb: ram / 2, ..Default::default() }
    }
    #[test]
    fn tiers() {
        assert_eq!(recommend(&dev(3000, 8, Some(2_400_000))), Profile::LowEnd);
        assert_eq!(recommend(&dev(6000, 8, Some(2_400_000))), Profile::Balanced);
        assert_eq!(recommend(&dev(12000, 8, Some(3_000_000))), Profile::HighPerformance);
    }
    #[test]
    fn weakest_signal_wins() {
        assert_eq!(recommend(&dev(16000, 4, Some(3_000_000))), Profile::LowEnd);
        assert_eq!(recommend(&dev(16000, 8, Some(1_800_000))), Profile::LowEnd);
        assert_eq!(recommend(&dev(16000, 8, Some(2_300_000))), Profile::Balanced);
    }
    #[test]
    fn unknown_values_do_not_force_low_end() {
        assert_eq!(recommend(&dev(12000, 0, None)), Profile::HighPerformance);
    }
}
