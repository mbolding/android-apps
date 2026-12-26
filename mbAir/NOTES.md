# mbAir: developer notes

Wireless environment explorer with four tabs: Wi-Fi, Bluetooth, NFC, Cell. Only the visible tab scans, and only between onResume and onPause. Package `com.markbolding.pixelair`. Files: `MainActivity.kt` (theme, shared widgets such as Spark and SignalBar, permissions, tabs), `Wifi.kt`, `Ble.kt`, `Nfc.kt`, `Cell.kt`. AGP 9.5.3 / Gradle 9.6.0.

## Tabs
- **Wi-Fi:** `WifiManager.startScan()` every 30 s (deprecated but working; throttled to 4 per 2 min unless "Wi-Fi scan throttling" is off in Developer options), results from SCAN_RESULTS_AVAILABLE plus `scanResults`. Their age is counted from the newest `ScanResult.timestamp`, when it was heard, not when it was read. Each network: SSID, dBm, band, channel, width (`channelWidth`, `centerFreq0` as the centre for 40 MHz and wider), standard (`wifiStandard`), security from the capabilities string. Per-band trapezoid charts (2.4: 2400–2495, 5: 5150–5895, 6: 5925–7125 MHz), height −100 to −30 dBm, width = channel width, the 4 strongest trapezoids labelled: networks sharing a trapezoid share one label ("FTE, Red Mountain +1"), centred above it on a paper halo, kept inside the chart, moved sideways or up until it clears the others, the connected BSSID in red.
- **Bluetooth:** LE scan (`SCAN_MODE_LOW_LATENCY`, no filters). Devices keyed by address with a 60-sample RSSI sparkline; shown dBm is a running average (0.85/0.15); redraw once a second. Order: **first heard** (default), **signal** (re-sorted every 10 s) or **name**; **‖ hold** freezes. Devices heard in the last 2 min. Maker from the first manufacturer-data company ID (Apple 0x004C, Microsoft 0x0006, Google 0x00E0, Samsung 0x0075, Garmin 0x0087, Nordic 0x0059, TI 0x000D, Espressif 0x02E5, Adafruit 0x0822, Ruuvi 0x0499, Amazon 0x0171). Apple's first byte gives the message type (0x02 iBeacon, 0x05 AirDrop, 0x07 AirPods, 0x09 AirPlay, 0x0C Handoff, 0x0F Nearby Action, 0x10 Nearby Info, 0x12 Find My). Named services include Fast Pair, Eddystone, Tile, SmartTag, heart rate, battery, HID and Nordic UART.
- **NFC:** `enableReaderMode` (A/B/F/V) while the tab is open. Shows type guess, UID, techs, NFC-A ATQA/SAK, ISO-DEP historical bytes, MIFARE Classic/Ultralight type, NDEF type, size and records (URI, text, MIME, external, app records). Never sends commands, so no card data is read. Keeps the last 20 reads. MIFARE Classic without NDEF says data may sit in key-protected sectors (don't format a badge).
- **Cell:** `requestCellInfoUpdate` every 5 s, serving cell first: LTE (band, TAC, CI, PCI, EARFCN, RSRP/RSRQ/RSSNR), NR (band, NCI, NR-ARFCN, SS-RSRP/RSRQ/SINR), WCDMA, GSM, operator and SIM names, a 5-minute sparkline of the serving cell.

## Permissions
FINE/COARSE location (Wi-Fi results and cell info; location must be on), BLUETOOTH_SCAN without neverForLocation (so beacons aren't filtered), BLUETOOTH_CONNECT, NFC, ACCESS/CHANGE_WIFI_STATE. Asks on first launch, with "allow", "app settings" and "location settings" actions when something is missing.

## Lessons
- A BLE list sorted by live RSSI is unreadable (±10 dB per packet). Stable order, smoothed RSSI, rare re-sorts, redraw on a clock.
- A clock state read only inside `devices.filter { now - … }` is never read while the list is empty, so the screen never redrew. Read it unconditionally first.
- 125 kHz building badges and HID iCLASS cards don't show up on a phone's 13.56 MHz NFC; that's expected.

## Ideas
Recognise FIDO security keys with one SELECT of the FIDO app ID (non-payment ISO-DEP only); GET_VERSION on NTAG tags to name the chip; write URLs, text or Wi-Fi details to blank tags.
