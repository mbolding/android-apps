# PixelInfo: developer notes

A live and static spec sheet for the phone. Package `com.markbolding.pixelinfo`, single file `MainActivity.kt`. AGP 9.2.1 / Gradle 9.4.1. Permissions: ACCESS_NETWORK_STATE and ACCESS_WIFI_STATE only (no location).

## Sections
- **Now**, refreshed every second with two-minute sparklines: battery %, status and power source; battery current (`BATTERY_PROPERTY_CURRENT_NOW`, always microamps); temperature; voltage; capacity from the charge counter; cycle count (`android.os.extra.CYCLE_COUNT`); health; thermal status and headroom; free memory; per-cluster CPU speeds from `/sys/devices/system/cpu`; network; uptime.
- **Static:** Identity, Hardware (SoC, CPU clusters, ABIs, RAM, storage, GL/Vulkan, sensor count), Display (modes, refresh rates, size, density, HDR, wide colour), Cameras (logical and physical, MP, 35 mm equivalent, aperture), Radios and features (Wi-Fi bands and standards, BLE, UWB, NFC, biometrics, StrongBox...), Software (version, patch age, build, kernel, bootloader, baseband, boot count).
- **copy** puts a plain-text report on the clipboard.

## Pixel 6 Pro facts it showed
Google Tensor (4 × 1.80 + 2 × 2.25 + 2 × 2.80 GHz), 12 GB RAM, 128 GB, OpenGL ES 3.2, Vulkan 1.4, 39 sensors, 1440 × 3120 at 60/120 Hz with HDR10, HLG and HDR10+, kernel 6.1. Apps see the 50 MP main camera's 12.5 MP binned output, plus a 16 mm ultrawide, a 104 mm (4×) telephoto and an 11 MP front camera.

## Lessons
- Battery current: always read microamps; an earlier µA/mA guessing rule showed 2.5 mA as 2500 mA. Only name a direction while charging or discharging.
- Android 17 reports developer options and USB debugging as off to apps even while debugging is in use, so those rows were removed.
- Under a VPN (Tailscale), use the non-VPN network underneath to get the real Wi-Fi link's band, speed and standard.
- "Face unlock: no" because the camera-based face unlock doesn't declare `android.hardware.biometrics.face`.
