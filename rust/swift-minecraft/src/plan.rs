use crate::rules::TargetEnv;
use crate::version::VersionJson;
use std::path::{Component, Path, PathBuf};
use swift_core::{Error, Result};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PlannedFile {
    pub url: String,
    pub sha1: Option<String>,
    pub size: Option<u64>,
    /// Path relative to the game directory (`libraries/...`, `versions/...`).
    pub rel_path: PathBuf,
}

/// Reject absolute paths and `..` so a hostile manifest cannot write outside the game directory.
pub fn safe_rel(p: &str) -> Result<PathBuf> {
    let path = Path::new(p);
    if path.is_absolute() || path.components().any(|c| matches!(c, Component::ParentDir | Component::Prefix(_) | Component::RootDir)) {
        return Err(Error::Parse(format!("unsafe path in metadata: {p:?}")));
    }
    Ok(path.to_path_buf())
}

/// Files to download for one version: client jar + applicable libraries.
/// LWJGL libraries are returned separately because Android supplies its own builds.
pub struct DownloadPlan { pub files: Vec<PlannedFile>, pub lwjgl_skipped: Vec<String> }

pub fn plan(v: &VersionJson, env: &TargetEnv) -> Result<DownloadPlan> {
    let mut files = vec![];
    let mut lwjgl_skipped = vec![];
    if let Some(c) = v.downloads.get("client") {
        files.push(PlannedFile { url: c.url.clone(), sha1: c.sha1.clone(), size: c.size, rel_path: PathBuf::from(format!("versions/{0}/{0}.jar", safe_id(&v.id)?)) });
    }
    for lib in v.active_libraries(env) {
        if lib.is_lwjgl() { lwjgl_skipped.push(lib.name.clone()); continue; }
        let Some(art) = lib.downloads.as_ref().and_then(|d| d.artifact.as_ref()) else { continue };
        let Some(path) = &art.path else { continue };
        files.push(PlannedFile { url: art.url.clone(), sha1: art.sha1.clone(), size: art.size, rel_path: Path::new("libraries").join(safe_rel(path)?) });
    }
    Ok(DownloadPlan { files, lwjgl_skipped })
}

pub fn safe_id(id: &str) -> Result<&str> {
    if id.is_empty() || id.contains(['/', '\\']) || id == ".." || id == "." { return Err(Error::Parse(format!("unsafe version id: {id:?}"))); }
    Ok(id)
}

#[cfg(test)]
mod tests {
    use super::*;
    const V: &str = r#"{"id":"1.21.4","mainClass":"m","downloads":{"client":{"url":"https://x/client.jar","sha1":"c1","size":100}},
      "javaVersion":{"component":"java-runtime-delta","majorVersion":21},
      "libraries":[
        {"name":"com.google.guava:guava:32.1.2","downloads":{"artifact":{"path":"com/google/guava/guava/32.1.2/guava-32.1.2.jar","url":"https://x/g.jar","sha1":"g1","size":5}}},
        {"name":"org.lwjgl:lwjgl:3.3.3","downloads":{"artifact":{"path":"org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3.jar","url":"https://x/l.jar","sha1":"l1","size":5}}},
        {"name":"net.mac:only:1","rules":[{"action":"allow","os":{"name":"osx"}}],"downloads":{"artifact":{"path":"a/b.jar","url":"https://x/m.jar"}}},
        {"name":"evil:lib:1","downloads":{"artifact":{"path":"../../etc/passwd","url":"https://x/e.jar"}}}]}"#;
    #[test]
    fn rejects_traversal() {
        let v = VersionJson::parse(V).unwrap();
        assert!(plan(&v, &TargetEnv::android_arm64()).is_err());
    }
    #[test]
    fn plans_client_and_libraries_skipping_lwjgl_and_foreign_os() {
        let clean = V.replace(r#",
        {"name":"evil:lib:1","downloads":{"artifact":{"path":"../../etc/passwd","url":"https://x/e.jar"}}}"#, "");
        let v = VersionJson::parse(&clean).unwrap();
        let p = plan(&v, &TargetEnv::android_arm64()).unwrap();
        let paths: Vec<_> = p.files.iter().map(|f| f.rel_path.to_string_lossy().into_owned()).collect();
        assert_eq!(paths, ["versions/1.21.4/1.21.4.jar", "libraries/com/google/guava/guava/32.1.2/guava-32.1.2.jar"]);
        assert_eq!(p.lwjgl_skipped, ["org.lwjgl:lwjgl:3.3.3"]);
    }
    #[test]
    fn safe_rel_cases() {
        assert!(safe_rel("a/b.jar").is_ok());
        assert!(safe_rel("/abs").is_err());
        assert!(safe_rel("a/../../b").is_err());
    }

    // Shaped like Mojang's real 1.8.9 file: old-style natives, OS rules, a classifiers-only library, a jar on launcher.mojang.com.
    const OLD: &str = r#"{"id":"1.8.9","assets":"1.8","type":"release","minimumLauncherVersion":14,
      "minecraftArguments":"--username ${auth_player_name} --version ${version_name}","mainClass":"net.minecraft.client.main.Main",
      "assetIndex":{"id":"1.8","sha1":"aa","size":1,"totalSize":2,"url":"https://launchermeta.mojang.com/v1/packages/aa/1.8.json"},
      "downloads":{"client":{"sha1":"c1","size":8000000,"url":"https://launcher.mojang.com/v1/objects/c1/client.jar"},
                   "server":{"sha1":"s1","size":9000000,"url":"https://launcher.mojang.com/v1/objects/s1/server.jar"}},
      "libraries":[
        {"name":"com.mojang:netty:1.8.8","downloads":{"artifact":{"path":"com/mojang/netty/1.8.8/netty-1.8.8.jar","sha1":"n1","size":10,"url":"https://libraries.minecraft.net/com/mojang/netty/1.8.8/netty-1.8.8.jar"}}},
        {"name":"org.lwjgl.lwjgl:lwjgl-platform:2.9.4-nightly-20150209",
         "downloads":{"classifiers":{"natives-linux":{"path":"p/linux.jar","sha1":"x","size":1,"url":"https://libraries.minecraft.net/p/linux.jar"}}},
         "extract":{"exclude":["META-INF/"]},"natives":{"linux":"natives-linux","osx":"natives-osx"},
         "rules":[{"action":"allow"},{"action":"disallow","os":{"name":"osx"}}]},
        {"name":"net.java.jinput:jinput-platform:2.0.5","natives":{"linux":"natives-linux"},
         "downloads":{"classifiers":{"natives-linux":{"path":"q/linux.jar","sha1":"y","size":1,"url":"https://libraries.minecraft.net/q/linux.jar"}}}},
        {"name":"oshi-project:oshi-core:1.1","rules":[{"action":"allow","os":{"name":"windows"}}],
         "downloads":{"artifact":{"path":"o/oshi.jar","sha1":"o1","size":1,"url":"https://libraries.minecraft.net/o/oshi.jar"}}}]}"#;
    #[test]
    fn real_1_8_9_shape_parses_and_plans() {
        let v = VersionJson::parse(OLD).unwrap();
        assert!(v.java_version.is_none(), "old versions have no javaVersion: that means Java 8");
        let p = plan(&v, &TargetEnv::android_arm64()).unwrap();
        let paths: Vec<_> = p.files.iter().map(|f| f.rel_path.to_string_lossy().into_owned()).collect();
        // client + netty. The LWJGL2 platform lib is skipped (Android supplies its own), the windows-only lib is filtered by rules,
        // and the classifiers-only natives have no plain artifact so they are not planned.
        assert_eq!(paths, ["versions/1.8.9/1.8.9.jar", "libraries/com/mojang/netty/1.8.8/netty-1.8.8.jar"]);
        assert_eq!(p.lwjgl_skipped, ["org.lwjgl.lwjgl:lwjgl-platform:2.9.4-nightly-20150209"]);
        assert_eq!(p.files[0].url, "https://launcher.mojang.com/v1/objects/c1/client.jar");
    }
}
