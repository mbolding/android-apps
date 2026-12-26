# mbRadio

Internet radio from a fixed, hand-picked list of stations, in the same paper-and-ink style as the other apps. mbSoma stays the SomaFM player; mbRadio is everything else.

- **Stations,** grouped by kind:
  - **Classical:** Radio Swiss Classic, WQXR, BBC Radio 3
  - **Eclectic:** Worldwide FM, FIP, NTS 1, NTS 2, Kiosk Radio
  - **Regional:** Radio Alhara, Tsubaki FM (live only during its shows)
  - **Niche:** Ambient Sleeping Pill, tilde.radio
  - **Old time radio:** five Vintage ROKiT channels, 1940s Radio, Comedy Gold, Mystery Radio, Science Fiction and Jazz Central
- **Favorites:** tap ☆ next to a station and it moves to a ★ Favorites section at the top.
- **Now playing:** the station, where it's from, and the live track or show title when the station sends one. NTS sends no titles in the stream, so the app asks NTS's live schedule which show is on.
- **Controls everywhere:** the media notification, lock screen, Bluetooth headsets and car controls all work. It pauses for calls and when headphones come out, and keeps Wi-Fi awake while streaming.
- **Stop, not pause:** it's live radio, so ▶ always rejoins the stream live.
- **From mbHome:** type `radio fip` and it opens here, playing the station that fits best.
- **Dropped connections:** if the stream drops out, it keeps trying for ten minutes or so and carries on live when the connection is back.
- **Sleep timer:** 15, 30, 60 or 90 minutes, which keeps going with the screen off, and after the app is swiped away.
- **Station website ↗** opens the station's own site.

The list is fixed in the app, so there's nothing to set up. To change it, edit `STATIONS` in `MainActivity.kt`.

Permissions: INTERNET, FOREGROUND_SERVICE and FOREGROUND_SERVICE_MEDIA_PLAYBACK, WAKE_LOCK. Dependencies: Media3 `media3-exoplayer`, `media3-exoplayer-hls` (for BBC Radio 3) and `media3-session` 1.5.1.
