# mbRadio

Internet radio in the same paper-and-ink style as the other apps: a hand-picked list of stations, and all of SomaFM. The player and sleep timer stay at the top, and three words below them choose the list:

- **★** is everything you've starred, from both lists. The app opens here once you've starred something.
- **radio** is the hand-picked stations.
- **soma** is SomaFM, listener-supported radio from San Francisco: the eight busiest channels right now, with a bar for how many are listening, and the rest behind **all channels**.

Changing the list doesn't change what's playing.

- **Stations** under radio, grouped by kind:
  - **Classical:** Radio Swiss Classic, WQXR, BBC Radio 3
  - **Eclectic:** Worldwide FM, FIP, NTS 1, NTS 2, Kiosk Radio
  - **Regional:** Radio Alhara, Tsubaki FM (live only during its shows)
  - **Niche:** Ambient Sleeping Pill, tilde.radio
  - **Old time radio:** five Vintage ROKiT channels, 1940s Radio, Comedy Gold, Mystery Radio, Science Fiction and Jazz Central
- **Favorites:** tap ☆ next to a station or channel to put it on the ★ list. One you unstar there stays until you leave the list, in case it was a slip.
- **Now playing:** the station, where it's from, and the live track or show title when the station sends one. NTS sends no titles in the stream, so the app asks NTS's live schedule which show is on. For SomaFM, **recently played ▸** unfolds the last eight tracks.
- **Controls everywhere:** the media notification, lock screen, Bluetooth headsets and car controls all work. It pauses for calls and when headphones come out, and keeps Wi-Fi awake while streaming.
- **Stop, not pause:** it's live radio, so ▶ always rejoins the stream live.
- **From mbHome:** type `radio fip` or `soma groove` and it opens here on that list, playing the station that fits best. `soma` alone opens the SomaFM list.
- **Dropped connections:** if the stream drops out, it keeps trying for ten minutes or so and carries on live when the connection is back.
- **Sleep timer:** 15, 30, 60 or 90 minutes, which keeps going with the screen off, and after the app is swiped away.
- **website ↗** opens the station's own site.

The radio list is fixed in the app, so there's nothing to set up. To change it, edit `STATIONS` in `MainActivity.kt`.

Permissions: INTERNET, FOREGROUND_SERVICE and FOREGROUND_SERVICE_MEDIA_PLAYBACK, WAKE_LOCK. Dependencies: Media3 `media3-exoplayer`, `media3-exoplayer-hls` (for BBC Radio 3) and `media3-session` 1.5.1.
