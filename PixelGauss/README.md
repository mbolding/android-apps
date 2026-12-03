# PixelGauss

A native Android app (Kotlin + Jetpack Compose) for the Pixel 6. It does two things:

- **Gauss tab:** live magnetometer readout in µT and gauss, with X/Y/Z components, a scrolling |B| trace, a tare button that subtracts Earth's field, and CSV logging to any folder you pick.
- **Sensors tab:** every sensor on the phone, with its type, vendor, range, resolution, max sample rate and power draw.

## Build and run

1. Open this folder in Android Studio (File > Open, choose `PixelGauss`). The first Gradle sync downloads Gradle 9.4.1, AGP 9.2.1 and the libraries, so it takes a few minutes.
2. On the Pixel: tap Settings > About phone > Build number 7 times to enable Developer options. Then turn on Developer options > Wireless debugging (or USB debugging if you're plugged in).
3. In Android Studio, use Device Manager > Pair devices using Wi-Fi and scan the QR code shown on the phone under Wireless debugging > Pair device with QR code.
4. Pick the Pixel in the device dropdown and press Run (▶).

From a terminal, once Android Studio has installed the SDK: `./gradlew installDebug`

## CSV format

```
# PixelGauss magnetometer log, started 2026-12-03 07:40:00
# sensor: <name>, raw values in uT (1 G = 100 uT)
t_s,bx_uT,by_uT,bz_uT,b_uT,accuracy
```

Values are always raw, not tared. Accuracy runs from 0 (unreliable) to 3 (high). Android only sends sensor events to the app on screen, so the screen stays on while recording. If you switch away, logging pauses and resumes when you come back.

## Versions

AGP 9.2.1 with built-in Kotlin (no `kotlin-android` plugin), Kotlin compose compiler plugin 2.2.10, Gradle 9.4.1, compileSdk 36, minSdk 31. Android Studio may offer newer library versions, and accepting them is fine.
