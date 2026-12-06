# SkyLayer

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

An Android weather app built with Jetpack Compose and Material 3 Expressive. Its home screen shows the current weather, the next 24 hours, a 7-day forecast and details (wind, humidity, UV, sunrise/sunset). It also ships a Live Wallpaper (`WallpaperService`) that overlays animated weather effects and optional foreground subject depth onto your chosen wallpaper, set up in the built-in studio.

## Features

- **Weather Screen:** Material 3 Expressive home screen with the current conditions, an hourly strip, a 7-day forecast with temperature ranges, and detail tiles (wind and direction, humidity, UV index, chance of rain, precipitation amount, cloud cover, pressure, sunrise/sunset). The main card shows the sky of the hour at each place, from dawn to night. Pull down to refresh.
- **Live Weather Effects:** Clear (day/night), partly cloudy, cloudy, fog, drizzle, rain, heavy rain, thunderstorm, and snow animations driven by live weather or preview mode.
- **Sky Background:** Instead of a photo, the live wallpaper can draw a gradient sky whose colors follow your local sunrise and sunset (ten looks from dawn to night) and turn grey under clouds, rain and storms.
- **Subject Depth Layering:** On-device subject segmentation using ML Kit (`play-services-mlkit-subject-segmentation`) to place weather effects behind foreground subjects.
- **Weather Providers:**
  - **Open-Meteo** (default, free, no API key required) for current weather and city search.
  - **OpenWeatherMap** (optional) using your own personal API key configured inside the app's Settings sheet.
- **Location Modes:** Coarse device location (`ACCESS_COARSE_LOCATION`) or manual city search.
- **Saved Places:** Save several cities (found through Open-Meteo city search, or the add button in the top bar) next to your current location and swipe between them; the indicator under the update time marks the current location with an arrow.
- **Weather Alerts:** Notifications for rain, frost, heat, high UV and poor air, checked on each background sync for the current location (needs the notification permission on Android 13+; quiet between 22:00 and 07:00).
- **Daily Summary:** An optional morning notification (time chosen in Settings) with today's high and low, the day's weather and when rain is likely, for the current location.
- **Air Quality Card:** Air quality (European AQI, PM2.5, PM10 and dust) on the home screen, from Open-Meteo's air quality API.
- **Units:** Temperature, wind speed, pressure and precipitation units in Settings.
- **Offline Indicator:** A banner on the home screen when you are offline or the weather data is out of date.
- **Home Screen Widget:** Material 3 Expressive weather widget, 2x1 up to 4x2. It changes shape with its size (pill, square card, wide card with hourly chips) and shows today's chance of rain, high/low, the next hours and, at 4x2, the next three days (forecast from Open-Meteo).
- **Background Sync & Battery Saver:** Periodic updates via WorkManager and adaptive battery saver support.
- **Themed Icon:** A monochrome launcher icon for Android 13+ themed icons.
- **Localization:** English (`en`) and Turkish (`tr`).

## Tech Stack

- **UI:** Jetpack Compose, Material 3, Jetpack Glance (widget)
- **Language & Async:** Kotlin, Coroutines, Kotlinx Serialization
- **Networking:** Ktor Android Client
- **Storage & Background Work:** DataStore Preferences, WorkManager
- **ML & Location:** Google ML Kit Subject Segmentation, Play Services Location
- **SDK:** `minSdk = 26`, `targetSdk = 36`

## Privacy

SkyLayer has no accounts, ads, analytics or crash reporting, and no analytics or crash-reporting libraries are bundled. The same text is shown in the app under Settings > Privacy.

- **What leaves your device:**
  - Open-Meteo (`api.open-meteo.com`, `air-quality-api.open-meteo.com`): the coordinates of your current and saved places.
  - Open-Meteo Geocoding (`geocoding-api.open-meteo.com`): the text you type when searching for a city.
  - OpenWeatherMap (`api.openweathermap.org`): only if you select it as the provider. It receives the coordinates and your own API key.
- **Location:** Approximate location comes from the Fused Location provider of Google Play services; the city name comes from the system `Geocoder`, which may use an online service depending on your device. Background location lets the wallpaper, widget and alerts update while the app is closed.
- **What stays on your device:** Your wallpaper, the subject mask (ML Kit runs on the device; Google Play services downloads the model), settings, saved places and the weather cache. `allowBackup="false"` turns off cloud backup, so none of it is uploaded to a backup.
- **Permissions and why:**
  - `INTERNET`, `ACCESS_NETWORK_STATE`: fetching data and the offline indicator
  - `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`: location
  - `POST_NOTIFICATIONS`: weather alerts
  - `RECEIVE_BOOT_COMPLETED`, `SET_WALLPAPER`: the optional Shizuku lock screen feature
  - Shizuku is optional.

## Building

1. Open the project in **Android Studio**.
2. Let Gradle sync (ensure `local.properties` points to your Android SDK; it is gitignored).
3. Run the `debug` variant directly from Android Studio, or run unit tests (`:app:testDebugUnitTest`).

### Signed Release Build (APK / AAB)

No signing keys or API keys are committed to this repository.

1. Copy `keystore.properties.example` to `keystore.properties` (already ignored by `.gitignore`):
   ```bash
   cp keystore.properties.example keystore.properties
   ```
2. Generate a release keystore (e.g., via Android Studio **Build > Generate Signed App Bundle / APK...** or `keytool`) and fill in `keystore.properties`:
   ```properties
   storeFile=../skylayer-release.jks
   storePassword=your-store-password
   keyAlias=skylayer
   keyPassword=your-key-password
   ```
   Alternatively, provide the `SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, and `SIGNING_KEY_PASSWORD` environment variables (useful for CI/CD).
3. Build the release bundle or APK from Android Studio (or Gradle `:app:bundleRelease` / `:app:assembleRelease`).
   - If no signing configuration is provided, release builds fall back to the local `debug` keystore so contributors can compile and run the `release` variant on a device freely (not suitable for store distribution).

## Contributing

Bug reports, ideas and pull requests are welcome. Please open an issue first for larger changes so we can agree on the approach. Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat`, `fix`, `refactor`, `chore`, …).

## License

SkyLayer is released under the [MIT License](LICENSE).

Weather data comes from [Open-Meteo](https://open-meteo.com/) (CC BY 4.0) and, if you choose it, [OpenWeatherMap](https://openweathermap.org/). Their data and APIs are covered by their own terms, not by this license. Google ML Kit and Google Play services are distributed under Google's own terms.
