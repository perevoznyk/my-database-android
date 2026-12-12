# My Database (com.serhiy.mydb)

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

## Code map (package com.serhiy.mydb)
* `MainActivity.kt` – activity, theme, navigation (state survives rotation / resizing / process death)
* `HomeScreen.kt`, `TableEditorScreen.kt`, `RecordsScreen.kt`, `FormScreen.kt` – screens
* `Components.kt` – shared UI (icons, thumbnails with background loading, adaptive layout helpers)
* `Db.kt` – SQLite storage and migrations; `Csv.kt`, `Images.kt`, `Actions.kt` – CSV, photos, share/print/clipboard
