use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct GpuInfo {
    pub vendor: Option<String>,
    /// e.g. "Adreno (TM) 730", "Mali-G78"
    pub renderer: Option<String>,
    /// e.g. "OpenGL ES 3.2 ..." as reported by GL_VERSION
    pub gles_version: Option<String>,
    pub vulkan: bool,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct DeviceInfo {
    pub model: Option<String>,
    pub soc: Option<String>,
    pub abi: String,
    pub android_sdk: u32,
    pub cpu_cores: u32,
    /// Highest per-core max frequency in kHz, when readable.
    pub max_freq_khz: Option<u64>,
    pub total_ram_mb: u64,
    pub available_ram_mb: u64,
    pub gpu: GpuInfo,
}

impl DeviceInfo {
    pub fn is_arm64(&self) -> bool { self.abi == "arm64-v8a" }
}

/// Parse `/proc/meminfo`. Returns `(total_mb, available_mb)`.
/// Falls back to MemFree+Cached when `MemAvailable` is missing (very old kernels).
pub fn parse_meminfo(text: &str) -> Option<(u64, u64)> {
    let field = |name: &str| -> Option<u64> {
        text.lines().find_map(|l| {
            let rest = l.strip_prefix(name)?.strip_prefix(':')?;
            rest.trim().strip_suffix("kB")?.trim().parse::<u64>().ok()
        })
    };
    let total = field("MemTotal")?;
    let avail = field("MemAvailable").or_else(|| Some(field("MemFree")? + field("Cached").unwrap_or(0)))?;
    Some((total / 1024, avail.min(total) / 1024))
}

/// Count `processor : N` entries in `/proc/cpuinfo`.
pub fn parse_cpu_count(cpuinfo: &str) -> u32 {
    cpuinfo.lines().filter(|l| l.starts_with("processor") && l.contains(':')).count() as u32
}

/// Parse sysfs `cpuinfo_max_freq` values (one per core, kHz) and return the maximum.
pub fn max_freq_khz<'a>(values: impl IntoIterator<Item = &'a str>) -> Option<u64> {
    values.into_iter().filter_map(|v| v.trim().parse::<u64>().ok()).max()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn meminfo() {
        let s = "MemTotal:        7864320 kB\nMemFree:          200000 kB\nMemAvailable:    3145728 kB\nCached: 1 kB\n";
        assert_eq!(parse_meminfo(s), Some((7680, 3072)));
    }
    #[test]
    fn meminfo_fallback_and_garbage() {
        let s = "MemTotal: 2097152 kB\nMemFree: 524288 kB\nCached: 524288 kB\n";
        assert_eq!(parse_meminfo(s), Some((2048, 1024)));
        assert_eq!(parse_meminfo("nonsense"), None);
    }
    #[test]
    fn cpus_and_freq() {
        assert_eq!(parse_cpu_count("processor\t: 0\nBogoMIPS: 1\nprocessor\t: 1\n"), 2);
        assert_eq!(max_freq_khz(["1800000\n", "2800000", "x"]), Some(2_800_000));
        assert_eq!(max_freq_khz([]), None);
    }
}
