# Roadmap

Written from the wishlist for the next releases. Order matters: most items need the ones above them.
Nothing below is built unless the README status table says so.

1. **Version install and profiles.** Tapping a version in Download > Game fetches the version file, libraries and assets. Each profile (instance) has its own game version, loader, Java runtime, settings and folders. Everything below hangs off profiles.
2. **Launch engine.** Start the JVM in-process, with a renderer and input. Until this works there is nothing to tune or play.
3. **Microsoft sign-in.** Needs a registered Azure app (a client ID the project owner creates). Tokens go in Android's encrypted storage.
4. **Content per profile.** Mods, modpacks, resource packs and shader packs from Modrinth (no key needed) and CurseForge (needs an API key from the owner). An "Installed mods" section per profile.
5. **Play modes and performance.** Low-end, Balanced and High profiles that choose heap size, JVM flags, renderer and resolution scale. Choices are measured on real phones (the Redmi Note 14 Pro+ first), not guessed. JVM flags are only used if the runtime supports them. We compare Java 17, 21 and 25 and the available garbage collectors on-device, and publish no FPS promises.
6. **Interface work, ongoing.** Animations, settings layout and button placement. Done alongside each step, so each new screen is built properly the first time.

Known gaps: Java 8 (needs pack200 unpacking, so Minecraft up to 1.16.5 cannot run yet), Forge/NeoForge feasibility, third-party (authlib) sign-in.

## Queued (asked for, not started)
- Mod/resource pack/shader download screen: wider, bigger, easier to read (user: "so narrow and too small").
- General UI improvement pass on every screen.
- Profiles (switchable, with loader), Modrinth .mrpack modpack install, loader install.
- Minecraft 26.3 silent after "starting Java": needs a copied log.
