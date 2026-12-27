# Release Flixisx on GitHub

GitHub Actions builds the tagged commit and publishes the installers and release notes to [GitHub Releases](https://github.com/Achinta005/Flixisx/releases). Choose the platform by pushing its version tag.

| Platform | Example tag | Workflow | Release files |
| --- | --- | --- | --- |
| Android | `android-2.24.1` | [Android Release](.github/workflows/android-release.yml) | `Flixisx-2.24.1.apk` |
| Linux and Windows | `desktop-3.0.3` | [Desktop Release](.github/workflows/desktop-release.yml) | `flixisx-desktop_amd64.deb` and `Flixisx-windows-x64-setup.exe` |

**Only pushing the tag starts an automatic release.** A local `git tag`, a push to `main` or a plain `v2.24.1` tag starts neither workflow. The workflows also accept `android-v2.24.1` and `desktop-v3.0.3`. Use one spelling per release.

Run the commands below from the repository root on `main`. Commit the code and workflows you want to ship first. Replace the example versions with the next unused versions. To release both platforms, follow both sections and push each tag separately.

## Release Android

1. In [android/app/build.gradle.kts](android/app/build.gradle.kts), increase `versionCode` above the last published code and set `versionName` to the new version. For example, to update from 2.24.0 (code 58) to 2.24.1, use

   ```kotlin
   versionCode = 59
   versionName = "2.24.1"
   ```

2. Commit the version change, push the commit and push the matching Android tag.

   ```bash
   git add android/app/build.gradle.kts
   git commit -m "Release Android 2.24.1"
   git push origin main
   git tag android-2.24.1
   git push origin android-2.24.1
   ```

3. Open [Android Release runs](https://github.com/Achinta005/Flixisx/actions/workflows/android-release.yml). The runner uses JDK 17 and the Gradle wrapper to run `:app:assembleRelease`. It checks the package ID, version name and production signing certificate before publishing the APK under the pushed tag.
4. Download the APK from [Releases](https://github.com/Achinta005/Flixisx/releases) and verify that it installs over the previous signed version without removing app data.

**First update after switching tags.** Android builds through 2.24.0 look for a plain `vX.Y.Z` release. Users on those builds need to install the first `android-X.Y.Z` APK from GitHub once. The updated app checks for Android APKs even when the newest release is for Desktop.

### Android signing

The repository already has both Actions secrets. Routine releases need no signing setup. Keep the original files backed up privately. Never commit the keystore, its properties or their Base64 values.

| Actions secret | Base64 input |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `android/flixisx-release.jks` |
| `ANDROID_KEYSTORE_PROPERTIES_BASE64` | `android/keystore.properties` with `storeFile=flixisx-release.jks`, `storePassword`, `keyAlias` and `keyPassword` |

If the secrets need restoring, use the original signing files and an authenticated GitHub CLI from the repository root on Linux.

```bash
base64 --wrap=0 android/flixisx-release.jks | gh secret set ANDROID_KEYSTORE_BASE64 --repo Achinta005/Flixisx
base64 --wrap=0 android/keystore.properties | gh secret set ANDROID_KEYSTORE_PROPERTIES_BASE64 --repo Achinta005/Flixisx
```

For a local check with the original signing files present, run `./android/gradlew -p android :app:testDebugUnitTest :app:assembleRelease`. The APK is written to `android/app/build/outputs/apk/release/app-release.apk`. Local Gradle builds can fall back to debug signing when the properties file is absent. CI rejects that certificate.

## Release Desktop for Linux and Windows

1. In [desktop/Cargo.toml](desktop/Cargo.toml), set the package version, for example `version = "3.0.3"`.
2. Run Cargo to refresh `desktop/Cargo.lock` for the locked CI builds. Commit both files, push the commit and push the matching desktop tag.

   ```bash
   cargo check --manifest-path desktop/Cargo.toml
   git add desktop/Cargo.toml desktop/Cargo.lock
   git commit -m "Release Desktop 3.0.3"
   git push origin main
   git tag desktop-3.0.3
   git push origin desktop-3.0.3
   ```

3. Open [Desktop Release runs](https://github.com/Achinta005/Flixisx/actions/workflows/desktop-release.yml). Linux builds the Debian package with `desktop/scripts/build-deb`. Windows builds the x64 executable and packages it with NSIS. Both jobs must succeed before the release is published.
4. Check that the same [GitHub release](https://github.com/Achinta005/Flixisx/releases) contains both installers. On an older desktop installation, open **Settings → Updates & about → Check for updates**.

For a local Linux install, use `update flix` after [setting up the launcher](desktop/README.md#linux-installation). Windows video playback requires `mpv` and `libmpv-2.dll` available to the app.

## Troubleshooting

- **No run appeared.** Check that the tag exists on GitHub with `git ls-remote --tags origin` and that the tagged commit contains the workflow. Use three numeric version components such as `android-2.24.1`.
- **Version mismatch.** Check the tagged commit's `versionName` or Cargo package version against the tag. If a source change is needed, commit the fix and use a new version and tag.
- **A build or upload failed.** Open the failed run in [Actions](https://github.com/Achinta005/Flixisx/actions), resolve the cause and choose **Re-run all jobs** to retry the same commit. Desktop also supports **Actions → Desktop Release → Run workflow** with an existing desktop tag.
