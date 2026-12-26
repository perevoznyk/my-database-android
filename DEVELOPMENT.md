# Development notes

Package / application id: `eu.belgium.perevoznyk.mydb`  ·  Kotlin, Jetpack Compose, Material 3.

## Build
* Open this folder in a current stable Android Studio (File > Open) and let Gradle sync.
  Install **Android SDK Platform 37** (Android 17) in the SDK Manager if Studio asks for it.
* Toolchain: Android Gradle Plugin 9.5.3 (built-in Kotlin, no `kotlin-android` plugin), Gradle 9.8.2,
  Kotlin 2.4.21, Compose BOM 2026.09.00, JDK 17+ (the JDK bundled with Studio is fine).
* compileSdk / targetSdk 37, minSdk 26.
* All versions are in `gradle/libs.versions.toml`.
  If Gradle 9.8.2 gives a problem, 9.6.0 (the default of AGP 9.5) is a safe fallback in
  `gradle/wrapper/gradle-wrapper.properties`.

## Code map (package `eu.belgium.perevoznyk.mydb`)
| File | Content |
|---|---|
| `MainActivity.kt` | Activity, theme, navigation (state survives rotation, window resizing and process death) |
| `HomeScreen.kt`, `DataScreen.kt`, `SettingsScreen.kt`, `TableEditorScreen.kt`, `RecordsScreen.kt`, `FormScreen.kt` | Screens (`BottomBar.kt` = bottom navigation; it is not shown on the record form and the table editor) |
| `Settings.kt` | App settings in SharedPreferences: theme (system / light / dark) and reminder time |
| `Components.kt` | Shared UI: table icon, thumbnails with background loading, app logo, adaptive layout helpers |
| `Db.kt` | SQLite storage, migrations, field types (`FieldType`) |
| `Backup.kt` | JSON backup / restore and single-table export / import (streamed, photos and documents Base64 encoded) |
| `Csv.kt`, `Pdf.kt`, `Images.kt`, `Actions.kt` | CSV, PDF report, photos and documents, share / print / clipboard / scanner helpers |
| `Reminders.kt` | "Date + reminder" notifications (one inexact alarm for the next due reminder) |

## Notes
* Every value is stored as text; the field type only decides which control is shown (see `FieldType` in `Db.kt`).
* Photos live in `files/img`, documents in `files/docs`, table icons in `files/icons`; only file names are stored in the database.
* **Offline by design:** the app has no `INTERNET` permission. The ML Kit barcode library adds it (and a telemetry transport)
  to the merged manifest, so `AndroidManifest.xml` removes it with `tools:node="remove"`; its usage statistics are then dropped.
  After adding or updating libraries check the merged manifest (Build > Analyze APK) – `INTERNET` must not appear,
  because the README promises that the app cannot send data anywhere.
* Barcode scanning uses the Google code scanner (runs inside Google Play services, no camera permission needed).
* Play Store icon: `docs/images/app-icon.png` (512 × 512).
