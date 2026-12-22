use serde::Deserialize;
use std::collections::HashMap;

#[derive(Clone, Debug, Deserialize)]
pub struct Rule {
    pub action: Action,
    #[serde(default)]
    pub os: Option<OsRule>,
    #[serde(default)]
    pub features: HashMap<String, bool>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Action { Allow, Disallow }

#[derive(Clone, Debug, Default, Deserialize)]
pub struct OsRule { pub name: Option<String>, pub arch: Option<String>, pub version: Option<String> }

/// The environment rules are evaluated against.
/// Android launchers present the game with a Linux environment (Mojang has no "android" OS value).
#[derive(Clone, Debug)]
pub struct TargetEnv {
    pub os_name: String,
    pub arch: String,
    pub features: HashMap<String, bool>,
}

impl TargetEnv {
    pub fn android_arm64() -> Self {
        Self { os_name: "linux".into(), arch: "arm64".into(), features: HashMap::new() }
    }
}

fn os_matches(os: &OsRule, env: &TargetEnv) -> bool {
    if let Some(n) = &os.name { if n != &env.os_name { return false; } }
    if let Some(a) = &os.arch {
        // Mojang uses "x86" for 32-bit; anything else is compared literally.
        if a != &env.arch { return false; }
    }
    true // `version` (Windows 10 regex) never applies on Linux
}

/// Standard Mojang semantics: no rules = allowed; otherwise the last matching rule wins, default disallow.
pub fn allowed(rules: &[Rule], env: &TargetEnv) -> bool {
    if rules.is_empty() { return true; }
    let mut result = false;
    for r in rules {
        let os_ok = r.os.as_ref().map_or(true, |o| os_matches(o, env));
        let feat_ok = r.features.iter().all(|(k, v)| env.features.get(k).copied().unwrap_or(false) == *v);
        if os_ok && feat_ok { result = r.action == Action::Allow; }
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;
    fn rules(j: &str) -> Vec<Rule> { serde_json::from_str(j).unwrap() }
    #[test]
    fn empty_is_allowed() { assert!(allowed(&[], &TargetEnv::android_arm64())); }
    #[test]
    fn os_specific() {
        let env = TargetEnv::android_arm64();
        assert!(!allowed(&rules(r#"[{"action":"allow","os":{"name":"osx"}}]"#), &env));
        assert!(allowed(&rules(r#"[{"action":"allow","os":{"name":"linux"}}]"#), &env));
    }
    #[test]
    fn allow_then_disallow_osx_pattern() {
        let r = rules(r#"[{"action":"allow"},{"action":"disallow","os":{"name":"linux"}}]"#);
        assert!(!allowed(&r, &TargetEnv::android_arm64()));
    }
    #[test]
    fn arch_rule() {
        let r = rules(r#"[{"action":"allow","os":{"name":"linux","arch":"arm64"}}]"#);
        assert!(allowed(&r, &TargetEnv::android_arm64()));
        let mut x86 = TargetEnv::android_arm64(); x86.arch = "x86".into();
        assert!(!allowed(&r, &x86));
    }
    #[test]
    fn features_default_off() {
        let r = rules(r#"[{"action":"allow","features":{"is_demo_user":true}}]"#);
        assert!(!allowed(&r, &TargetEnv::android_arm64()));
    }
}
