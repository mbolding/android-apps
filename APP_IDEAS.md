# App ideas for the Pixel 6 Pro

The build order for the experiment phone, with what each app needs and where the catches are. All of them use the same style as the finished apps: Kotlin with Jetpack Compose, the Tufte paper-and-ink look with a light/dark toggle, an icon from `tools/make_icons.py`, and a folder in this repo. Names are working titles.

## Done

- **PixelGauss:** magnetometer gaussmeter with tare, preset scales, sparklines, a selectable vector view and CSV logging
- **PhonePad:** Bluetooth macro keyboard with 12 labeled, editable keys
- **PixelInfo:** live and static spec sheet for the phone
- **PixelLog:** any sensors as live small multiples, CSV recording with markers that keeps going with the screen off (written 2026-12-03, being tested)

## Next, in order

### 1. PixelSoma: SomaFM player (small)
- Channel list from SomaFM's public channel data, with each channel's description, genre and listener count
- Now playing and recent tracks for the current channel
- Playback that keeps going in the background, with lock-screen, notification and Bluetooth headset controls (Media3 ExoPlayer in a MediaSessionService)
- Favorites at the top, and the last channel resumes on launch
- Catches: none really. SomaFM is listener-supported, so link to its donate page.

### 2. PixelAir: wireless environment explorer (medium to large)
- **Wi-Fi:** nearby networks with signal, band, channel, channel width and standard, plus a channel-crowding chart for 2.4, 5 and 6 GHz
- **Bluetooth:** live BLE scan with signal sparklines, maker IDs (Apple, Microsoft, Google, Tile...), beacons and trackers such as AirTags
- **NFC:** tap a tag or card to see its technology, UID and stored NDEF data. Maybe write tags too.
- **Cellular:** the serving and nearby cells with band, signal strength and quality
- **Ultra-wideband:** only shows capability, since ranging needs a second UWB device
- Catches: Wi-Fi and cell scans need the location permission with location turned on. Android allows only 4 Wi-Fi scans per 2 minutes unless "Wi-Fi scan throttling" is turned off in Developer options.

### 3. PixelML: first steps in machine learning (medium, can grow)
- Start with Google's ML Kit, using ready-made on-device models: live text recognition, barcodes, object detection and labeling, face and pose detection, translation
- Then MediaPipe: hand tracking and gesture recognition, which could drive PhonePad keys with hand gestures
- Later: a small language model running fully on the phone (a 1-billion-parameter Gemma, for example), which the 12 GB of RAM allows
- Catch: apps can't program the Tensor TPU directly, so models run on the CPU or the Mali GPU (LiteRT)

### 4. PixelCam: network webcam (medium)
- For a plain USB webcam, no app is needed. Android's built-in mode works on this phone: plug it in, open USB preferences from the notification, choose Webcam.
- The app adds what the built-in mode can't: streaming over Wi-Fi or Tailscale to a browser or OBS, the 4× telephoto lens, time-lapse, and a remote camera you can check from anywhere (like `pi-zero-webcam`)
- Catch: an app can't use the built-in USB webcam path, because only Android's own system app has access to it

## Later, or add-ons to existing apps

- **Wired PhonePad through CLUE 2:** PhonePad sends keys over Bluetooth LE to the CLUE, which types them into the computer over USB. That needs no pairing or software on the computer.
- **PixelGauss for the MRI 5 gauss line:** log field strength along a walked path, with a beep at a set threshold
- **PixelLog extras:** an FFT view of vibration, derived channels (|a|, pitch and roll, altitude) and logging nearby sensors from a CLUE over Bluetooth
- **PhonePad gestures:** trigger keys with hand gestures from PixelML
- **Shared code:** once there are five or more apps, move the common theme, sparkline and CSV code into a shared library module
