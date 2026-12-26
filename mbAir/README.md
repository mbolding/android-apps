# mbAir

Explores the radio environment around the phone: Wi-Fi networks, Bluetooth devices, NFC tags and cell towers, one tab each. Only the visible tab scans, and only while the app is on screen.

## Wi-Fi
- Every network in range with its signal in dBm, band, channel, channel width, Wi-Fi standard (4, 5, 6, 7) and security (open, WPA2, WPA3, enterprise...). The network this phone is on is marked in red.
- A channel chart for each band (2.4, 5, 6 GHz) in the classic Wi-Fi analyzer style: each network is a trapezoid as wide as its channel and as tall as its signal, so crowded channels are obvious. The strongest few are labeled.
- Scans every 30 seconds. Android allows an app only 4 Wi-Fi scans per 2 minutes, so results can be up to a couple of minutes old, and the line at the top counts how old; turning off **Wi-Fi scan throttling** in Developer options removes the limit.

## Bluetooth
- A live Bluetooth LE scan: every device heard in the last 2 minutes, strongest first, with a signal sparkline.
- Names the maker from the advertisement (Apple, Google, Microsoft, Samsung, Garmin, Adafruit...), Apple's message types (Find My / AirTag, AirPods, Handoff, AirPlay, nearby iPhone or Mac...), and common services (Fast Pair, Tile, Eddystone, heart rate, battery, keyboard, and the Nordic UART service that Bluefruit and CircuitPython BLE boards use).
- Many devices change their address every few minutes for privacy, so the same phone or tag can appear more than once.

## NFC
- While the tab is open, the phone reads any tag held against its back and shows its type, ID, technologies (NFC-A/B/F/V, ISO-DEP, MIFARE Classic or Ultralight) and any NDEF records: links, text, app launchers, MIME data.
- Bank and transit cards only show their chip type and announced ID (often random); no card data is read.

## Cell
- The operator and SIM, then every cell the modem reports, serving cell first: technology (2G to 5G NR), bands, identifiers (MCC-MNC, TAC/LAC, cell ID, PCI, channel numbers) and signal (RSRP, RSRQ, SNR, level).
- A sparkline of the serving cell's signal over the last 5 minutes.
- Needs a SIM for useful results.

## Permissions
Location (Android counts nearby Wi-Fi networks and cell towers as location data, and requires location to be turned on for Wi-Fi and cell results), Nearby devices (Bluetooth scanning), NFC. Nothing is sent anywhere.
