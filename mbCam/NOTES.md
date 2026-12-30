# mbCam: developer notes

A network camera: live view, lens switching, stills and time-lapse from a web page the phone serves itself. Package `com.markbolding.mbcam`. AGP 9.5.3 / Gradle 9.6.0. No libraries beyond the usual Compose set.

## Mark's choices
- OK'd before building (2026-12-29): the camera, network access, and running with the screen off, with a password on the page and a notification while the camera is on.
- No sound in the first version.
- 0.2 (2026-12-29): the addresses show only while the page is up. In 0.1 they were always there, and Mark opened one before tapping start.

## Permissions
CAMERA, INTERNET (Android asks for it to listen as well as to connect; mbCam never connects out), FOREGROUND_SERVICE and FOREGROUND_SERVICE_CAMERA, WAKE_LOCK, POST_NOTIFICATIONS. Saving goes through the media store, which needs none.

## Files
- `Eye.kt`: the camera. Plain Camera2 rather than CameraX, because a chosen physical lens and three outputs at once are simpler to ask for directly. `Upright` turns frames.
- `Lapse.kt`: the time-lapse encoder and the MP4 writer.
- `Server.kt`: the web server, sign-in, and who may connect. `Frames` hands the newest frame to watchers.
- `Shots.kt`: saving to and listing from the media store.
- `CamService.kt`: the foreground service that ties them together, the notification, and `Status` for the app's screen.
- `MainActivity.kt`: look block, start and stop, addresses, password, aiming preview.
- `assets/page.html`, `assets/login.html`: the page. No build step, no outside resources.

## How it works
- **The camera is open only when needed.** `Eye.update()` compares what's wanted (a live view, a queued picture) with what's open, and closes 3 s after the last need. A camera foreground service that was started from the screen may reopen the camera later in the background, which is what makes this possible. It can't be started from the background or at boot.
- **Lenses.** The back camera on the Pixel 6 Pro is logical camera 0 with physical cameras 2 (main), 3 (wide) and 4 (4×). `findLenses` names them by focal length over sensor width, relative to the main one, so no ids are hard-coded. The Pixel 10 Pro lists six: 2 (main), 3 (wide) and 4 (5×, really 4.5 by this sum), plus 5, 9 and 6, which are 2× crops of those three. Crops share a focal length with their lens, so only the widest camera of each focal length is kept (0.3). Each session asks for the physical lens with `setPhysicalCameraId`. If the phone refuses, it falls back to `CONTROL_ZOOM_RATIO`, where Android picks the lens and may crop the main one.
- **Three outputs:** 1280 × 720 for the live view, 1920 × 1080 for time-lapse, and the biggest JPEG for stills. Stills use the whole 4:3 sensor, so they show more than the live view.
- **Live view** is motion JPEG (`multipart/x-mixed-replace`), which any browser shows in an `<img>`. Up to about 15 frames a second. A slow watcher skips frames. The page drops the stream when its tab is hidden. A connection stuck in one write for 10 s is cut, so a laptop that vanished doesn't keep the camera on.
- **Pictures wait** for the exposure to settle, at least 1 s and at most 3 s after the lens starts.
- **Time-lapse** frames go straight into an H.264 encoder and its output is appended to `files/lapse/<time>.raw`, a small format of our own. At the end that's written out as an MP4. An MP4 can't be read if the app dies before finishing it, the raw file can, and `rescue()` does so at the next start. If Android takes the encoder away, a new one carries on. Frame intervals of 30 s or less keep the camera open, longer ones let it rest.
- **Upright:** `OrientationEventListener` gives how the phone is held. A time-lapse keeps the turn it started with.

## Security
- Sign-in is a password for a random cookie (HttpOnly, SameSite=Strict), kept in memory, so restarting mbCam signs everyone out, as does changing the password. Everything but the sign-in form needs it. Five wrong tries lock that address out for 30 s.
- POSTs from another site's page are refused by `Origin`.
- `Server.allowed` answers only on Wi-Fi, wired and VPN interfaces and only to private, Tailscale or same-network addresses. That's what keeps it off mobile data.
- Plain HTTP on purpose: a home-made certificate would give a warning on every device. Tailscale covers the encrypted case.
- The password is in the app's private prefs in plain text, since the app shows it. Backup is off.

## Testing
- Emulator: `emulator -camera-back virtualscene`, then `adb forward tcp:18080 tcp:8080` and open `http://localhost:18080`. `adb emu sensor set acceleration 9.8:0:0` turns the phone on its side. The emulator has one lens, so lens switching needs the phone.
- Kill the app mid time-lapse (`adb shell run-as com.markbolding.mbcam kill -9 <pid>`) and start it again to see the rescue.

## Ideas
- Sound, a light switch for the torch, the front camera.
- Motion alerts, or a still every so often to a folder.
- A time stamp in the corner of the live view and time-lapse.
- Basic sign-in or a key in the address, so OBS can use the stream without a browser source.
