# mbClock

A desk clock, a dial timer and a stopwatch, one tab each, in the same paper-and-ink style as the other apps.

## Clock
- Big digits (12 or 24 hour, seconds on or off) or a plain dial with a smooth red second hand.
- The date, the time zone and its UTC offset, UTC now, the day of the year and the ISO week.
- A line for the day from midnight to midnight, with the part already gone in ink and now as a red dot.
- **Desk mode** fills the screen with just the clock and date, hides the status and navigation bars, and keeps the screen on. Tap or swipe back to leave. In dark mode it dims the clock for a bedside or a bench at night, and it moves the clock a few pixels each minute so the OLED screen doesn't burn in. Turn the phone sideways for a bigger clock.
- **Screen: stays on** keeps the screen awake on every tab without going full screen.

## Timer
- A Time Timer style dial: the time left is a red wedge from twelve o'clock that shrinks back toward twelve as it runs.
- Drag around the dial to set a time; letting go starts it. Tap the dial to pause, carry on, or stop it ringing.
- Dials of 5, 15, 60 and 120 minutes. Dragging snaps to 5 seconds, 15 seconds or a minute depending on the dial.
- Presets of 1 to 60 minutes, which pick the smallest dial that holds the time, plus pause, +1 min and reset.
- Typing `timer 5` in mbHome starts it too, in place of any timer already running.
- While it runs, a quiet notification counts down with pause, +1 min and cancel buttons, and the tab title shows the time left when another tab is open.
- When time's up it rings with the phone's alarm sound and vibrates, repeating until stopped (or for 3 minutes), even with the phone locked, asleep or the app closed. **+1 min** on the alert works as a snooze.
- The timer survives the app being closed. If the phone restarts while a timer runs, the timer comes back paused with the time it had left.

## Home-screen widget
- **Dial timer**, in the widget list under mbClock: the same red-wedge dial with the time left under it, light or dark with the phone.
- Tap the dial to start, pause, or stop it ringing; tap the time to open the Timer tab. Set times in the app (drag, presets) and the widget follows.
- While a timer runs, the time counts down every second on its own, and the wedge is redrawn every 5 to 30 seconds depending on the dial. Those redraws never wake the phone, so the widget costs nothing with the screen off and catches up when it comes on.
- Resizable; 2 x 2 to start.

## Stopwatch
- Minutes, seconds and hundredths, timed from when it started, so it keeps going with the app closed and survives a restart.
- Tap the reading (or **start** and **stop**) to start and stop; **lap** marks a split.
- Laps newest first, with each lap's time, the time since start, and a bar for its length. The fastest lap is red, and the lap in progress ticks in grey at the top.
- From two laps on, a small chart of lap times with the mean as a hairline, and the fastest, slowest and mean.

## Permissions
- **Notifications**, asked for the first time you start a timer. Without them the timer can only ring while mbClock is on screen.
- **Exact alarms** (`USE_EXACT_ALARM`), granted at install to clock and timer apps, so a timer rings on the second even in deep sleep.

Nothing is sent anywhere.
