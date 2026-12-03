# PixelLog

Shows any of the phone's sensors live and records them to CSV, including with the screen off.

## Live tab
Each picked sensor gets a block: its short id, units and measured rate, then one sparkline per value (x, y, z, and so on) with the current number beside it. All of a sensor's values share one scale, so they compare directly, and the scale is printed under them. The pressure block also shows altitude by the standard atmosphere. The plots show about the last 10 seconds at up to 30 points a second; the CSV gets every sample.

## Sensors tab
Every streaming sensor on the phone, with its maker, units, top rate, range, resolution and power draw. Tap to pick or drop it. The first launch picks the accelerometer, gyroscope, magnetometer, barometer and light sensor. Wake-up variants (marked `_wakeup`) are listed after the plain ones. One-shot and gesture sensors (significant motion, pick-up and similar) aren't listed, because they don't stream.

## Rate
`1`, `10`, `50`, `200` Hz or `max`, requested for every picked sensor. Sensors may run a bit faster or slower than asked, and the Live tab shows what each one actually delivers. Above 200 Hz uses the HIGH_SAMPLING_RATE_SENSORS permission.

## Recording
- **● record csv** asks where to save, then records every event from the picked sensors until **■ stop**.
- **mark** writes a numbered marker row at that moment, for noting events during an experiment.
- Recording keeps going with the screen off or the app in the background: a foreground service shows a "PixelLog is recording" notification, and a partial wake lock keeps the CPU taking sensor events. Sensors and rate can't be changed while recording.

## CSV format
Comment lines starting with `#` describe the phone, start time, requested rate and each sensor (name, maker, units, what each value means, range, resolution). Then comes the header row `t_s,sensor,accuracy,v1,v2,...,v16` and one row per sensor event, ending after that sensor's last value:

```
0.004812,accelerometer,3,0.0383,9.7954,0.2442
0.005110,gyroscope,3,-0.0012,0.0007,0.0004
1.250000,mark,,1
```

`t_s` is seconds since the recording started, from the sensor's own event timestamp. Marker rows have `mark` as the sensor and the marker number in `v1`.

In Python: `df = pd.read_csv(path, comment="#")`, then `df[df.sensor == "accelerometer"]` for one sensor.

## Permissions
HIGH_SAMPLING_RATE_SENSORS, FOREGROUND_SERVICE and FOREGROUND_SERVICE_SPECIAL_USE, WAKE_LOCK, and POST_NOTIFICATIONS (asked once, so the recording notification is visible). No location, no storage permission: files go wherever you pick in the save dialog.
