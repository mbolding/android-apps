# mbSoma: developer notes

**Archived 2026-12-26** at Mark's request, after mbRadio took in SomaFM: kept here whole, left out of `tools/build.sh` and `tools/make_icons.py` unless named. It still builds with `tools/build.sh archive/mbSoma`. mbHome's `soma` command now goes to mbRadio.

A SomaFM player. Package `com.markbolding.pixelsoma`. Files: `PlaybackService.kt` (Media3 MediaSessionService owning the ExoPlayer), `Reconnect.kt`, `SleepTimer.kt` and `MainActivity.kt` (data, controller, UI). Media3 1.5.1 (`media3-exoplayer`, `media3-session`). AGP 9.5.3 / Gradle 9.6.0.

## SomaFM data
- Channels: `https://api.somafm.com/channels.json` → `{channels:[{id, title, description, dj, genre ("a|b"), image, largeimage, xlimage, listeners (string), lastPlaying, playlists:[{url (.pls), format (mp3/aac/aacp), quality (highest/high/low)}]}]}`.
- Recent tracks: `https://somafm.com/songs/{id}.json` → `{songs:[{title, artist, album, albumart, date (unix seconds as text)}]}`.
- Streams: AAC highest, then MP3 highest; fetch the `.pls` and play its first `FileN=` URL. ExoPlayer reads ICY metadata, so the live "Artist - Title" replaces the station title.

## Behaviour
- Channel list cached in prefs, refreshed every 2 minutes, favourites (★) first, then alphabetical. Each row has a listener-count bar scaled to the busiest channel and the last track.
- Now playing: title, genre, DJ, live track, ▶ play / ■ stop (stop, so play always rejoins live), sleep timer (off/15/30/60/90 min), last 8 tracks, and a link to somafm.com/support (SomaFM is listener-supported).
- The service holds audio focus, pauses when headphones come out, uses WAKE_MODE_NETWORK, and gets the notification, lock-screen artwork and headset controls from Media3.
- **From mbHome:** the activity takes `com.markbolding.action.PLAY` with a `query` extra. `findChannel` ranks names first, then genre. It waits up to 20 s for the player and channel list, then gives up, so music never starts late by surprise. Any app can send it, but it can only pick a channel from the list.
- **Reconnecting** (`Reconnect.kt`): Media3's load error policy, plus a player listener. Once a stream has played, a lost connection is retried up to 120 times, at most 5 s apart, inside the player, so it stays buffering. That matters: an error would make the player idle, which drops the foreground service and the wake lock. A server that answers with an error gets 12 tries. A stream that ends, or falls behind a live window, is started over, at most 5 times a minute.
- **Sleep timer** (`SleepTimer.kt`): owned by the playback service, so it survives swiping the app away. It ends with the service.
