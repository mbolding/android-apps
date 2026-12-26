# mbRadio: developer notes

An internet radio player with a fixed station list and SomaFM's channels. Package `com.markbolding.mbradio`. Files: `PlaybackService.kt` (Media3 MediaSessionService owning the ExoPlayer, a copy of mbSoma's), `Reconnect.kt`, `SleepTimer.kt`, `Soma.kt` (SomaFM's channels, tracks and streams) and `MainActivity.kt` (station list, controller, UI). Media3 1.5.1 (`media3-exoplayer`, `media3-exoplayer-hls`, `media3-session`). AGP 9.5.3 / Gradle 9.6.0.

## Choices Mark made (2026-12-12)
- The list is fixed in the app. No editing on the phone, no sync with a web page, no Radio Browser search.
- Radio Garden and Radiooooo (map sites, not streams) are left out. Oroko Radio is left out: it went on indefinite hiatus in April 2026.

Merging mbSoma in (2026-12-26):
- One app instead of two, as simple to look at as before, and no long lists. He picked three words, ★ / radio / soma, over two words with separate favorites.

## Stations
All URLs were checked from the Mac on 2026-12-12. To add one, add a `Station` to `STATIONS` and, if it's a new group, to `GROUPS`.

| Station | Stream | Titles |
|---|---|---|
| Radio Swiss Classic | `stream.srg-ssr.ch/srgssr/rsc_de/aac/96` (AAC 96k) | none |
| WQXR | `stream.wqxr.org/wqxr` (MP3) | ICY |
| BBC Radio 3 | BBC worldwide HLS on akamaized.net, 96k (`hls = true`) | none |
| Worldwide FM | `worldwide-fm.radiocult.fm/stream` (MP3 320k) | ICY |
| FIP | `icecast.radiofrance.fr/fip-hifi.aac` | none |
| NTS 1, NTS 2 | `stream-relay-geo.ntslive.net/stream`, `/stream2` | NTS live API |
| Kiosk Radio | `kioskradiobxl.out.airtime.pro/kioskradiobxl_b` (AAC) | ICY |
| Radio Alhara | `stream.radioalhara.net/ra` (MP3) | ICY |
| Tsubaki FM | Mixlr, `edge.mixlr.com/channel/vgmet`, only live during shows | ICY |
| Ambient Sleeping Pill | `radio.stereoscenic.com/asp-h` (MP3) | ICY |
| tilde.radio | `azuracast.tilderadio.org/listen/tilderadio/320k.mp3` | ICY |
| Vintage ROKiT (5) | `http://streamingNN.liveboxstream.uk:PORT/stream` | ICY |

- **Swiss Classic:** the older `/m/rsc_de/aacp_96` address redirects from HTTPS to plain HTTP, which ExoPlayer refuses (302 error on the phone). The `/srgssr/` address redirects HTTPS to HTTPS and plays.
- **BBC:** the `ww` (worldwide) pool plays outside the UK. The UK-only pools need a UK IP. BBC changes these URLs from time to time; if Radio 3 stops, look for the current `as-hls-ww-live` address.
- **Vintage ROKiT** (rokradio.com) has 17 channels. Its page lists them by IP and port (`data-stream="149.255.60.195:8256"`). The IPs map to hostnames: .193 is streaming04, .194 is streaming05, .195 is streaming06. They only speak plain HTTP, so `res/xml/network_security_config.xml` allows cleartext for `liveboxstream.uk` and nothing else.
- **NTS:** `https://www.nts.live/api/v2/live` returns `results[]` with `channel_name` ("1"/"2") and `now.broadcast_title`. Polled every minute, only while an NTS channel is the one shown.
- **ICY:** ExoPlayer reads ICY metadata by itself, so `mediaMetadata.title` changes to "Artist - Title" and `PlayerUi.sync` shows it in place of the station name.
- **tilde.radio** also has a now-playing API (`azuracast.tilderadio.org/api/nowplaying/1`), unused since its stream sends ICY titles.

## Behaviour
- Rows: ★ Favorites first (when there are any), then each group in `GROUPS` order, without repeating favorites. Favorites are saved in prefs (`mbradio`, `favorites`), with `last` (the last station, shown but not auto-played) and `theme`.
- Player errors are turned into plain words: a bad HTTP status means the station is probably off air (Tsubaki between shows), a connection failure means check the network.
- **Reconnecting** (`Reconnect.kt`): Media3's load error policy, plus a player listener. Once a stream has played, a lost connection is retried up to 120 times, at most 5 s apart, inside the player, so it stays buffering. That matters: an error would make the player idle, which drops the foreground service and the wake lock. A server that answers with an error gets 12 tries. A stream that ends, or falls behind a live window, is started over, at most 5 times a minute.
- **Sleep timer** (`SleepTimer.kt`): owned by the playback service, so it survives swiping the app away. It ends with the service.
- Everything else (audio focus, noisy pause, WAKE_MODE_NETWORK) is as in mbSoma, and `Reconnect.kt` and `SleepTimer.kt` are the same in both apps.

- **From mbHome:** the activity takes `com.markbolding.action.PLAY` with a `query` extra. `findStation` ranks names first, then place and group. It waits up to 20 s for the player, then gives up, so music never starts late by surprise. Any app can send it, but it can only pick a station from the list.
- **mbHome's extra:** `list` = `soma` means a SomaFM channel, and without a `query` it only opens that list. A `radio` name that fits no station is tried on SomaFM.

## SomaFM
- Channels: `https://api.somafm.com/channels.json`; recent tracks: `https://somafm.com/songs/{id}.json`. mbSoma's notes describe the fields. Streams: AAC highest, then MP3 highest, from the first `FileN=` line of the `.pls`.
- Channels are fetched every 2 minutes and tracks every 30 seconds, only while the app is on screen and shows something from SomaFM. The channel list is cached in prefs (`channels`).
- A channel's id has `soma:` in front (`soma:groovesalad`) wherever it sits beside station ids: the player's media id, `favorites` and `last`. mbSoma's own prefs (`pixelsoma`) have the bare id.
- The busiest eight are picked when the list opens and keep their order, so rows don't move under your finger.
- The words are a sticky header, item 2 of the list. `show()` relies on that index.

## Ideas
- Show NTS's next show, or Radio Swiss Classic's and FIP's now-playing from their own sites.
- Station logos as lock-screen artwork.
