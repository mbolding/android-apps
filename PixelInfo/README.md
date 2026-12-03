# PixelInfo

A spec sheet for the phone it runs on, in the same paper-and-ink style as the other apps. Everything is read from Android's own APIs, so it describes whatever phone it's installed on.

- **Now** (updates every second, with two-minute sparklines): battery level, charging state, current in or out, battery temperature, voltage, estimated full capacity from the charge counter, charge cycles, health, thermal status and headroom, free memory, per-core CPU speeds, network type and link speed, uptime.
- **Identity:** model, maker, codename, device name.
- **Hardware:** chip, CPU clusters and their top speeds, ABIs, RAM, storage, OpenGL ES and Vulkan versions, sensor count.
- **Display:** native and current resolution, refresh rates, approximate size, density, HDR formats, wide color.
- **Cameras:** every logical and physical camera with megapixels, 35 mm equivalent focal length and aperture.
- **Radios and features:** Wi-Fi bands and standards, Bluetooth LE, ultra-wideband, NFC, cellular, Wi-Fi Aware and RTT, fingerprint and face unlock, StrongBox, USB host, barometer.
- **Software:** Android version and API level, security patch and its age, build, fingerprint, kernel, bootloader, baseband, boot count.

**copy** puts the whole report on the clipboard as plain text.

Needs no runtime permissions. The only permissions are ACCESS_NETWORK_STATE and ACCESS_WIFI_STATE, which are granted automatically and don't include location or the Wi-Fi network name. CPU speeds come from `/sys/devices/system/cpu`, which some Android versions don't let apps read; the app says so if that happens.
