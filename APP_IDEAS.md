# App ideas for the Pixel 6 Pro

The build order for the experiment phone, with what each app needs and where the catches are. All of them use the same style as the finished apps: Kotlin with Jetpack Compose, the Tufte paper-and-ink look with a light/dark toggle, an icon from `tools/make_icons.py`, and a folder in this repo. Names are working titles.

## Done

- **PixelGauss:** magnetometer gaussmeter with tare, preset scales, sparklines, a selectable vector view and CSV logging
- **PhonePad:** Bluetooth macro keyboard with 12 labeled, editable keys
- **PixelInfo:** live and static spec sheet for the phone
- **PixelLog:** any sensors as live small multiples, CSV recording with markers that keeps going with the screen off (2026-12-03)
- **PixelSoma:** SomaFM player with background playback, live track titles, recent tracks, favorites and a sleep timer (2026-12-03)
- **PixelAir:** Wi-Fi with channel charts, Bluetooth LE scanner, NFC reader, cell towers (2026-12-03)
- **PixelClock:** desk clock with a full-screen desk mode, Time Timer style dial timer, stopwatch with laps (2026-12-03), plus a home-screen dial timer widget (2026-12-04)
- **PixelHome:** minimal text launcher with pinned apps and type-to-search (2026-12-04), plus acme-style commands (written 2026-12-04, being tested)
- **PixelNotes:** Newton-style notepad with on-device handwriting recognition (ML Kit Digital Ink), scrub to erase and Assist (written 2026-12-04, being tested). The first step of PixelML.
- **PixelCal:** read-only calendar viewer with day, week, month and year views in the paper-and-ink style, from the calendars synced to the phone (2026-12-05)
- **PixelDrawer:** port of the Mac's Text Drawer widget (my_web_clocks): text from the Share sheet, a Quick Settings tile or a drop kept as cards, plus a home-screen widget (written 2026-12-05, being tested)
- **PixelGopher:** port of the Mac's Gopher Browser (my_web_clocks): gopher, Gemini, Spartan, finger and anonymous FTP, with bookmarks, history and start pages; everything but telnet (written 2026-12-05, being tested)

## Next, in order

### 1. PixelML: first steps in machine learning (medium, can grow)
- Start with Google's ML Kit, using ready-made on-device models: live text recognition, barcodes, object detection and labeling, face and pose detection, translation
- Then MediaPipe: hand tracking and gesture recognition, which could drive PhonePad keys with hand gestures
- Later: a small language model running fully on the phone (a 1-billion-parameter Gemma, for example), which the 12 GB of RAM allows
- Catch: apps can't program the Tensor TPU directly, so models run on the CPU or the Mali GPU (LiteRT)

### 2. PixelCam: network webcam (medium)
- For a plain USB webcam, no app is needed. Android's built-in mode works on this phone: plug it in, open USB preferences from the notification, choose Webcam.
- The app adds what the built-in mode can't: streaming over Wi-Fi or Tailscale to a browser or OBS, the 4× telephoto lens, time-lapse, and a remote camera you can check from anywhere (like `pi-zero-webcam`)
- Catch: an app can't use the built-in USB webcam path, because only Android's own system app has access to it

## Later, or add-ons to existing apps

- **Wired PhonePad through CLUE 2:** PhonePad sends keys over Bluetooth LE to the CLUE, which types them into the computer over USB. That needs no pairing or software on the computer.
- **PixelGauss for the MRI 5 gauss line:** log field strength along a walked path, with a beep at a set threshold
- **PixelLog extras:** an FFT view of vibration, derived channels (|a|, pitch and roll, altitude) and logging nearby sensors from a CLUE over Bluetooth
- **PhonePad gestures:** trigger keys with hand gestures from PixelML
- **PixelClock extras:** several timers at once, alarms, world clocks
- **More Plan 9:** serve the phone as files over 9P (sensors, battery, notify, clipboard), mountable from claudebox and the Macs; a plumber for shared text
- **PixelNotes extras:** Newton shape cleanup (taken out for now), word-level scrub, beaming notes between phones
- **Replicants on PixelHome** (from BeOS): live pieces of the other apps on the home screen, such as PixelClock's timer wedge, SomaFM's current track or a PixelLog sparkline
- **Shared code:** once there are five or more apps, move the common theme, sparkline and CSV code into a shared library module
