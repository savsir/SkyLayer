# SkyLayer

An Android weather app built with Jetpack Compose and Material 3 Expressive. Its home screen shows the current weather, the next 24 hours, a 7-day forecast and details (wind, humidity, UV, sunrise/sunset). It also ships a Live Wallpaper (`WallpaperService`) that overlays animated weather effects and optional foreground subject depth onto your chosen wallpaper, set up in the built-in studio.

## Features

- **Weather Screen:** Material 3 Expressive home screen with the current conditions, an hourly strip, a 7-day forecast with temperature ranges, and detail tiles (wind and direction, humidity, UV index, chance of rain, cloud cover, sunrise/sunset, dust). Pull down to refresh.
- **Live Weather Effects:** Clear (day/night), partly cloudy, cloudy, fog, drizzle, rain, heavy rain, thunderstorm, and snow animations driven by live weather or preview mode.
- **Subject Depth Layering:** On-device subject segmentation using ML Kit (`play-services-mlkit-subject-segmentation`) to place weather effects behind foreground subjects.
- **Weather Providers:**
  - **Open-Meteo** (default, free, no API key required) for current weather and city search.
  - **OpenWeatherMap** (optional) using your own personal API key configured inside the app's Settings sheet.
- **Location Modes:** Coarse device location (`ACCESS_COARSE_LOCATION`) or manual city search.
- **Home Screen Widget:** Material 3 Expressive weather widget, 2x1 up to 4x2. It changes shape with its size (pill, square card, wide card with hourly chips) and shows today's chance of rain, high/low, the next hours and, at 4x2, the next three days (forecast from Open-Meteo).
- **Background Sync & Battery Saver:** Periodic updates via WorkManager and adaptive battery saver support.
- **Localization:** English (`en`) and Turkish (`tr`).

## Tech Stack

- **UI:** Jetpack Compose, Material 3, Jetpack Glance (widget)
- **Language & Async:** Kotlin, Coroutines, Kotlinx Serialization
- **Networking:** Ktor Android Client
- **Storage & Background Work:** DataStore Preferences, WorkManager
- **ML & Location:** Google ML Kit Subject Segmentation, Play Services Location
- **SDK:** `minSdk = 26`, `targetSdk = 36`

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
