# mbSoma

A SomaFM player in the same paper-and-ink style as the other apps. SomaFM is listener-supported, commercial-free internet radio from San Francisco; the app links to its support page.

- **Channels:** SomaFM's full channel list from its public `channels.json`, refreshed every two minutes. Each row shows the description, the last track played and the number of listeners right now as a number and a small bar. Tap ☆ to make a channel a favorite; favorites sort to the top, then alphabetical.
- **Playing:** tap a channel. The app picks the highest-quality AAC stream (MP3 if there's no AAC), reads the stream address out of SomaFM's `.pls` playlist, and plays it with Media3 ExoPlayer in a background media service.
- **Now playing:** the live track title from the stream's own metadata, the channel's genre and DJ, and the last eight tracks with how long ago they played, from SomaFM's per-channel song list (refreshed every 30 seconds).
- **Controls everywhere:** the standard media notification, lock screen (with channel artwork), Bluetooth headsets and car controls all work through the media session. It pauses for calls and when headphones are unplugged, and keeps Wi-Fi awake while streaming.
- **Stop, not pause:** it's live radio, so ▶ always rejoins the stream live instead of resuming from a stale buffer.
- **From mbHome:** type `soma groove` and it opens here, playing the channel that fits best.
- **Dropped connections:** if the stream drops out, it keeps trying for ten minutes or so and carries on live when the connection is back.
- **Sleep timer:** 15, 30, 60 or 90 minutes. It keeps going with the screen off, and after the app is swiped away.
- The last channel is remembered (shown, not auto-played) and the channel list is cached for a quick start.

Permissions: INTERNET, FOREGROUND_SERVICE and FOREGROUND_SERVICE_MEDIA_PLAYBACK, WAKE_LOCK. Dependencies: Media3 `media3-exoplayer` and `media3-session` 1.5.1.
