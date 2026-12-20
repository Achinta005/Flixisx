# Flixisx

Flixisx is a personal cloud music and movie library for Android and the web. Both clients use the same React and TypeScript interface. Vite builds the site, and Capacitor packages it with native Android playback, authentication and file transfers.

## Project layout

| Directory | Contents |
| --- | --- |
| `src/` | Shared screens, components, media models, styles and platform adapters |
| `public/` | Artwork, bundled fonts with their licenses and the web media worker |
| `android/` | Gradle project, Capacitor plugin, Media3 player, native transfers and Android tests |
| `tests/` | Browser, bridge and migration fixtures |
| `design/` | [Current design system](design/flixisx_design_system.md) and reference screens |
| `docs/` | [Original migration plan](docs/migration-plan.md) and reference material |

The [2.22.0 tag](https://github.com/Achinta005/Flixisx/tree/v2.22.0) preserves the previous Kotlin clients. The active project builds from this repository root.

## Web

Use Node 24 and npm. From the repository root run

```sh
npm ci
npm run dev
```

The default API is the live Ficxus service. Changes to the library, files and linked accounts affect the signed-in user. To use a different backend in the browser, copy `.env.example` to `.env.local` and set `VITE_API_ORIGIN`. Only public configuration belongs in Vite variables. Android uses the native origin in `Ficxus.java`.

`npm run build` type-checks the project and writes the site to `dist/`. Serve it on HTTPS or localhost for streaming through the media worker. Vercel uses the root `vercel.json` and the same build command.

## Android

Use JDK 21 and Android SDK 36. Set `ANDROID_HOME` or configure `sdk.dir` in `android/local.properties`. The minimum Android API level is 26.

| Command | Result |
| --- | --- |
| `npm run android:sync` | Build the shared UI and sync assets and plugins to Android Studio |
| `npm run android:debug` | Build a separate `com.soundcloud.android.debug` installation |
| `npm run android:release` | Build the signed APK locally under `android/app/build/outputs/apk/release/` |

The production application ID is `com.soundcloud.android`. Existing Flixisx installations use that exact ID, the `com.muxics.app.MainActivity` launcher and the original signing certificate. Version names come from `package.json`. Increase the Android version code in `android/app/build.gradle` for each update.

Release builds require the original keystore and a private `android/keystore.properties` file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. A relative keystore path starts from `android/`. Neither credentials nor APKs belong in Git. Building or pushing the source does not publish an APK.

Google linking requires an Android OAuth registration for the application ID and signing certificate in use. The Gradle property `googleWebClientId` holds the public web client ID. Keep the client secret on the server.

## Tests

```sh
npx playwright install chromium
npm test
npm run android:sync
./android/gradlew -p android :app:testDebugUnitTest
```

Set `CHROMIUM_PATH` to use an existing Chromium executable instead of downloading one. The browser tests use local fixture data and simulate the Android bridge. Before distributing an update, verify the signing certificate and test an in-place install over the previous signed app on an isolated device.

## Upgrade behavior and limitations

- Android imports the previous session into Keystore-backed storage when its account matches the cache owner. Only matching cached media, recent plays, watchlist entries, resume positions and completed downloads are eligible. Partial files and old YouTube saves are left alone. Invalid sessions may require sign-in.
- Android downloads selected tracks and the current contents of selected playlists. Later playlist edits do not automatically update downloads. Pending transfers last for the current app session. Completed files and the last synced library persist.
- Android uses Media3 and [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0-or-later). The browser opens YouTube playback externally. Device downloads and Google account linking require Android.
- This version does not include the legacy automatic APK installer. The current release channel is [GitHub Releases](https://github.com/Achinta005/Flixisx/releases).
