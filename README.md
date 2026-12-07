# Smart Home Tiles (Android)

An unofficial, native Android app that puts your favorite Amazon/Alexa smart-home
devices one tap away — in the app and on your home screen.

Sign in with your existing Amazon account and Smart Home Tiles connects **directly**
to Amazon's Alexa smart-home service. No hubs, no third-party servers, no extra
accounts, no ads, no analytics.

> ⚠️ **Unofficial app.** This is not an Amazon product and is not affiliated with,
> endorsed by, or sponsored by Amazon. It uses Amazon's consumer smart-home APIs,
> which are not officially documented and may change at any time. Use at your own
> risk, and be aware that automated access to consumer accounts may conflict with
> Amazon's terms of service.

## Preview

**Home-screen widgets** — a compact "On now" pill and a 3×4 favorites grid, both
showing only Amazon-confirmed state:

![Smart Home Tiles home-screen widgets](docs/preview-widgets.png)

**In the app** — sign in with Amazon, add your widgets, and move your setup
between installs:

| Sign in | Amazon sign-in |
|:---:|:---:|
| ![Sign in](docs/screen.png) | ![Amazon sign-in](docs/screen1.png) |
| ![Widgets & backup](docs/screen2.png) | ![Diagnostics](docs/screen3.png) |

## Features

- **Favorites dashboard** — your favorite lights, switches, plugs, and fans in one
  tap, with an "On now" strip showing what's currently on.
- **Home-screen widgets** — a 3×4 favorites grid widget and a compact "On now"
  widget, both showing only Amazon-confirmed state (never optimistic).
- **Full device list** — every device in your Amazon smart home, grouped, with
  power toggles, brightness sliders, and bulk add/remove favorites.
- **Confirmed state only** — every command is verified with a separate state read
  before the UI updates. Every value carries Amazon's `timeOfSample`.
- **Private by design** — the Amazon password is typed only into Amazon's own
  sign-in page; the session is stored encrypted with Android Keystore; the only
  permission the app requests is internet access. No data leaves your phone
  except to Amazon itself.

## Install

Download the **APK** from the [releases page](../../releases) and install it on
your Android phone (Android 8.0 / API 26 or newer):

- **`latest`** — rolling release, rebuilt on every push to `main` (always the
  newest build).
- **`v1.0.0`, `v1.0.1`, ...** — permanent versioned releases, created whenever
  the app's version number changes.

1. Tap the APK file on your phone (or open it from a file manager).
2. Allow "Install unknown apps" for your browser/file manager when prompted.
3. Install, open the app, and sign in with your Amazon account.

## Build from source

Requires JDK 17+ and the Android SDK.

```powershell
.\gradlew.bat :app:assembleDebug        # debug APK
.\gradlew.bat :app:bundleRelease        # release AAB (needs keystore.properties)
```

Release builds are signed via `keystore.properties` at the project root
(`storeFile` / `storePassword` / `keyAlias` / `keyPassword`). That file is
**not committed** — create your own.

- Package: `com.ziyaulhuk.alexa`
- minSdk 26 · targetSdk 37 · Kotlin + Jetpack Compose + Glance

## Project notes

- `docs/` — API analysis, auth flow, and architecture notes from the build.
- `publishing/` — Play Store listing content, privacy policy, and store assets
  (binary artifacts are not committed; see GitHub Releases).

## Privacy

The app collects no data. See the
[privacy policy](https://ziyaulhuk.github.io/smart-home-tiles-privacy.html).
