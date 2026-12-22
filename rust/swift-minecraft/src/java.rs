use crate::version::VersionJson;

/// Java major version a Minecraft version needs.
///
/// Mojang's `javaVersion` field is authoritative. Versions older than 1.17 do not carry it
/// and run on Java 8, so that is the fallback. (Do not assume Java 21 for everything.)
pub fn required_major(v: &VersionJson) -> u32 {
    v.java_version.as_ref().map_or(8, |j| j.major_version)
}

/// Whether an installed runtime can run a version: same major, or a newer one for 8 -> never.
/// Minecraft <= 1.16 breaks on Java 9+ (legacy class loader assumptions), so older versions need an exact match.
pub fn runtime_compatible(required: u32, installed: u32) -> bool {
    if required <= 8 { installed == 8 } else { installed >= required }
}

/// Pick the best installed runtime: exact match first, otherwise the smallest compatible newer one.
pub fn choose_runtime(required: u32, installed: &[u32]) -> Option<u32> {
    let mut ok: Vec<u32> = installed.iter().copied().filter(|i| runtime_compatible(required, *i)).collect();
    ok.sort_unstable();
    ok.into_iter().next()
}

#[cfg(test)]
mod tests {
    use super::*;
    fn v(java: Option<u32>) -> VersionJson {
        let j = match java { Some(m) => format!(r#","javaVersion":{{"component":"x","majorVersion":{m}}}"#), None => String::new() };
        VersionJson::parse(&format!(r#"{{"id":"t","mainClass":"net.minecraft.client.main.Main"{j}}}"#)).unwrap()
    }
    #[test]
    fn follows_version_json_and_defaults_to_8() {
        assert_eq!(required_major(&v(None)), 8);
        assert_eq!(required_major(&v(Some(17))), 17);
        assert_eq!(required_major(&v(Some(21))), 21);
    }
    #[test]
    fn selection() {
        assert_eq!(choose_runtime(8, &[8, 17, 21]), Some(8));
        assert_eq!(choose_runtime(8, &[17, 21]), None); // never run 1.16- on Java 17+
        assert_eq!(choose_runtime(17, &[8, 21]), Some(21));
        assert_eq!(choose_runtime(21, &[8, 17]), None);
        assert_eq!(choose_runtime(17, &[17, 21]), Some(17));
    }
}
