# Weather

An Android app that puts yesterday, today and tomorrow side by side, showing basic weather up to a week in either direction. I dress bassed on whether it's warmer and cooler than yesterday, so it also charts hourly temperatures to compare against yesterday.

<img src="docs/screenshot.png" alt="The app showing Chicago: day cards, hourly temperature chart and rain radar" width="320">

Forecasts come from [Open-Meteo](https://open-meteo.com/), radar from [RainViewer](https://www.rainviewer.com/) and map tiles from OpenStreetMap.

## Requirements

- JDK 17 or newer
- Android SDK with platform 35. Put its path in `local.properties` as `sdk.dir=/path/to/Android/Sdk`, or set `ANDROID_HOME`.
- A phone running Android 8.0 (API 26) or later, with USB debugging enabled

## Install

Connect the phone over USB, then run:

```sh
./gradlew installDebug
```

The app appears as **Weather**. To build an APK without installing it, run `./gradlew assembleDebug`. The file is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Tests

```sh
./gradlew testDebugUnitTest
```
