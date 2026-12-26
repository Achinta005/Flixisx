# Flixisx Release Guide

How to build and publish a new version for **Desktop (Linux & Windows)** and **Android**.

---

## Desktop (Linux `.deb` + Windows `.exe`)

Desktop releases are built automatically by GitHub Actions ([desktop-release.yml](.github/workflows/desktop-release.yml)) and published to GitHub Releases.

### 1. Bump the version
Update `version` in `desktop/Cargo.toml`:
```toml
[package]
name = "flixisx-desktop"
version = "3.0.2"
```

### 2. Update `Cargo.lock`
Always run `cargo check` inside `desktop/` after changing `Cargo.toml` so CI's `--locked` build succeeds:
```bash
cd desktop && cargo check && cd ..
```

### 3. Commit, tag, and push
Use the `desktop-vX.Y.Z` tag format:
```bash
git add desktop/Cargo.toml desktop/Cargo.lock
git commit -m "Bump desktop version to 3.0.2"
git tag desktop-v3.0.2
git push origin main && git push origin desktop-v3.0.2
```

### 4. What happens next
- GitHub Actions builds:
  - **Linux**: `.deb` package on `ubuntu-24.04` (`./scripts/build-deb`)
  - **Windows**: `Flixisx-windows-x64.exe` on `windows-latest` (`cargo build --release`)
- Both assets are uploaded to the **GitHub Release** for `desktop-v3.0.2`.
- You can also trigger this manually from **GitHub → Actions → Desktop Release → Run workflow**.

### 5. Updating locally on Linux
To build and install the current checkout directly on your Linux machine:
```bash
update flix
```

### 6. In-app auto-update
Existing desktop installs check `https://api.github.com/repos/Achinta005/Flixisx/releases` under **Settings → Updates & about → Check for updates**:
- **Linux**: downloads the `.deb` and installs via `pkexec apt install -y` (prompts for password).
- **Windows**: downloads the new `.exe`, swaps it after exit, and relaunches.

> **Note (Windows `mpv`):** Windows users need `mpv` / `libmpv-2.dll` available on their system or placed next to `flixisx-desktop.exe` for video playback.

---

## Android (`.apk`)

### 1. Bump the version
Update `versionCode` and `versionName` in `android/app/build.gradle.kts` (or `build.gradle`):
```kotlin
versionCode = ... // increment by 1
versionName = "2.24.0"
```

### 2. Build the release APK
```bash
cd android
./gradlew assembleRelease
```
The APK is generated under `android/app/build/outputs/apk/release/`.

### 3. Commit, tag, and publish to GitHub Releases
```bash
git add android/
git commit -m "Bump Android version to 2.24.0"
git tag v2.24.0
git push origin main && git push origin v2.24.0
```
Create a GitHub Release for `v2.24.0` and upload the signed `.apk` asset so the Android app's in-app updater detects it.

---

## Quick Checklist
- [ ] Bump version in `desktop/Cargo.toml` (Desktop) or `android/app/build.gradle.kts` (Android).
- [ ] For Desktop, run `cargo check` so `desktop/Cargo.lock` matches `Cargo.toml`.
- [ ] Commit and push both `main` and the release tag (`desktop-vX.Y.Z` for Desktop, `vX.Y.Z` for Android).
- [ ] Verify the assets appear on GitHub Releases (`.deb`, `.exe`, or `.apk`).
