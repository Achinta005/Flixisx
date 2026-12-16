# Flixisx for the web

The browser app uses Kotlin/JS, HTML and CSS. It shares the library models, search and Ficxus API contract with Android through Kotlin Multiplatform. Both clients sign in to the same Flixisx account.

## Build and preview

Use JDK 17 and Node.js with npm on your `PATH`. Run these commands from the repository root.

```sh
./android/gradlew -p android -PwebOnly=true :web:jsBrowserDistribution
python3 -m http.server 8080 --bind 127.0.0.1 --directory web/build/dist/js/productionExecutable
```

Open `http://127.0.0.1:8080`. The web build uses `https://server.achinta.me` by default. Set `apiOrigin` in `src/jsMain/resources/config.js` if you use a different Ficxus deployment. Serve the browser app over HTTPS or loopback so the media worker can authenticate playback and preserve byte-range seeking.

## Deploy to Vercel

Import `Achinta005/Flixisx` from GitHub and keep the Root Directory at the repository root. Select the **Other** framework preset. The repository's `vercel.json` builds the browser app and tells Vercel where to find its static files. Android build tools are only needed for the APK.

Vercel serves the frontend while Ficxus handles sign-in, library data, and streams. Add your exact Vercel production origin, such as `https://your-project.vercel.app`, to the Ficxus CORS allowlist. Each preview origin you want to use also needs to be trusted. With the current Ficxus configuration, an `achinta.me` subdomain assigned to the Vercel project is already trusted by domain.

### Prebuilt deployment

You can also package the static output locally and deploy it from the repository root.

```sh
npx vercel link
./android/gradlew -p android -PwebOnly=true :web:prepareVercel
npx vercel deploy --prebuilt --prod
```

## Platform support

- The web app uses the browser’s media codecs and supports library streaming, playlists, favourites, and music and movie uploads. Offline media, ringtone setting, Android audio routing, and APK updates are available on Android.
- Link new Google Drive or YouTube accounts in the Android app. The web app can use existing links. YouTube Music search opens on YouTube, and saved YouTube tracks play in its embedded player when embedding is allowed.
- The watchlist and movie resume positions are stored per account in the current browser. They are local to each device, as in the Android app.
