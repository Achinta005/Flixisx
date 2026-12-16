# Flixisx

Personal cloud media player for Android and the web, backed by the Ficxus server.

- `android/` — the native app (Kotlin, Jetpack Compose). Build with `./android/gradlew -p android :app:assembleRelease`.
- `shared/` — Kotlin Multiplatform models, library search, and the Ficxus API client used by both apps.
- `web/` — Kotlin/JS web app. See [build and Vercel deployment](web/README.md).
- `design/` — Stitch design exports
- `docs/images/` — reference images
- `releases/` — local APK archive (git-ignored; published APKs live under GitHub Releases)

## Releasing an update

Installed apps check this repo's latest GitHub Release. Bump `versionName`/`versionCode` in `android/app/build.gradle.kts`, build, then publish a release tagged `v<versionName>` with the signed `.apk` attached.
Release builds must always be signed with the same key (`android/flixisx-release.jks`, git-ignored — keep a backup).
