# Flixisx

Personal cloud media player (music + movies) for Android, backed by the Ficxus server.

- `android/` — the app (Kotlin, Jetpack Compose). Build: `cd android && ./gradlew assembleRelease`
- `desktop/` — desktop manager script
- `design/` — Stitch design exports
- `docs/images/` — reference images
- `releases/` — local APK archive (git-ignored; published APKs live under GitHub Releases)

## Releasing an update
Installed apps check this repo's latest GitHub Release. Bump `versionName`/`versionCode` in `android/app/build.gradle.kts`, build, then publish a release tagged `v<versionName>` with the signed `.apk` attached.
Release builds must always be signed with the same key (`android/flixisx-release.jks`, git-ignored — keep a backup).
