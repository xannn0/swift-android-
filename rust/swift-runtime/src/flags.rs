use std::collections::HashSet;

/// Parse the output of `java -XX:+PrintFlagsFinal -version` into the set of flag names.
///
/// Lines look like `     bool UseG1GC     = true     {product} {default}`; the flag name is the
/// token after the type. Header and non-flag lines are skipped. This feeds
/// `swift_performance::RuntimeCaps::supported_flags`.
pub fn parse_print_flags_final(output: &str) -> HashSet<String> {
    const TYPES: &[&str] = &["bool", "int", "uint", "intx", "uintx", "uint64_t", "size_t", "double", "ccstr", "ccstrlist"];
    output.lines().filter_map(|l| {
        let mut it = l.split_whitespace();
        let ty = it.next()?;
        if !TYPES.contains(&ty) { return None; }
        let name = it.next()?;
        // second-to-... the line must contain '=' to be a flag row
        l.contains('=').then(|| name.to_string())
    }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    const SAMPLE: &str = "[Global flags]\n     intx ActiveProcessorCount                     = -1                                  {product} {default}\n     bool UseG1GC                                  = true                                {product} {ergonomic}\n    uintx MaxGCPauseMillis                         = 200                                 {product} {default}\n   size_t G1HeapRegionSize                         = 1048576                             {product} {ergonomic}\n    ccstr  CompileCommandFile                      = (null)                             {product} {default}\nopenjdk version \"17.0.2\"\n";
    #[test]
    fn extracts_names() {
        let f = parse_print_flags_final(SAMPLE);
        for n in ["ActiveProcessorCount", "UseG1GC", "MaxGCPauseMillis", "G1HeapRegionSize", "CompileCommandFile"] { assert!(f.contains(n), "{n}"); }
        assert_eq!(f.len(), 5);
    }
    #[test]
    fn ignores_noise() { assert!(parse_print_flags_final("openjdk version \"17\"\nError: no\n").is_empty()); }
}
