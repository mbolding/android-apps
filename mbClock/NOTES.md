# mbClock: developer notes

Desk clock, dial timer and stopwatch, plus a home-screen dial timer widget (modelled on a dial timer widget Mark likes on his Mac). Package `com.markbolding.pixelclock`. AGP 9.5.3 / Gradle 9.6.0.

## Files
- `MainActivity.kt`: look, tabs (Clock, Timer, Stopwatch), theme toggle, desk mode (hides system bars, keeps the screen on, Back exits), keep-screen-on setting, rings in the app if notifications are off, jumps to the Timer tab when a timer rings.
- `Clock.kt`: ClockSettings (digits or dial, 12/24 h, seconds), DigitalTime, AnalogClock (smooth second hand read only in the draw phase), date lines (zone, UTC offset, UTC now, day of year, ISO week), DayLine (midnight to midnight, now as a red dot), DeskClock (dims in dark mode, 3 dp burn-in shift each minute on a 5 x 5 grid).
- `Timer.kt`: TimerEngine (elapsedRealtime end time saved to prefs, boot-count check pauses it after a restart, `set(ctx, ms, andStart)`, `toggle()`; every save redraws the widget), AlarmManager.setExactAndAllowWhileIdle on ELAPSED_REALTIME_WAKEUP. Time Timer style red wedge from 12 o'clock, faces of 5, 15, 60 and 120 min; drag snaps and starts on release; tap pauses, resumes or stops. Presets 1, 3, 5, 10, 15, 25, 30, 60 min pick the smallest face that fits.
- `Notify.kt`: TimerReceiver (FIRE, STOP, PAUSE, RESUME, ADD, TOGGLE, TICK). The running notification has a countdown chronometer; the "time's up" channel is IMPORTANCE_HIGH with the alarm sound (USAGE_ALARM) and FLAG_INSISTENT, timing out after 3 min.
- `Stopwatch.kt`: start time stored (survives app kill and reboot via a wall-clock rebuild), laps, lap chart (fastest red, mean hairline), lap list newest first with the live lap.
- `Widget.kt`: DialWidgetProvider and DialWidget. RemoteViews with the dial drawn to a 540 px bitmap, a countdown Chronometer while running (base = end + 999 to round up), a TextView otherwise. Tapping the dial sends TOGGLE; tapping the time opens the Timer tab. The wedge redraws on a non-waking ELAPSED_REALTIME alarm every 5 to 30 s. `layout/widget_dial.xml`, `xml/dial_widget_info.xml` (2 x 2, resizable), colours in `values(-night)/widget.xml`.

## Permissions
POST_NOTIFICATIONS (asked on the first timer start), USE_EXACT_ALARM (plus SCHEDULE_EXACT_ALARM for API 32 and below), VIBRATE. No orientation lock, so landscape gives a bigger desk clock.

## Started from mbHome
mbHome's `timer 5` sends `com.markbolding.action.START_TIMER` with an int `seconds` (1 s to 24 h). It opens the Timer tab and starts the smallest dial that fits, replacing the timer that was there. Any app can send it. `AlarmClock.ACTION_SET_TIMER` isn't handled, so other apps' timers still go to the phone's clock app.

## Known quirk
The widget's dial bitmap keeps the old colours after a light/dark switch until its next redraw.

## Ideas
Several timers; alarms; world clocks.
