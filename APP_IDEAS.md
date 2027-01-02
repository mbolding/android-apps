# App ideas for the Pixel 6 Pro

The build order for the experiment phone, with what each app needs and where the catches are. All of them use the same style as the finished apps: Kotlin with Jetpack Compose, the Tufte paper-and-ink look with a light/dark toggle, an icon from `tools/make_icons.py`, and a folder in this repo. Names are working titles.

## Done

- **mbGauss:** magnetometer gaussmeter with tare, preset scales, sparklines, a selectable vector view and CSV logging
- **mbPad:** Bluetooth macro keyboard with 12 labeled, editable keys
- **mbInfo:** live and static spec sheet for the phone
- **mbLog:** any sensors as live small multiples, CSV recording with markers that keeps going with the screen off (2026-12-03)
- **mbSoma:** SomaFM player with background playback, live track titles, recent tracks, favorites and a sleep timer (2026-12-03, merged into mbRadio and archived 2026-12-26, now in `archive/mbSoma`)
- **mbAir:** Wi-Fi with channel charts, Bluetooth LE scanner, NFC reader, cell towers (2026-12-03)
- **mbClock:** desk clock with a full-screen desk mode, Time Timer style dial timer, stopwatch with laps (2026-12-03), plus a home-screen dial timer widget (2026-12-04)
- **mbHome:** minimal text launcher with pinned apps and type-to-search (2026-12-04), plus acme-style commands (written 2026-12-04, being tested) and commands that reach into mbCapture, mbRadio and mbCal (2026-12-25, being tested)
- **mbCapture:** quick capture, type or dictate a thought, add pictures, and send it to Claude, Craft, Blogger or any app (rewritten 2026-12-25, being tested). It began on 2026-12-04 as mbNotes, a Newton-style notepad with on-device handwriting recognition (ML Kit Digital Ink), the first step of mbML.
- **mbCal:** read-only calendar viewer with day, week, month and year views in the paper-and-ink style, from the calendars synced to the phone (2026-12-05)
- **mbDrawer:** port of the Mac's Text Drawer widget (my_web_clocks): text from the Share sheet, a Quick Settings tile or a drop kept as cards, plus a home-screen widget (written 2026-12-05, being tested)
- **mbGopher:** port of the Mac's Gopher Browser (my_web_clocks): gopher, Gemini, Spartan, finger and anonymous FTP, with bookmarks, history and start pages; everything but telnet (written 2026-12-05, being tested)
- **mbRadio:** internet radio from a fixed list of classical, eclectic, regional, niche and old time radio stations, with favorites, live titles and a sleep timer (written 2026-12-12), and SomaFM's channels too, taking over from mbSoma (2026-12-26)
- **mbSand:** sand, water and mercury toy (GPU material point method physics), pushed with a finger or poured by tilting, plus ink walls (written 2026-12-12, archived 2026-12-25, now in `archive/mbSand`)
- **mbCat:** cat spotter with a live camera view, boxes and confidence from an on-device object detector (MediaPipe, EfficientDet-Lite0), a sightings count and snapshots (written 2026-12-12, being tested). The second step of mbML.
- **mbForecast:** log of the Weather Service's Birmingham forecasts against the airport's readings, with each forecast's usual error, a rain record and the past year built in (written 2026-12-25, being tested)
- **mbYule:** yule log with live simulated flames, made-up crackle, logs that can burn down to embers and sparks when poked (written 2026-12-25, being tested)
- **mbPulp:** EPUB reader with a reading list of old pulp, a native version of the Pulp shelf web page (written 2026-12-26, being tested)
- **mbCam:** network camera you check from a browser, over Wi-Fi or Tailscale, with the wide, main and 4× lenses, stills and time-lapse (written 2026-12-29, being tested). For a plain USB webcam no app is needed: plug the phone in, open USB preferences from the notification and choose Webcam.
- **mbRace:** tilt-steered racing game where the car is a pen and the race leaves a drawing, with rivals, a ghost of your best lap and a daily track (written 2026-12-30, being tested)
- **mbPeople:** contacts page that starts empty and fills with the people you use, with typed commands and the source of every detail; read-only so far, editing comes later (written 2027-01-02, being tested)

## Next, in order

### 1. mbML: first steps in machine learning (medium, can grow)
- Start with Google's ML Kit, using ready-made on-device models: live text recognition, barcodes, object detection and labeling, face and pose detection, translation
- Then MediaPipe: hand tracking and gesture recognition, which could drive mbPad keys with hand gestures
- Later: a small language model running fully on the phone (a 1-billion-parameter Gemma, for example), which the 12 GB of RAM allows
- Catch: apps can't program the Tensor TPU directly, so models run on the CPU or the Mali GPU (LiteRT)

## Later, or add-ons to existing apps

- **Wired mbPad through CLUE 2:** mbPad sends keys over Bluetooth LE to the CLUE, which types them into the computer over USB. That needs no pairing or software on the computer.
- **mbGauss for the MRI 5 gauss line:** log field strength along a walked path, with a beep at a set threshold
- **mbLog extras:** an FFT view of vibration, derived channels (|a|, pitch and roll, altitude) and logging nearby sensors from a CLUE over Bluetooth
- **mbPad gestures:** trigger keys with hand gestures from mbML
- **mbClock extras:** several timers at once, alarms, world clocks
- **More Plan 9:** serve the phone as files over 9P (sensors, battery, notify, clipboard), mountable from claudebox and the Macs; a plumber for shared text
- **mbCapture extras:** a Quick Settings tile or widget to open it
- **Replicants on mbHome** (from BeOS): live pieces of the other apps on the home screen, such as mbClock's timer wedge, SomaFM's current track or a mbLog sparkline
- **Shared code:** once there are five or more apps, move the common theme, sparkline and CSV code into a shared library module
