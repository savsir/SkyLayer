# Places header, themed icon and daily summary

## Why
- Tapping the place name opens the places list, but nothing on screen says so, and there is no
  obvious way to add a city.
- The launcher icon has no monochrome layer, so Android 13+ themed icons fall back to the
  full-colour one.
- A morning notification about the day ahead was asked for alongside the existing threshold alerts.

## Decisions
- **Header:** a drop-down arrow next to the place name; an add-place button (`AddLocationAlt`) in
  the top bar that opens the places sheet with its city search focused (`StudioSheet.ADD_PLACE`).
  The page indicator moves below the "Updated" line and follows the Namaz Vakitleri app: the
  current-location page is a `NearMe` arrow while it follows the device (GPS mode), the others are
  dots, and the page in view widens and takes the primary colour.
- **Themed icon:** `ic_launcher_monochrome` draws the same sun, cloud and drops; the sun is at 55 %
  alpha so it stays visible where it sits behind the cloud.
- **Daily summary:** off by default; turned on in Settings > Alerts (07:30 by default, time picker).
  `DailySummaryWorker` is a unique one-time work timed to the chosen minute on the phone's clock;
  each run refreshes the weather (falls back to the stored forecast if it is under 12 h old), posts
  one notification on its own `daily_summary` channel and books the next morning. Runs more than
  3 h late are dropped. Text: today's high/low, the day's weather, and the first hour with a
  chance of rain ≥ 50 % (else the day's highest chance, else "no rain"). Not muted by the alerts'
  22:00–07:00 quiet hours, since the user picks the time.

## Approaches considered
- Daily summary with exact alarms (`AlarmManager`) — on the minute, but needs the exact-alarm
  permission and a receiver; WorkManager is a few minutes late at worst and is already used.
- Folding the summary into `WeatherSyncWorker` — tied to the sync interval, so it could be an hour
  late.

## Not done
- Official warnings: Open-Meteo has no warnings API. Left open until a source is chosen
  (MeteoAlarm covers Turkey and Europe).
