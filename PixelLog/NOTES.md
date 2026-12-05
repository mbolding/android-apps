# PixelLog: developer notes

Any streaming sensors shown live as small multiples and recorded to CSV, including with the screen off. Package `com.markbolding.pixellog`. Files: `Hub.kt` (sensor engine and CSV writer), `LogService.kt` (foreground service), `MainActivity.kt` (UI). AGP 9.2.1 / Gradle 9.4.1.

## Design
- **Live tab:** one block per picked sensor with its id, units and measured Hz, then a sparkline per value on a shared scale. Pressure adds standard-atmosphere altitude. Plots keep 300 points at up to 30 per second and redraw at about 20 fps, independent of the sensor rate.
- **Sensors tab:** all continuous and on-change sensors (one-shot and special-trigger left out). Defaults: accelerometer, gyroscope, magnetometer, barometer, light (non-wake-up).
- **Rate:** 1, 10, 50, 200 Hz or max, the same for all picked sensors. HIGH_SAMPLING_RATE_SENSORS is in the manifest.
- **Recording:** CSV via the system save dialog, long format, one row per event: `t_s,sensor,accuracy,v1..v16`. `#` comment lines at the top describe the phone, start time, rate and sensors. **mark** writes `t,mark,,N`. `pd.read_csv(path, comment="#")` reads it. Selection and rate lock while recording.
- **Screen-off logging:** a `specialUse` foreground service (the `health` type's prerequisites were uncertain on Android 17) plus a PARTIAL_WAKE_LOCK. Notification icon `ic_stat_log`. POST_NOTIFICATIONS is asked once.
- **Threading:** sensors deliver on a HandlerThread; each Feed keeps volatile ring buffers the UI reads without locks; the CSV writer is guarded by a lock and flushed every second.
- Short unique sensor ids from the type's last segment (`accelerometer`, `light_2`, `gyroscope_wakeup`).

## Testing screen-off logging
Record, tap mark, screen off for a minute, screen on, mark again, stop. Rows between marks 1 and 2 should continue with no gap in t_s.

## Ideas
A Mark button on the recording notification; an FFT view of vibration; derived channels (|a|, pitch and roll, altitude); logging a CLUE's sensors over Bluetooth.
