# My Database (eu.belgium.perevoznyk.mydb)

Personal database app for Android: Kotlin, Jetpack Compose, Material 3.

## Build
* Open this folder in a current stable Android Studio (File > Open) and let Gradle sync.
  Install **Android SDK Platform 37** (Android 17) in SDK Manager if Studio asks for it.
* Toolchain: Android Gradle Plugin 9.5.3 (built-in Kotlin, no `kotlin-android` plugin), Gradle 9.8.2,
  Kotlin 2.4.21, Compose BOM 2026.09.00, JDK 17+ (Studio's bundled JDK is fine).
* compileSdk / targetSdk 37, minSdk 26.
* Versions live in `gradle/libs.versions.toml`.
  If Gradle 9.8.2 gives a problem, 9.6.0 (the default of AGP 9.5) is the safe fallback in
  `gradle/wrapper/gradle-wrapper.properties`.

## Code map (package eu.belgium.perevoznyk.mydb)
* `MainActivity.kt` – activity, theme, navigation (state survives rotation / resizing / process death)
* `HomeScreen.kt`, `TableEditorScreen.kt`, `RecordsScreen.kt`, `FormScreen.kt` – screens
* `Components.kt` – shared UI (icons, thumbnails with background loading, adaptive layout helpers)
* `Db.kt` – SQLite storage and migrations; `Csv.kt`, `Images.kt`, `Actions.kt` – CSV, photos, share/print/clipboard

## Default features
* **JSON backup / restore** (main screen ⋮ menu): everything, including photos and table icons.
  Restore replaces all current data and is all-or-nothing for the database.
* **Table export / import** (table ⋮ menu, also on the main screen): one table with fields, options, colour, icon, records and photos as a `.table.json` file; importing always adds a new table.
* **CSV export / import** per table (table ⋮ menu), **PDF report** per table or for all tables.
* Package / application id: `eu.belgium.perevoznyk.mydb`. Play Store icon: `play_store_icon_512.png`.
* **Main screen groups:** up to 5 favorite tables (star on a table card) and the 5 most recently opened tables are shown above the list of all tables.

## Field types
Text, Note, Number, Price (currency), Selection, Multiple choice, Checkbox, Rating (1-5 stars), Date, Time,
Date + reminder (notification N days before at 09:00), Photo, Photos, Documents (any file up to 10 MB),
Link, Phone, Email, Location (opens the map), Barcode (scan with the Google code scanner).
Photos and documents are stored in the app's private folder and included in JSON backups and table files.
