# mbCal: developer notes

A read-only calendar viewer: day, week, month and year views of the calendars synced to the phone. Package `com.markbolding.pixelcal`. AGP 9.5.3 / Gradle 9.6.0.

## Mark's choices
- Views: week at a glance, day timeline, month overview, then a year view. View only: editing goes to the Calendar app ("open in Calendar").
- mbCal keeps its own hidden-calendar set and ignores the provider's `visible` flag.

## How it works
- Reads `CalendarContract.Instances` with READ_CALENDAR, so it sees every calendar synced to the phone (Google, Exchange, ...) with repeating events expanded. No sign-in or API key.
- All-day events are stored at UTC midnight and moved to local midnight.
- A ContentObserver on `CalendarContract.CONTENT_URI` (registered in onResume) refreshes when the calendar syncs.
- The time shown (`now`) moves every 30 s, and at once in onResume, since a delay stops counting while the phone sleeps. When the day turns over, the page follows if it was on today.
- Google starts secondary calendars with `sync_events = 0`. The calendar picker marks them "not synced"; tapping one asks for WRITE_CALENDAR, sets `sync_events = 1` and `visible = 1` on that calendar, and calls `ContentResolver.requestSync`. WRITE_CALENDAR is used for nothing else.
- If READ_CALENDAR was refused twice, Android stops asking, so the first screen offers "open mbCal settings".

- mbHome's `cal` command sends `com.markbolding.action.SHOW_DAY` with a `day` extra (2027-01-08). It shows the day without saving day as the usual view. Any app can send it, and all it does is move the page.

## Files
- `Cal.kt`: Ev and CalInfo, `Cal.calendars` / `Cal.events`, time helpers, `layoutDay` (overlapping events in lanes, min 20 min tall), `busySpans`, `bucket` (events by day, fast enough for a year), `turnOnSync`.
- `Views.kt`: DayView (scrolling hours, tinted blocks, "free 1 h 30 m" gaps in 8 to 6, red now-line, opens at the morning or just before now), WeekView (seven columns, hours 7 to 9 stretched to fit, all-day row), MonthView (busy-hours bar plus titles per day), YearView (3 × 4 small months, day squares shaded by hours booked, red tick for all-day events, key at the bottom). All drawn on Canvas with `rememberTextMeasurer`.
- `MainActivity.kt`: look, permission screen, header (title, ‹ today ›, day/week/month/year picker, cals, theme), summary line (events, hours booked, now/next), swipe to move, a back trail (Back returns to the view you tapped in from), event card, calendar picker.

## Ideas
An agenda list, a home-screen widget of today, hiding declined events entirely.
