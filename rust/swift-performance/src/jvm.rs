use crate::{HeapPlan, Profile};
use std::collections::HashSet;

/// What the selected Java runtime is known to support.
#[derive(Clone, Debug, Default)]
pub struct RuntimeCaps {
    pub java_major: u32,
    /// Flag names the runtime accepts (from probing `-XX:+PrintFlagsFinal` on the real runtime).
    /// `None` = not probed yet, so only the unconditional baseline is emitted.
    pub supported_flags: Option<HashSet<String>>,
}

#[derive(Clone, Debug, Default)]
pub struct JvmPlan { pub args: Vec<String>, pub dropped: Vec<String> }

/// Flag name of an `-XX:` argument: `-XX:+UseG1GC` -> `UseG1GC`, `-XX:MaxGCPauseMillis=50` -> `MaxGCPauseMillis`.
fn flag_name(arg: &str) -> Option<&str> {
    let rest = arg.strip_prefix("-XX:")?;
    let rest = rest.strip_prefix(['+', '-']).unwrap_or(rest);
    Some(rest.split('=').next().unwrap_or(rest))
}

/// Candidate flags per profile. These are *requests*: each is kept only if the runtime supports it.
fn candidates(profile: Profile, java_major: u32) -> Vec<&'static str> {
    // Parallel reference processing is a safe pause reducer; the rest tune G1 pause goals.
    let mut v = vec!["-XX:+UseG1GC", "-XX:+ParallelRefProcEnabled", "-XX:+DisableExplicitGC"];
    match profile {
        Profile::LowEnd => v.extend(["-XX:MaxGCPauseMillis=100", "-XX:G1HeapRegionSize=4M"]),
        Profile::Balanced => v.extend(["-XX:MaxGCPauseMillis=60", "-XX:G1HeapRegionSize=8M"]),
        Profile::HighPerformance => v.extend(["-XX:MaxGCPauseMillis=40", "-XX:G1HeapRegionSize=16M"]),
    }
    // ZGC / Shenandoah are intentionally never emitted: not validated on Android runtimes.
    let _ = java_major;
    v
}

/// Build the argument list. Heap flags are always emitted; tuning flags only when verified.
pub fn build(profile: Profile, heap: &HeapPlan, caps: &RuntimeCaps) -> JvmPlan {
    let mut plan = JvmPlan { args: vec![format!("-Xms{}M", heap.min_mb), format!("-Xmx{}M", heap.max_mb)], dropped: vec![] };
    for arg in candidates(profile, caps.java_major) {
        let supported = match (&caps.supported_flags, flag_name(arg)) {
            (Some(set), Some(name)) => set.contains(name),
            _ => false, // not probed => do not guess
        };
        if supported { plan.args.push(arg.to_string()) } else { plan.dropped.push(arg.to_string()) }
    }
    plan
}

#[cfg(test)]
mod tests {
    use super::*;
    fn heap() -> HeapPlan { HeapPlan { min_mb: 512, max_mb: 2048, recommended_max_mb: 2048, reserved_mb: 1280, warnings: vec![] } }
    #[test]
    fn unprobed_runtime_gets_only_heap_flags() {
        let p = build(Profile::Balanced, &heap(), &RuntimeCaps { java_major: 17, supported_flags: None });
        assert_eq!(p.args, vec!["-Xms512M", "-Xmx2048M"]);
        assert!(!p.dropped.is_empty());
    }
    #[test]
    fn only_supported_flags_are_kept() {
        let caps = RuntimeCaps { java_major: 8, supported_flags: Some(["UseG1GC", "MaxGCPauseMillis"].iter().map(|s| s.to_string()).collect()) };
        let p = build(Profile::HighPerformance, &heap(), &caps);
        assert!(p.args.contains(&"-XX:+UseG1GC".to_string()));
        assert!(p.args.contains(&"-XX:MaxGCPauseMillis=40".to_string()));
        assert!(!p.args.iter().any(|a| a.contains("G1HeapRegionSize")));
        assert!(p.dropped.iter().any(|a| a.contains("G1HeapRegionSize")));
    }
    #[test]
    fn flag_names() {
        assert_eq!(flag_name("-XX:+UseG1GC"), Some("UseG1GC"));
        assert_eq!(flag_name("-XX:MaxGCPauseMillis=50"), Some("MaxGCPauseMillis"));
        assert_eq!(flag_name("-Xmx1G"), None);
    }
}
