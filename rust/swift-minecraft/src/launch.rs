//! Turns a version's JSON into the command line that starts the game: JVM arguments, classpath,
//! main class and game arguments, with every `${placeholder}` filled in.
//! Nothing is guessed: an unknown placeholder is an error, not a silently broken launch.
use crate::rules::{allowed, TargetEnv};
use crate::version::{Arg, VersionJson};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use swift_core::{Error, Result};

pub struct LaunchInput<'a> {
    pub game_dir: &'a Path,         // <files>/game : holds versions/, libraries/, assets/
    pub instance_dir: &'a Path,     // where saves, options.txt and mods live
    pub natives_dir: &'a Path,
    pub username: &'a str,
    pub uuid: &'a str,
    pub access_token: &'a str,
    pub user_type: &'a str,
    pub width: u32,
    pub height: u32,
    pub launcher_version: &'a str,
    /// Jars that replace Mojang's desktop LWJGL (Android builds). Placed first on the classpath.
    pub extra_classpath: &'a [PathBuf],
}

#[derive(Debug, PartialEq, Eq)]
pub struct LaunchCommand {
    pub jvm_args: Vec<String>,
    pub main_class: String,
    pub game_args: Vec<String>,
    pub classpath: Vec<PathBuf>,
}

impl LaunchCommand {
    /// Everything after `java`, in order: JVM args, main class, game args.
    pub fn args(&self) -> Vec<String> {
        let mut a = self.jvm_args.clone();
        a.push(self.main_class.clone());
        a.extend(self.game_args.iter().cloned());
        a
    }
}

fn expand(arg: &str, vars: &HashMap<&str, String>) -> Result<String> {
    let mut out = String::new();
    let mut rest = arg;
    while let Some(i) = rest.find("${") {
        out.push_str(&rest[..i]);
        let after = &rest[i + 2..];
        let end = after.find('}').ok_or_else(|| Error::Parse(format!("unterminated placeholder in {arg:?}")))?;
        let name = &after[..end];
        out.push_str(vars.get(name).ok_or_else(|| Error::Parse(format!("unknown launch placeholder ${{{name}}}")))?);
        rest = &after[end + 1..];
    }
    out.push_str(rest);
    Ok(out)
}

fn flatten(args: &[Arg], env: &TargetEnv) -> Vec<String> {
    let mut out = vec![];
    for a in args {
        match a {
            Arg::Plain(s) => out.push(s.clone()),
            Arg::Conditional { rules, value } => if allowed(rules, env) { out.extend(value.to_vec()) },
        }
    }
    out
}

pub fn classpath(v: &VersionJson, env: &TargetEnv, game_dir: &Path, extra: &[PathBuf]) -> Result<Vec<PathBuf>> {
    let mut cp: Vec<PathBuf> = extra.to_vec();
    for lib in v.active_libraries(env) {
        if lib.is_lwjgl() { continue; }
        let Some(path) = lib.downloads.as_ref().and_then(|d| d.artifact.as_ref()).and_then(|a| a.path.as_ref()) else { continue };
        let p = game_dir.join("libraries").join(crate::plan::safe_rel(path)?);
        if !cp.contains(&p) { cp.push(p); }
    }
    cp.push(game_dir.join("versions").join(crate::plan::safe_id(&v.id)?).join(format!("{}.jar", v.id)));
    Ok(cp)
}

pub fn build(v: &VersionJson, input: &LaunchInput) -> Result<LaunchCommand> {
    if v.inherits_from.is_some() { return Err(Error::Parse("versions that inherit from another version are not supported yet".into())); }
    let mut env = TargetEnv::android_arm64();
    env.features.insert("has_custom_resolution".into(), true);
    let cp = classpath(v, &env, input.game_dir, input.extra_classpath)?;
    let cp_str = cp.iter().map(|p| p.to_string_lossy().into_owned()).collect::<Vec<_>>().join(":");
    let asset_id = v.asset_index.as_ref().map(|a| a.id.clone()).or_else(|| v.assets.clone()).unwrap_or_else(|| "legacy".into());

    let vars: HashMap<&str, String> = HashMap::from([
        ("auth_player_name", input.username.to_string()),
        ("auth_uuid", input.uuid.to_string()),
        ("auth_access_token", input.access_token.to_string()),
        ("auth_session", input.access_token.to_string()),
        ("user_type", input.user_type.to_string()),
        ("user_properties", "{}".into()),
        ("clientid", "swift-android".into()),
        ("auth_xuid", "0".into()),
        ("version_name", v.id.clone()),
        ("version_type", v.kind.clone().unwrap_or_else(|| "release".into())),
        ("game_directory", input.instance_dir.to_string_lossy().into_owned()),
        ("assets_root", input.game_dir.join("assets").to_string_lossy().into_owned()),
        ("assets_index_name", asset_id),
        ("natives_directory", input.natives_dir.to_string_lossy().into_owned()),
        ("launcher_name", "Swift".into()),
        ("launcher_version", input.launcher_version.to_string()),
        ("classpath", cp_str),
        ("resolution_width", input.width.to_string()),
        ("resolution_height", input.height.to_string()),
    ]);

    let (jvm, game) = match (&v.arguments, &v.minecraft_arguments) {
        (Some(a), _) => (flatten(&a.jvm, &env), flatten(&a.game, &env)),
        (None, Some(legacy)) => (
            vec!["-Djava.library.path=${natives_directory}".to_string(), "-cp".into(), "${classpath}".into()],
            legacy.split_whitespace().map(String::from).collect(),
        ),
        (None, None) => return Err(Error::Parse("version has no launch arguments".into())),
    };
    let mut game_args: Vec<String> = game.iter().map(|a| expand(a, &vars)).collect::<Result<_>>()?;
    if v.arguments.is_none() {
        // Old versions have no resolution rule; pass the size the way they expect it.
        game_args.extend(["--width".into(), input.width.to_string(), "--height".into(), input.height.to_string()]);
    }
    Ok(LaunchCommand {
        jvm_args: jvm.iter().map(|a| expand(a, &vars)).collect::<Result<_>>()?,
        main_class: v.main_class.clone(),
        game_args,
        classpath: cp,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    fn input<'a>(g: &'a Path, extra: &'a [PathBuf]) -> LaunchInput<'a> {
        LaunchInput { game_dir: g, instance_dir: g, natives_dir: Path::new("/n"), username: "Steve", uuid: "u-1", access_token: "0", user_type: "legacy",
                      width: 1280, height: 720, launcher_version: "0.3", extra_classpath: extra }
    }
    const MODERN: &str = r#"{"id":"1.21.4","type":"release","mainClass":"net.minecraft.client.main.Main",
      "assetIndex":{"id":"19","url":"u"},"downloads":{"client":{"url":"c","sha1":"a","size":1}},
      "libraries":[{"name":"a:b:1","downloads":{"artifact":{"path":"a/b/1/b-1.jar","url":"u"}}},
                   {"name":"org.lwjgl:lwjgl:3.3.3","downloads":{"artifact":{"path":"org/lwjgl/l.jar","url":"u"}}},
                   {"name":"w:w:1","rules":[{"action":"allow","os":{"name":"windows"}}],"downloads":{"artifact":{"path":"w/w.jar","url":"u"}}}],
      "arguments":{"game":["--username","${auth_player_name}","--version","${version_name}",
                           {"rules":[{"action":"allow","features":{"is_demo_user":true}}],"value":"--demo"},
                           {"rules":[{"action":"allow","features":{"has_custom_resolution":true}}],"value":["--width","${resolution_width}","--height","${resolution_height}"]}],
                   "jvm":[{"rules":[{"action":"allow","os":{"name":"osx"}}],"value":["-XstartOnFirstThread"]},
                          "-Djava.library.path=${natives_directory}","-cp","${classpath}"]}}"#;
    const LEGACY: &str = r#"{"id":"1.8.9","type":"release","mainClass":"net.minecraft.client.main.Main","assets":"1.8",
      "libraries":[{"name":"a:b:1","downloads":{"artifact":{"path":"a/b/1/b-1.jar","url":"u"}}}],
      "minecraftArguments":"--username ${auth_player_name} --version ${version_name} --gameDir ${game_directory} --assetsDir ${assets_root} --assetIndex ${assets_index_name} --uuid ${auth_uuid} --accessToken ${auth_access_token} --userProperties ${user_properties} --userType ${user_type}"}"#;

    #[test]
    fn modern_version_gets_rules_applied_and_placeholders_filled() {
        let v = VersionJson::parse(MODERN).unwrap();
        let g = PathBuf::from("/g");
        let extra = [PathBuf::from("/lw/lwjgl.jar")];
        let c = build(&v, &input(&g, &extra)).unwrap();
        assert_eq!(c.game_args, ["--username", "Steve", "--version", "1.21.4", "--width", "1280", "--height", "720"]);
        assert!(!c.jvm_args.contains(&"-XstartOnFirstThread".to_string()));
        assert_eq!(c.jvm_args[0], "-Djava.library.path=/n");
        // Android LWJGL first, Mojang's LWJGL and the windows-only library left out, client jar last.
        assert_eq!(c.jvm_args[2], "/lw/lwjgl.jar:/g/libraries/a/b/1/b-1.jar:/g/versions/1.21.4/1.21.4.jar");
        assert_eq!(c.args().iter().position(|a| a == "net.minecraft.client.main.Main").unwrap(), c.jvm_args.len());
    }
    #[test]
    fn legacy_version_gets_default_jvm_args_and_a_size() {
        let v = VersionJson::parse(LEGACY).unwrap();
        let g = PathBuf::from("/g");
        let c = build(&v, &input(&g, &[])).unwrap();
        assert_eq!(c.jvm_args, ["-Djava.library.path=/n", "-cp", "/g/libraries/a/b/1/b-1.jar:/g/versions/1.8.9/1.8.9.jar"]);
        assert!(c.game_args.windows(2).any(|w| w == ["--assetIndex", "1.8"]));
        assert!(c.game_args.windows(2).any(|w| w == ["--assetsDir", "/g/assets"]));
        assert_eq!(&c.game_args[c.game_args.len() - 4..], ["--width", "1280", "--height", "720"]);
    }
    #[test]
    fn unknown_placeholder_is_an_error() {
        let j = LEGACY.replace("--userType ${user_type}", "--x ${nope}");
        let v = VersionJson::parse(&j).unwrap();
        let g = PathBuf::from("/g");
        assert!(build(&v, &input(&g, &[])).unwrap_err().to_string().contains("nope"));
    }
    #[test]
    fn inherited_versions_are_refused() {
        let v = VersionJson::parse(&LEGACY.replace("\"type\"", "\"inheritsFrom\":\"1.8.9\",\"type\"")).unwrap();
        let g = PathBuf::from("/g");
        assert!(build(&v, &input(&g, &[])).is_err());
    }
}
