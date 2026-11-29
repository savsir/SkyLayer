# Hava Durumu Özellikleri Uygulama Planı

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** SkyLayer'a birden fazla kayıtlı konum, hava uyarısı bildirimleri, hava kalitesi (AQI) kartı, rüzgâr, basınç ve yağış birimleri, çevrimdışı ve bayat veri göstergesi ile bir gizlilik sayfası eklemek. `WeatherHomeScreen.kt` de bölünecek.

**Architecture:** Duvar kâğıdı ve widget'ın tek veri kaynağı bugünkü gibi `WeatherState` + `saveForecast` olarak kalır. Bunlar mevcut konum ayarından (GPS ya da manuel şehir) beslenir. Kayıtlı konumlar ayrı bir önbellekte (`PlaceWeather`) durur ve yalnızca ana ekranda gösterilir. Kurallar (birim dönüşümü, veri tazeliği, AQI bantları, uyarı değerlendirmesi, kayıtlı konum listesi) Android'e bağımlı olmayan saf Kotlin nesneleridir ve JUnit ile test edilir. UI tarafı bu nesneleri kullanır.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3 Expressive, `HorizontalPager`), Glance, DataStore Preferences, WorkManager, Ktor (+ testte `ktor-client-mock`), kotlinx.serialization, JUnit 4.

**Spec:** Ayrı bir spec yok. İstek bu konuşmadan geliyor; kararlar aşağıdaki "Global Constraints" ve görevlerde sabitlendi.

## Global Constraints

- Duvar kâğıdı **her zaman** mevcut konum ayarına bağlı kalır (`UserSettings.locationMode` + manuel şehir ya da GPS). Kayıtlı konum kodu `preferences.saveWeatherState(...)` ya da `preferences.saveForecast(...)` **çağırmaz** ve `WeatherLevels.settle` kullanmaz.
- Widget da mevcut konumu gösterir. Bu planda widget'ın konumu değişmez, yalnızca rüzgâr birimi değişir.
- Kayıtlı konumlar her zaman Open-Meteo'dan alınır, OWM API anahtarı kullanılmaz. Liste en fazla `SavedPlaces.MAX_PLACES = 10` kayıt tutar.
- Uyarılar yalnızca mevcut konum için ve yalnızca `WeatherSyncWorker` içinden gönderilir; uygulama açıkken yapılan yenileme bildirim üretmez.
- Uygulama Google Play'de değil, GitHub ve F-Droid'e yönelik bir açık kaynak projesi. Play politikası varsayımı yapılmaz, analitik ya da crash raporlama eklenmez.
- `minSdk = 26`, `targetSdk = 36`. `POST_NOTIFICATIONS` izni yalnızca API 33 ve üstünde istenir.
- Her yeni kullanıcı metni hem `app/src/main/res/values/strings.xml` (en) hem `app/src/main/res/values-tr/strings.xml` (tr) dosyasına eklenir.
- `UserSettings` iki yerde kuruluyor: `SkyLayerPreferences.snapshotFlow` ve `updateSettings`. Yeni her alan **iki yere de** okunur, `updateSettings` içinde de yazılır.
- Kullanıcı tercihi (`~/.claude/CLAUDE.md`): uygulayıcı Gradle derlemesi ya da test **çalıştırmaz**; kullanıcı kendisi derleyip test eder. Bu yüzden planda test kodu yazma adımları var ama "çalıştır" adımları yok.
- Commit mesajları İngilizce ve Conventional Commits biçiminde olur (`feat(home): ...`, `refactor(home): ...`). Sonlarına şu satır eklenir: `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. **Kayıtlı konum yenilemesi duvar kâğıdına sızmamalı.** Kullanıcı İstanbul'dayken Tokyo sayfasında aşağı çekip yenileme yaparsa duvar kâğıdı İstanbul'un havasında kalmalı. Task 5'te `PlaceWeatherCacheTest`, yenilemenin yalnızca `PlaceWeather` haritasına yazdığını saf fonksiyon üzerinden sabitler. İnceleyen, `refreshPlace` içinde `saveWeatherState` ya da `saveForecast` çağrısı olmadığını da kontrol etmeli.
2. **Sessiz saatler yerin saatine göre hesaplanmalı.** Gece 23:00'te uyarı gelmemeli ve bu saat telefonun değil tahmin yerinin saati olmalı (`utcOffsetSeconds`). Task 6'da `quiet hours use the forecast place offset` testi var.
3. **Aynı uyarı tekrar tekrar gelmemeli.** 30 dakikalık senkronizasyonda yağmur uyarısı 3 saat içinde bir kez, günlük uyarılar (don, sıcak, UV, hava kalitesi) yerel gün başına bir kez gelmeli. Task 6'da `rain alert waits three hours` ve `daily alert once per local day` testleri var.
4. **Eski kayıtlar okunabilmeli.** Yeni alanlar eklenmeden önce kaydedilmiş JSON (`WeatherForecast`, `airQuality` ve `pressureHpa` olmadan) ve birim anahtarı olmayan tercihler varsayılanlara (km/h, hPa, mm) düşmeli, uygulama çökmemeli. Task 4'te `old forecast json without air quality decodes` testi var. Birim varsayılanlarını `enumOrDefault` sağlıyor.
5. **Çevrimdışı yenileme doğru mesajı vermeli.** Bağlantı yokken aşağı çekince "hava durumu alınamadı" yerine "İnternet bağlantısı yok" görünmeli ve son veri ekranda kalmalı. Task 3'te `offline wins over stale` testi var, mesaj seçimi de `refreshWeather` içinde.

---

### Task 1: `WeatherHomeScreen.kt` dosyasını bölme (davranış değişikliği yok)

**Files:**
- Modify: `app/src/main/java/com/savsir/skylayer/ui/home/WeatherHomeScreen.kt` (yalnızca `WeatherHomeScreen` composable'ı ve `HOURS_AHEAD`/`DAYS_SHOWN`/`pluralDaysTitle` kalır)
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/HomeFormats.kt`: `HomeFormats`, `rememberFormats`, `formatTemperature` (satır 397–433)
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/HeroCard.kt`: `badgeShape`, `HeroColors`, `heroColors`, `HeroCard`, `NoWeatherCard`, `PermissionCard` (satır 435–618)
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/ForecastSections.kt`: `SectionTitle`, `HourlyStrip`, `HourItem`, `segmentShape`, `DailyList`, `DayRow`, `TemperatureRangeBar` (satır 620–877)
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/DetailsGrid.kt`: `DetailTile`, `buildDetailTiles`, `compassIndex`, `uvLevelIndex`, `DetailsGrid`, `DetailTileView` (satır 879–1063)
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/WallpaperCard.kt`: `WallpaperCard`, `WallpaperCardText` (satır 1065–sonu)

**Interfaces:**
- Produces: Taşınan her bildirim `private` yerine `internal` olur, imzalar aynen kalır. Sonraki görevler bu dosyalara yeni parçalar ekler.

- [ ] **Step 1: Bildirimleri yukarıdaki dosyalara taşı.** Gövdeler birebir aynı kalır. Her dosyaya yalnızca kendi kullandığı import'ları koy. `// region` işaretleri kaldırılır.
- [ ] **Step 2: `WeatherHomeScreen.kt` içindeki kullanılmayan import'ları temizle.**
- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/savsir/skylayer/ui/home/
git commit -m "refactor(home): split the weather screen into focused files"
```

---

### Task 2: Rüzgâr, basınç ve yağış birimleri

**Files:**
- Create: `app/src/main/java/com/savsir/skylayer/domain/model/Units.kt`
- Create: `app/src/main/java/com/savsir/skylayer/ui/format/UnitFormat.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/domain/model/WeatherModels.kt` (`UserSettings`)
- Modify: `app/src/main/java/com/savsir/skylayer/domain/model/WeatherForecast.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/data/weather/OpenMeteoProvider.kt` (`fetchForecast`)
- Modify: `app/src/main/java/com/savsir/skylayer/data/local/SkyLayerPreferences.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/ui/studio/StudioViewModel.kt`, `ui/studio/SkyLayerSheetHost.kt`, `ui/sheets/SettingsBottomSheet.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/ui/home/HomeFormats.kt`, `ui/home/DetailsGrid.kt`, `ui/home/WeatherHomeScreen.kt`, `ui/home/ForecastSections.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/widget/WeatherWidgetData.kt`
- Test: `app/src/test/java/com/savsir/skylayer/UnitConversionsTest.kt`

**Interfaces:**
- Produces:
  - `enum class WindSpeedUnit { KMH, MS, MPH, KNOTS }`, `enum class PressureUnit { HPA, MMHG, INHG }`, `enum class PrecipitationUnit { MM, INCH }` (`Units.kt`)
  - `object UnitConversions { fun temperature(celsius: Double, unit: TemperatureUnit): Double; fun windSpeed(kmh: Double, unit: WindSpeedUnit): Double; fun pressure(hpa: Double, unit: PressureUnit): Double; fun precipitation(mm: Double, unit: PrecipitationUnit): Double }`
  - `UserSettings.windSpeedUnit: WindSpeedUnit = KMH`, `pressureUnit: PressureUnit = HPA`, `precipitationUnit: PrecipitationUnit = MM`
  - `HourlyForecast.pressureHpa: Double? = null`, `HourlyForecast.precipitationMm: Double? = null`, `DailyForecast.precipitationSumMm: Double? = null`
  - `internal object UnitFormat { fun temperature(celsius: Double, unit: TemperatureUnit): String; fun windSpeed(context: Context, kmh: Double, unit: WindSpeedUnit): String; fun pressure(context: Context, hpa: Double, unit: PressureUnit): String; fun precipitation(context: Context, mm: Double, unit: PrecipitationUnit): String }`
  - `StudioViewModel.setWindSpeedUnit(WindSpeedUnit)`, `setPressureUnit(PressureUnit)`, `setPrecipitationUnit(PrecipitationUnit)`

- [ ] **Step 1: Testi yaz**

```kotlin
class UnitConversionsTest {
    private val eps = 1e-6
    @Test fun `fahrenheit`() = assertEquals(68.0, UnitConversions.temperature(20.0, TemperatureUnit.FAHRENHEIT), eps)
    @Test fun `wind units`() {
        assertEquals(36.0, UnitConversions.windSpeed(36.0, WindSpeedUnit.KMH), eps)
        assertEquals(10.0, UnitConversions.windSpeed(36.0, WindSpeedUnit.MS), eps)
        assertEquals(22.369363, UnitConversions.windSpeed(36.0, WindSpeedUnit.MPH), 1e-4)
        assertEquals(19.438445, UnitConversions.windSpeed(36.0, WindSpeedUnit.KNOTS), 1e-4)
    }
    @Test fun `pressure units`() {
        assertEquals(760.0, UnitConversions.pressure(1013.25, PressureUnit.MMHG), 0.01)
        assertEquals(29.92, UnitConversions.pressure(1013.25, PressureUnit.INHG), 0.01)
    }
    @Test fun `precipitation units`() = assertEquals(1.0, UnitConversions.precipitation(25.4, PrecipitationUnit.INCH), eps)
}
```

- [ ] **Step 2: `Units.kt` dosyasına enum'ları ve `UnitConversions`'ı yaz.** Katsayılar: km/h→m/s `/3.6`, km/h→mph `/1.609344`, km/h→kn `/1.852`, hPa→mmHg `*0.750061683`, hPa→inHg `*0.0295299831`, mm→in `/25.4`.
- [ ] **Step 3: Tahmin alanlarını ekle.** `fetchForecast`'ta `hourly` parametresinin sonuna `,pressure_msl,precipitation`, `daily` parametresinin sonuna `,precipitation_sum` ekle. `ForecastHourly`'ye `@SerialName("pressure_msl") val pressureMsl: List<Double?> = emptyList()` ve `val precipitation: List<Double?> = emptyList()`, `ForecastDaily`'ye `@SerialName("precipitation_sum") val precipitationSum: List<Double?> = emptyList()` ekle. Bunları yeni model alanlarına eşle; negatif yağış değerleri `coerceAtLeast(0.0)` ile kırpılır.
- [ ] **Step 4: Tercihleri ekle.** Anahtarlar `stringPreferencesKey("wind_speed_unit")`, `"pressure_unit"`, `"precipitation_unit"`. Her ikisi de `enumOrDefault` ile okunur, hem `snapshotFlow`'da hem `updateSettings`'te.
- [ ] **Step 5: `UnitFormat`'ı yaz.** Ondalık hane sayıları: KMH, MPH, KNOTS ve HPA, MMHG tam sayı; MS 1 hane; INHG 2 hane; MM 1 hane; INCH 2 hane. Sayılar `context.resources.configuration.locales[0]` ile biçimlenir. Yeni string kaynakları (en / tr):
  - `unit_wind_kmh` "%1$s km/h" / "%1$s km/sa"
  - `unit_wind_ms` "%1$s m/s" / "%1$s m/sn"
  - `unit_wind_mph` "%1$s mph" / "%1$s mph"
  - `unit_wind_knots` "%1$s kn" / "%1$s kn"
  - `unit_pressure_hpa` "%1$s hPa" / "%1$s hPa"
  - `unit_pressure_mmhg` "%1$s mmHg" / "%1$s mmHg"
  - `unit_pressure_inhg` "%1$s inHg" / "%1$s inHg"
  - `unit_precip_mm` "%1$s mm" / "%1$s mm"
  - `unit_precip_inch` "%1$s in" / "%1$s inç"

  `UnitFormat.temperature`, `HomeFormats.kt` ve `WeatherWidgetData` içindeki iki ayrı `formatTemperature`'ın yerini alır; ikisi de silinir.
- [ ] **Step 6: Ana ekranı güncelle.**
  - Rüzgâr kutucuğu `UnitFormat.windSpeed` kullanır.
  - `currentHour?.pressureHpa` varsa yeni bir "Basınç" kutucuğu eklenir: `home_pressure` "Pressure" / "Basınç", ikon `Icons.Rounded.Speed`.
  - Yağış kutucuğunun `supporting` metni `today?.precipitationSumMm`'den `UnitFormat.precipitation` ile gelir.
  - `buildDetailTiles` parametre olarak `settings: UserSettings` ve `pressureHpa: Double?`, `precipitationSumToday: Double?` alır.
- [ ] **Step 7: Widget'ı güncelle.** `WeatherWidgetData.from` içinde `wind` değeri `UnitFormat.windSpeed(context, weather.windSpeedKmh, snapshot.settings.windSpeedUnit)` olur. `SkyLayerApp.keepWidgetsCurrent` içindeki `snapshotFlow.map { it.weather to it.settings.temperatureUnit }` ifadesi `Triple(it.weather, it.settings.temperatureUnit, it.settings.windSpeedUnit)` olur.
- [ ] **Step 8: Ayarlara ekle.** Ayarlar sayfasında mevcut sıcaklık `ButtonGroup`'unun altına aynı desende üç grup gelir:
  - Rüzgâr: `settings_unit_wind_title` "Wind" / "Rüzgâr"; seçenekler `km/h`, `m/s`, `mph`, `kn`
  - Basınç: `settings_unit_pressure_title` "Pressure" / "Basınç"; seçenekler `hPa`, `mmHg`, `inHg`
  - Yağış: `settings_unit_precip_title` "Precipitation" / "Yağış"; seçenekler `mm`, `in`

  `SettingsBottomSheet`'e `onWindSpeedUnitChanged`, `onPressureUnitChanged`, `onPrecipitationUnitChanged` parametreleri eklenir ve `SkyLayerSheetHost` bunları view model'e bağlar.
- [ ] **Step 9: Commit**

```bash
git add -A app/src
git commit -m "feat(units): add wind, pressure and precipitation units"
```

---

### Task 3: Çevrimdışı ve bayat veri göstergesi

**Files:**
- Create: `app/src/main/java/com/savsir/skylayer/data/network/ConnectivityObserver.kt`
- Create: `app/src/main/java/com/savsir/skylayer/domain/model/DataFreshness.kt`
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/FreshnessBanner.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/SkyLayerApp.kt` (`SkyLayerContainer`)
- Modify: `app/src/main/java/com/savsir/skylayer/ui/studio/StudioViewModel.kt`, `ui/studio/StudioScreen.kt:409`, `ui/home/WeatherHomeScreen.kt`
- Test: `app/src/test/java/com/savsir/skylayer/DataFreshnessTest.kt`

**Interfaces:**
- Consumes: `SyncInterval` (mevcut)
- Produces:
  - `enum class DataFreshness { NONE, FRESH, STALE, OFFLINE }`
  - `object Freshness { const val STALE_AFTER_MISSED_SYNCS = 3; fun of(updatedAtMillis: Long, nowMillis: Long, syncInterval: SyncInterval, isOnline: Boolean): DataFreshness }`. `ui/studio/StudioScreen.kt:409`'daki `STALE_AFTER_MISSED_SYNCS` silinir ve iki kullanıcısı da bunu import eder.
  - `class ConnectivityObserver(context: Context) { val isOnline: Flow<Boolean>; fun isOnlineNow(): Boolean }`. `SkyLayerContainer.connectivityObserver` olarak açılır.
  - `StudioTransientState.isOnline: Boolean = true`
  - `internal fun FreshnessBanner(freshness: DataFreshness, updatedAtMillis: Long, nowMillis: Long, modifier: Modifier = Modifier)` (Composable)

- [ ] **Step 1: Testi yaz**

```kotlin
class DataFreshnessTest {
    private val hour = 3_600_000L
    @Test fun `no data`() = assertEquals(DataFreshness.NONE, Freshness.of(0L, 10 * hour, SyncInterval.ONE_HOUR, true))
    @Test fun `fresh within three missed syncs`() = assertEquals(DataFreshness.FRESH, Freshness.of(hour, 3 * hour, SyncInterval.ONE_HOUR, true))
    @Test fun `stale after three missed syncs`() = assertEquals(DataFreshness.STALE, Freshness.of(hour, 4 * hour + 1, SyncInterval.ONE_HOUR, true))
    @Test fun `offline wins over stale`() = assertEquals(DataFreshness.OFFLINE, Freshness.of(hour, 10 * hour, SyncInterval.ONE_HOUR, false))
    @Test fun `offline with no data is none`() = assertEquals(DataFreshness.NONE, Freshness.of(0L, hour, SyncInterval.ONE_HOUR, false))
}
```

- [ ] **Step 2: `Freshness.of`'u yaz.** Sıra: `updatedAtMillis <= 0` ise NONE, `!isOnline` ise OFFLINE, `now - updated > interval.minutes * 3 * 60_000` ise STALE, aksi halde FRESH.
- [ ] **Step 3: `ConnectivityObserver`'ı yaz.** `callbackFlow` içinde `ConnectivityManager.registerDefaultNetworkCallback` kullanılır. Çevrimiçi sayılmak için `NET_CAPABILITY_INTERNET` ve `NET_CAPABILITY_VALIDATED` birlikte gerekir. Akış ilk değer olarak `isOnlineNow()` yayar, `awaitClose`'da callback'i kaldırır ve `distinctUntilChanged()` uygulanır.
- [ ] **Step 4: View model'i bağla.** View model `connectivityObserver.isOnline`'ı toplayıp `transientState.isOnline`'a yazar. `refreshWeather` hata dalında mesaj, `!connectivityObserver.isOnlineNow()` ise `R.string.home_offline_refresh_failed`, değilse mevcut `studio_weather_error` olur. Yeni metin: "No internet connection" / "İnternet bağlantısı yok".
- [ ] **Step 5: `FreshnessBanner`'ı yaz.** STALE ve OFFLINE'da `secondaryContainer` renkli, yuvarlak köşeli bir satır gösterir, FRESH ve NONE'da hiçbir şey çizmez. İkonlar `Icons.Rounded.CloudOff` (OFFLINE) ve `Icons.Rounded.History` (STALE). Göreli zaman `DateUtils.getRelativeTimeSpanString(updatedAtMillis, nowMillis, DateUtils.MINUTE_IN_MILLIS)` ile hesaplanır. Metinler:
  - `home_offline_banner`: "Offline · showing data from %1$s" / "Çevrimdışı · %1$s alınan veriler gösteriliyor"
  - `home_stale_banner`: "Not updated since %1$s" / "%1$s beri güncellenmedi"
- [ ] **Step 6: Ana ekrana yerleştir.** `WeatherHomeScreen`'de `isStale` hesabı `Freshness.of(...)` ile değiştirilir. `HeroCard(isStale = freshness != DataFreshness.FRESH)` olur ve banner `PermissionCard`'ın altına, hero'nun üstüne yerleşir.
- [ ] **Step 7: Commit**

```bash
git add -A app/src
git commit -m "feat(home): show when weather data is offline or stale"
```

---

### Task 4: Hava kalitesi (AQI) kartı

**Files:**
- Create: `app/src/main/java/com/savsir/skylayer/domain/model/AirQuality.kt`
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/AirQualityCard.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/data/weather/OpenMeteoProvider.kt` (`fetchDust` → `fetchAirQuality`)
- Modify: `app/src/main/java/com/savsir/skylayer/data/weather/WeatherRepository.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/domain/model/WeatherForecast.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/ui/home/WeatherHomeScreen.kt`, `ui/home/DetailsGrid.kt`
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts`
- Test: `app/src/test/java/com/savsir/skylayer/AirQualityTest.kt`, `app/src/test/java/com/savsir/skylayer/OpenMeteoAirQualityTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class AirQuality(val europeanAqi: Int? = null, val pm25: Double? = null, val pm10: Double? = null, val dust: Double? = null)`
  - `enum class AqiLevel(@StringRes val labelRes: Int) { GOOD, FAIR, MODERATE, POOR, VERY_POOR, EXTREMELY_POOR; companion object { fun fromEuropeanAqi(aqi: Int): AqiLevel } }`
  - `suspend fun OpenMeteoProvider.fetchAirQuality(latitude: Double, longitude: Double): AirQuality` (`fetchDust`'ın yerini alır)
  - `WeatherForecast.airQuality: AirQuality? = null`

- [ ] **Step 1: Bant testini yaz**

```kotlin
class AirQualityTest {
    @Test fun `european aqi bands`() {
        assertEquals(AqiLevel.GOOD, AqiLevel.fromEuropeanAqi(20))
        assertEquals(AqiLevel.FAIR, AqiLevel.fromEuropeanAqi(21))
        assertEquals(AqiLevel.MODERATE, AqiLevel.fromEuropeanAqi(60))
        assertEquals(AqiLevel.POOR, AqiLevel.fromEuropeanAqi(80))
        assertEquals(AqiLevel.VERY_POOR, AqiLevel.fromEuropeanAqi(100))
        assertEquals(AqiLevel.EXTREMELY_POOR, AqiLevel.fromEuropeanAqi(101))
    }
    @Test fun `old forecast json without air quality decodes`() {
        val json = Json { ignoreUnknownKeys = true }
        val fc = json.decodeFromString(WeatherForecast.serializer(), """{"updatedAtMillis":1,"hourly":[],"daily":[]}""")
        assertNull(fc.airQuality)
    }
}
```

- [ ] **Step 2: Ayrıştırma testini yaz.** `ktor-client-mock` eklenir: `libs.versions.toml`'a `ktor-client-mock = { group = "io.ktor", name = "ktor-client-mock", version.ref = "ktor" }`, `app/build.gradle.kts`'e `testImplementation(libs.ktor.client.mock)`. `HttpClient(MockEngine { respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json")) }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }` ile bir `OpenMeteoProvider` kurulur.
  - `air quality parses`: `{"current":{"european_aqi":42,"pm2_5":12.5,"pm10":20.0,"dust":3.0}}` → `AirQuality(42, 12.5, 20.0, 3.0)`
  - `negative dust is null`: `"dust":-1.0` → `dust == null`
- [ ] **Step 3: `AirQuality.kt`'yi ve `fetchAirQuality`'yi yaz.** Sorgu `current=european_aqi,pm2_5,pm10,dust` olur. Her değer `isFinite() && >= 0` değilse null'a düşer. Etiket metinleri (`aqi_good` …):
  - GOOD: "Good" / "İyi"
  - FAIR: "Fair" / "Makul"
  - MODERATE: "Moderate" / "Orta"
  - POOR: "Poor" / "Kötü"
  - VERY_POOR: "Very poor" / "Çok kötü"
  - EXTREMELY_POOR: "Extremely poor" / "Son derece kötü"
- [ ] **Step 4: Depoyu güncelle.** `WeatherRepository.refreshWeather` içinde `dust` değişkeni `air: AirQuality?` olur; `fetchedState.copy(dustMicrograms = air?.dust)`. Duvar kâğıdı davranışı aynı kalır. `forecast?.copy(airQuality = air)?.let { preferences.saveForecast(it) }`.
- [ ] **Step 5: `AirQualityCard`'ı yaz.** `internal fun AirQualityCard(air: AirQuality, modifier: Modifier = Modifier)` (Composable), `europeanAqi == null` ise hiçbir şey çizmez. İçeriği:
  - büyük AQI sayısı ve seviye etiketi
  - 0–100 aralığında doluluk gösteren bir çubuk (`LinearProgressIndicator`, değer `aqi.coerceAtMost(100) / 100f`)
  - altta "PM2.5 · PM10 · Toz" değerleri µg/m³ olarak

  Başlık `home_air_quality_title` "Air quality" / "Hava kalitesi". Kart `DetailsGrid`'in altına yerleşir. `DetailsGrid`'deki toz kutucuğu ve `buildDetailTiles(dust = …)` parametresi silinir.
- [ ] **Step 6: Commit**

```bash
git add -A app/src gradle/libs.versions.toml app/build.gradle.kts
git commit -m "feat(home): add an air quality card"
```

---

### Task 5: Birden fazla konum

**Files:**
- Create: `app/src/main/java/com/savsir/skylayer/domain/model/SavedPlace.kt`
- Create: `app/src/main/java/com/savsir/skylayer/ui/sheets/PlacesBottomSheet.kt`
- Create: `app/src/main/java/com/savsir/skylayer/ui/home/WeatherPage.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/data/local/SkyLayerPreferences.kt`, `data/weather/WeatherRepository.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/ui/studio/StudioViewModel.kt`, `ui/studio/SkyLayerSheetHost.kt`, `ui/home/WeatherHomeScreen.kt`
- Test: `app/src/test/java/com/savsir/skylayer/SavedPlacesTest.kt`, `app/src/test/java/com/savsir/skylayer/PlaceWeatherCacheTest.kt`

**Interfaces:**
- Consumes: `OpenMeteoProvider.fetchCurrentWeather`, `fetchAirQuality` (Task 4), `fetchForecast`; `CitySearchResult`
- Produces:
  - `@Serializable data class SavedPlace(val id: String, val name: String, val latitude: Double, val longitude: Double)`
  - `@Serializable data class PlaceWeather(val weather: WeatherState, val forecast: WeatherForecast? = null)`
  - `object SavedPlaces { const val MAX_PLACES = 10; fun idFor(latitude: Double, longitude: Double): String; fun fromSearch(result: CitySearchResult): SavedPlace; fun add(places: List<SavedPlace>, place: SavedPlace): List<SavedPlace>; fun remove(places: List<SavedPlace>, id: String): List<SavedPlace>; fun pruneCache(cache: Map<String, PlaceWeather>, places: List<SavedPlace>): Map<String, PlaceWeather> }`
  - `SkyLayerPreferences.savedPlacesFlow: Flow<List<SavedPlace>>`, `placeWeatherFlow: Flow<Map<String, PlaceWeather>>`, `suspend fun updateSavedPlaces(transform: (List<SavedPlace>) -> List<SavedPlace>)`, `suspend fun savePlaceWeather(id: String, value: PlaceWeather)`
  - `suspend fun WeatherRepository.refreshPlace(place: SavedPlace): Result<PlaceWeather>`
  - `StudioUiState.savedPlaces: List<SavedPlace> = emptyList()`, `StudioUiState.placeWeather: Map<String, PlaceWeather> = emptyMap()`
  - `StudioViewModel.addPlace(CitySearchResult)`, `removePlace(id: String)`, `refreshPlace(id: String)`, `refreshPlaceIfOld(id: String)`; `StudioTransientState.refreshingPlaceIds: Set<String> = emptySet()`
  - `StudioSheet.PLACES`
  - `internal fun WeatherPage(weather: WeatherState, forecast: WeatherForecast?, settings: UserSettings, freshness: DataFreshness, nowMillis: Long, isRefreshing: Boolean, onRefresh: () -> Unit, onChooseLocation: () -> Unit, nestedScrollConnection: NestedScrollConnection, header: @Composable ColumnScope.() -> Unit = {}, footer: @Composable ColumnScope.() -> Unit = {})` (Composable)

- [ ] **Step 1: Testleri yaz**

```kotlin
class SavedPlacesTest {
    private fun p(lat: Double, lon: Double, name: String = "X") = SavedPlace(SavedPlaces.idFor(lat, lon), name, lat, lon)
    @Test fun `id rounds to three decimals`() = assertEquals("41.009,28.978", SavedPlaces.idFor(41.00912, 28.97835))
    @Test fun `adding a known place keeps one copy and the new name`() {
        val out = SavedPlaces.add(listOf(p(41.0, 29.0, "Old")), p(41.0, 29.0, "New"))
        assertEquals(listOf("New"), out.map { it.name })
    }
    @Test fun `list is capped at ten and the new place is kept`() {
        val ten = (0 until 10).map { p(it.toDouble(), 0.0) }
        val out = SavedPlaces.add(ten, p(50.0, 0.0))
        assertEquals(10, out.size); assertEquals(SavedPlaces.idFor(50.0, 0.0), out.last().id)
    }
    @Test fun `remove drops by id`() = assertTrue(SavedPlaces.remove(listOf(p(1.0, 1.0)), SavedPlaces.idFor(1.0, 1.0)).isEmpty())
}

class PlaceWeatherCacheTest {
    @Test fun `prune drops weather of removed places only`() {
        val keep = SavedPlace("a", "A", 0.0, 0.0)
        val cache = mapOf("a" to PlaceWeather(WeatherState()), "b" to PlaceWeather(WeatherState()))
        assertEquals(setOf("a"), SavedPlaces.pruneCache(cache, listOf(keep)).keys)
    }
}
```

- [ ] **Step 2: `SavedPlace.kt`'yi yaz.**
  - `idFor` = `"%.3f,%.3f".format(Locale.ROOT, lat, lon)`
  - `fromSearch` adı, ülke boş değilse `"${name}, ${country}"` olarak kurar (`selectManualCity`'deki gibi)
  - `add` aynı id'li kaydı yeni değerle aynı sırada değiştirir; yeni kayıt sona eklenir, liste 10'u aşarsa baştaki en eski kayıt atılır
- [ ] **Step 3: Tercih depolamasını yaz.** Anahtarlar `stringPreferencesKey("saved_places_json")` ve `"place_weather_json"`. Kodlama mevcut `forecastJson` ile yapılır; okunamayan JSON boş liste ya da boş haritaya düşer. `updateSavedPlaces`, aynı `safeEdit` içinde `pruneCache` ile önbelleği de temizler.
- [ ] **Step 4: `WeatherRepository.refreshPlace`'i yaz.**
  - `openMeteoProvider.fetchCurrentWeather(lat, lon, place.name)` zorunludur; hatası `Result.failure` döner. `CancellationException` mevcut desenle yeniden fırlatılır.
  - Hava kalitesi ve tahmin isteğe bağlıdır; ikisinin hatası da null'a düşer.
  - Sonuç `PlaceWeather(state.copy(dustMicrograms = air?.dust), forecast?.copy(airQuality = air))` olur ve yalnızca `preferences.savePlaceWeather(place.id, it)` ile kaydedilir.
  - KDoc'ta şu satır yer alır: "Never touches the wallpaper's weather or the widget forecast."
- [ ] **Step 5: `WeatherPage`'i yaz.** `WeatherHomeScreen`'deki `Column` içeriği bu composable'a taşınır: hero ya da `NoWeatherCard` çağrısı, saatlik ve günlük bölümler, detaylar, AQI kartı. `PermissionCard`, `WallpaperCard` ve veri kaynağı satırı yalnızca mevcut konum sayfasında görünür; bunlar `header`/`footer` slotlarından geçirilir. Kaydırma, `nestedScroll` ve `PullToRefreshBox` her sayfada ayrı ayrı kurulur.
- [ ] **Step 6: Ana ekranda sayfaları kur.** `WeatherHomeScreen` içinde `HorizontalPager(pageCount = 1 + savedPlaces.size)` kurulur.
  - Sayfa 0 mevcut konumdur (`snapshot.weather` + `uiState.forecast`); pull-to-refresh `viewModel.refreshWeather()`'ı çağırır.
  - Sayfa k, `savedPlaces[k-1]` ve `placeWeather[id]` verisini gösterir; pull-to-refresh `viewModel.refreshPlace(id)`'yi çağırır.
  - Üst çubuk başlığı görünen sayfanın adıdır. Sayfa 0'da `LocationOn`, diğerlerinde `Icons.Rounded.Place` ikonu kullanılır. Başlığa dokununca `StudioSheet.PLACES` açılır.
  - Birden fazla sayfa varsa başlığın altında nokta göstergesi çıkar.
  - `LaunchedEffect(pagerState.settledPage)` k > 0 için `refreshPlaceIfOld(id)`'yi çağırır. Bu fonksiyon önbellek 30 dakikadan eskiyse ya da hiç yoksa ve çevrimiçiyse yeniler.
  - Kayıtlı sayfaların tazeliği `Freshness.of(..., SyncInterval.THIRTY_MINUTES, isOnline)` ile hesaplanır.
- [ ] **Step 7: `PlacesBottomSheet`'i yaz.** Başlık `sheet_places_title` "Places" / "Konumlar".
  - İlk satır mevcut konumdur ("Current location · drives the wallpaper" / "Mevcut konum · duvar kâğıdını belirler", `places_current_row`). Dokununca `StudioSheet.LOCATION` açılır.
  - Ardından kayıtlı konumlar gelir. Her satırda bir silme `IconButton`'u (`Icons.Rounded.Delete`) vardır; satıra dokununca sayfa kapanır ve pager o sayfaya kayar. Bunun için `onSelectPage(index: Int)` callback'i `WeatherHomeScreen`'deki `pagerState.animateScrollToPage` çağrısına bağlanır.
  - Altta, `LocationBottomSheet`'teki arama alanı ve sonuç listesi aynı `transient.cityQuery`/`cityResults` durumunu kullanarak tekrar kurulur. Sonuca dokunmak `addPlace` çağırır, sayfa açık kalır.
  - Liste 10'da doluysa arama alanı devre dışıdır ve `places_full` "You can keep up to 10 places" / "En fazla 10 konum kaydedebilirsin" yazısı görünür.
- [ ] **Step 8: View model'i güncelle.**
  - `openSheet(sheet)`, LOCATION ve PLACES için `cityQuery`, `cityResults`, `hasSearchedCities`, `citySearchFailed` alanlarını sıfırlar; böylece iki sayfa birbirinin aramasını göstermez.
  - `addPlace`, `updateSavedPlaces { SavedPlaces.add(it, SavedPlaces.fromSearch(result)) }` yapar ve ardından `refreshPlace(id)` çağırır.
  - `refreshPlace`, `refreshingPlaceIds`'i günceller; hata olursa Task 3'teki çevrimdışı ya da genel hata mesajını gösterir.
  - `uiState` combine'ına `savedPlacesFlow` ve `placeWeatherFlow` eklenir.
- [ ] **Step 9: Commit**

```bash
git add -A app/src
git commit -m "feat(home): add saved places alongside the current location"
```

---

### Task 6: Uyarılar ve bildirimler

**Files:**
- Create: `app/src/main/java/com/savsir/skylayer/domain/model/WeatherAlerts.kt`
- Create: `app/src/main/java/com/savsir/skylayer/notification/WeatherAlertNotifier.kt`
- Create: `app/src/main/res/drawable/ic_stat_weather.xml` (24dp, tek renk `#FFFFFFFF` bulut silueti)
- Modify: `app/src/main/AndroidManifest.xml` (`<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />`)
- Modify: `app/src/main/java/com/savsir/skylayer/data/local/SkyLayerPreferences.kt`, `worker/WeatherSyncWorker.kt`, `SkyLayerApp.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/MainActivity.kt`, `ui/studio/StudioViewModel.kt`, `ui/studio/SkyLayerSheetHost.kt`, `ui/sheets/SettingsBottomSheet.kt`
- Test: `app/src/test/java/com/savsir/skylayer/WeatherAlertEvaluatorTest.kt`

**Interfaces:**
- Consumes: `WeatherForecast.airQuality` (Task 4), `HourlyForecast.uvIndex`/`precipitationProbability`/`temperatureCelsius`
- Produces:
  - `enum class WeatherAlertType { RAIN_SOON, FROST, HEAT, HIGH_UV, POOR_AIR }`
  - `data class WeatherAlert(val type: WeatherAlertType, val value: Int, val atMillis: Long)`. `value` alanı tipe göre yüzde, °C (yuvarlanmış), UV ya da AQI tutar; `atMillis` olayın saatidir.
  - `object WeatherAlertEvaluator { fun evaluate(weather: WeatherState, forecast: WeatherForecast, enabled: Set<WeatherAlertType>, lastSent: Map<WeatherAlertType, Long>, nowMillis: Long): List<WeatherAlert> }`
  - `UserSettings.enabledAlerts: Set<WeatherAlertType> = emptySet()`
  - `SkyLayerPreferences`: `suspend fun getAlertLastSent(): Map<WeatherAlertType, Long>` ve `suspend fun markAlertsSent(types: Collection<WeatherAlertType>, atMillis: Long)`
  - `class WeatherAlertNotifier(context: Context) { fun canNotify(): Boolean; fun show(alerts: List<WeatherAlert>, settings: UserSettings) }`
  - `StudioViewModel.setAlertEnabled(type: WeatherAlertType, enabled: Boolean)`; `StudioTransientState.canNotify: Boolean = true`

**Kurallar** (bütün saatler tahmin yerinin saatidir: `ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)`):
- Sessiz saatler 22:00–06:59 arasıdır; bu aralıkta boş liste döner.
- RAIN_SOON: mevcut efekt `DRIZZLE, RAIN, HEAVY_RAIN, THUNDERSTORM, SNOW, SLEET, HAIL` değilse, `timeMillis` değeri `(now, now + 2h]` aralığındaki ilk saatin `precipitationProbability >= 60` olması gerekir. Son RAIN_SOON gönderiminden bu yana 3 saat geçmediyse uyarı verilmez.
- FROST: `(now, now + 12h]` aralığındaki saatlerin en düşük sıcaklığı `<= 0.0` ise.
- HEAT: aynı aralıktaki en yüksek sıcaklık `>= 35.0` ise.
- HIGH_UV: aynı aralıktaki en yüksek UV `>= 8.0` ise.
- POOR_AIR: `forecast.airQuality?.europeanAqi` değeri `> 80` ise.
- FROST, HEAT, HIGH_UV ve POOR_AIR için, son gönderim aynı yerel takvim gününe düşüyorsa uyarı verilmez.
- `enabled` içinde olmayan tipler hiç değerlendirilmez.

- [ ] **Step 1: Testi yaz.** Testte bir `WeatherForecast(utcOffsetSeconds = 0, hourly = …)` kurucusu ve `nowMillis` olarak 2026-07-01 12:00 UTC kullanılır.
  - `rain soon fires when dry and an hour ahead is 60 percent`: 13:00'te %60 → bir `RAIN_SOON(value = 60, atMillis = 13:00)`
  - `no rain alert while it already rains`: `WeatherState(effectType = RAIN)` → boş
  - `rain alert waits three hours`: `lastSent[RAIN_SOON] = now - 2h` → boş; `now - 3h - 1` → bir uyarı
  - `frost heat and uv thresholds`: 12 saat içinde en düşük -0.4 °C, en yüksek 35.0 °C ve UV 8.0 → `FROST(value = 0)`, `HEAT(value = 35)`, `HIGH_UV(value = 8)`
  - `poor air above eighty`: AQI 80 → boş; AQI 81 → `POOR_AIR(81)`
  - `daily alert once per local day`: `lastSent[HEAT]` aynı gün 08:00 → boş; önceki gün 23:00 → uyarı
  - `quiet hours use the forecast place offset`: `nowMillis` 20:30 UTC ve `utcOffsetSeconds = 3 * 3600` (yerel saat 23:30) → boş; aynı an `utcOffsetSeconds = 0` ile → uyarı
  - `disabled types are ignored`: `enabled = setOf(HEAT)` iken yağmur koşulu var → yalnızca HEAT
- [ ] **Step 2: `WeatherAlerts.kt`'yi yaz.** Yukarıdaki kurallara göre `WeatherAlertEvaluator`.
- [ ] **Step 3: Tercihleri ekle.** `enabledAlerts` için `stringSetPreferencesKey("enabled_alerts")` kullanılır; bilinmeyen adlar atılır, iki kurulum yerine de eklenir. Son gönderimler için `stringPreferencesKey("alert_last_sent_json")` kullanılır ve `Map<String, Long>` olarak saklanır.
- [ ] **Step 4: `WeatherAlertNotifier`'ı yaz.**
  - Kanal: id `"weather_alerts"`, ad `notification_channel_alerts` "Weather alerts" / "Hava uyarıları", `IMPORTANCE_DEFAULT`. `SkyLayerApp.onCreate`'te değil, `show` içinde tembel olarak oluşturulur.
  - Bildirim id'si `1000 + type.ordinal`. `ic_stat_weather` ikonu kullanılır.
  - Dokunma `MainActivity` için `PendingIntent.FLAG_IMMUTABLE` ile açılır; `setAutoCancel(true)`.
  - `canNotify()` = `NotificationManagerCompat.from(context).areNotificationsEnabled()`. Kanal kapalıysa da false döner.
  - Metinler (başlık / gövde, en / tr). Sıcaklıklar `UnitFormat.temperature` ile kullanıcının birimine çevrilir, saat yerel `HH:mm` biçimindedir:
    - RAIN_SOON: "Rain soon" / "Yağmur yaklaşıyor" — "%1$d%% chance of rain around %2$s" / "%2$s civarında %%%1$d yağış ihtimali"
    - FROST: "Frost expected" / "Don bekleniyor" — "Down to %1$s in the next 12 hours" / "Önümüzdeki 12 saatte %1$s'ye kadar düşecek"
    - HEAT: "Hot weather" / "Sıcak hava" — "Up to %1$s in the next 12 hours" / "Önümüzdeki 12 saatte %1$s'ye kadar çıkacak"
    - HIGH_UV: "High UV" / "Yüksek UV" — "UV index up to %1$d today" / "Bugün UV indeksi %1$d'e kadar çıkacak"
    - POOR_AIR: "Poor air quality" / "Kötü hava kalitesi" — "European AQI %1$d" / "Avrupa AQI %1$d"
- [ ] **Step 5: Worker'ı bağla.** `WeatherSyncWorker.doWork`:
  - Erken çıkış koşuluna `&& !(settings.enabledAlerts.isNotEmpty() && notifier.canNotify())` eklenir; ayarlar `container.preferences.snapshotFlow.first()` ile okunur.
  - Başarılı `refreshWeather`'dan sonra `forecastFlow.first()` null değilse `WeatherAlertEvaluator.evaluate(...)` çalışır. Sonuç boş değilse `notifier.show(...)` ve `markAlertsSent(types, now)` çağrılır.
  - Notifier, `SkyLayerContainer.alertNotifier` olarak açılır.
- [ ] **Step 6: Ayarlara ekle.** Ayarlar sayfasına `HorizontalDivider` ile ayrılmış bir "Alerts" / "Uyarılar" (`settings_alerts_title`) bölümü eklenir. Her tip için bir `Switch` satırı vardır ve başlıkları bildirim başlıklarıyla aynıdır. Açıklama metni (`settings_alerts_desc`) "Checked on each background sync for the current location. No alerts between 22:00 and 07:00." / "Her arka plan senkronizasyonunda mevcut konum için kontrol edilir. 22:00–07:00 arası uyarı gönderilmez." olur.
  - Bir anahtar açıldığında, API 33 ve üstünde izin verilmemişse `onRequestNotificationPermission()` çağrılır. Bu callback `SkyLayerSheetHost` üzerinden `MainActivity`'deki yeni `notificationPermissionLauncher` (`RequestPermission`, `Manifest.permission.POST_NOTIFICATIONS`) ile bağlanır.
  - İzin reddedilirse anahtar açık kalır ve altında `settings_alerts_blocked` "Notifications are off for SkyLayer" / "SkyLayer bildirimleri kapalı" yazısı ile mevcut `openAppSettings()`'i açan bir `TextButton` görünür. Görünürlük `StudioTransientState.canNotify` alanına bağlıdır; bu alan `refreshPermissionState()` içinde güncellenir.
- [ ] **Step 7: Commit**

```bash
git add -A app/src
git commit -m "feat(alerts): notify about rain, frost, heat, UV and poor air"
```

---

### Task 7: Gizlilik

**Files:**
- Modify: `README.md` (`## Building`'den önce `## Privacy` bölümü)
- Create: `app/src/main/java/com/savsir/skylayer/ui/sheets/PrivacyBottomSheet.kt`
- Modify: `app/src/main/java/com/savsir/skylayer/ui/studio/StudioViewModel.kt` (`StudioSheet.PRIVACY`), `ui/studio/SkyLayerSheetHost.kt`, `ui/sheets/SettingsBottomSheet.kt`

**Interfaces:**
- Produces: `StudioSheet.PRIVACY`, `fun PrivacyBottomSheet(onDismiss: () -> Unit)` (Composable)

İçerik README'de ve uygulamada aynıdır; uygulamada en ve tr string kaynaklarından gelir:
- **Sunucuya ne gider?**
  - Open-Meteo (`api.open-meteo.com`, `air-quality-api.open-meteo.com`): mevcut ve kayıtlı konumların koordinatları
  - Open-Meteo Geocoding (`geocoding-api.open-meteo.com`): şehir aramasında yazılan metin
  - OpenWeatherMap (`api.openweathermap.org`): yalnızca seçilirse, koordinatlar ve kullanıcının API anahtarı

  Hesap, reklam, analitik ya da crash raporlama yok.
- **Konum:** Kaba konum Google Play hizmetlerinin Fused Location sağlayıcısından gelir; şehir adı sistemin `Geocoder`'ından gelir (cihazına göre çevrimiçi bir hizmet kullanabilir). Arka plan konumu, uygulama kapalıyken duvar kâğıdı, widget ve uyarıların güncellenmesi içindir.
- **Cihazda kalanlar:** Duvar kâğıdı, özne maskesi (ML Kit cihazda çalışır; modeli Google Play hizmetleri indirir), ayarlar, kayıtlı konumlar ve hava önbelleği. `allowBackup="false"` olduğu için bunlar yedeklenmez.
- **İzinler ve nedenleri:**
  - `INTERNET`, `ACCESS_NETWORK_STATE`: veri alma ve çevrimdışı göstergesi
  - `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`: konum
  - `POST_NOTIFICATIONS`: uyarılar
  - `RECEIVE_BOOT_COMPLETED`, `SET_WALLPAPER`: Shizuku kilit ekranı
  - Shizuku isteğe bağlıdır.

- [ ] **Step 1: README'ye `## Privacy` bölümünü yaz.** Bölüm yukarıdaki maddeleri İngilizce olarak içerir. Kaynak koddaki gerçek uç noktalar `grep -rn "https://" app/src/main/java` ile, izinler `AndroidManifest.xml` ile karşılaştırılarak kontrol edilir; listede olmayan bir uç nokta varsa o da eklenir.
- [ ] **Step 2: `PrivacyBottomSheet`'i yaz.** Kaydırılabilir bir `ModalBottomSheet`, başlığı `sheet_privacy_title` "Privacy" / "Gizlilik". Dört bölüm başlığı ve madde metni string kaynaklarından gelir (`privacy_servers_title`, `privacy_servers_body`, `privacy_location_title`, `privacy_location_body`, `privacy_device_title`, `privacy_device_body`, `privacy_permissions_title`, `privacy_permissions_body`). Sayfa altta bir "Close" butonuyla kapanır. Sayfa, Ayarlar'ın en altında, Kapat butonunun üstünde `Icons.Rounded.Shield` ikonlu bir `ListItem` ("Privacy" / "Gizlilik") ile açılır.
- [ ] **Step 3: Commit**

```bash
git add README.md app/src
git commit -m "docs(privacy): explain what data leaves the device and why"
```
