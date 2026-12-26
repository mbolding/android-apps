# mbCal

A better way to look at a calendar: the week at a glance, a day as a timeline, the month and the year as small multiples, in the same paper-and-ink style as the other apps. It reads the calendars already synced to the phone (Google, and any Exchange or other accounts set up in Android's account settings) and never changes them; tapping **open in Calendar** hands an event to the Calendar app for editing.

## Views
Pick **day**, **week**, **month** or **year** at the top. Swipe left or right, or use **‹** and **›**, to move by a day, a week, a month or a year; **today** (red when you've wandered off) brings you back. A line of plain numbers under the title says how many events there are and how many hours are booked.
- **week**: seven narrow columns on one screen, like a printed week planner. The hours run 7 to 9 unless something is earlier or later, all-day events sit along the top, today's column is faintly tinted with a red now-line. Tap a day's header or empty space to open that day; tap an event for its particulars.
- **day**: a scrolling column of hours, events as blocks tinted with their calendar's colour, overlapping events side by side, a red line at the current time. Free stretches of half an hour or more in the working day (8 to 6) are marked *free 1 h 30 m*. Today it says what's on now, or how long until the next thing. It opens at the morning, or just before the current time.
- **year**: twelve small months, each day a square shaded by the hours booked (darker is busier, from 1 to 8 or more), with a red tick under days that have all-day events and a red box around today. Tap a month's name for the month, or a day for its timeline.
- **month**: a grid of days, each with a small timeline of its busy hours (7 to 9, as ink on a hairline) and as many titles as fit. Tap a day to open it.

Back returns to wherever you tapped in from. Declined events are struck through and left out of the booked time. An event's card shows its time and length, place, calendar and notes.

From mbHome, `cal fri` or `cal jan 12` opens that day here. Back goes to your usual view.

## Calendars
**cals** lists every calendar on the phone by account; tap one to hide or show it in mbCal. The view and hidden calendars are remembered.

Calendars marked **not synced** are ones the phone isn't downloading (Google starts every calendar but your main one that way, and the Google Calendar app is normally where you'd switch them on). Tap one and mbCal switches its sync on and asks Google to sync now; the first time, Android asks for permission to change calendars. That permission is only used for the sync switch, never for events.

## Notes
- Needs calendar access (asked on first launch). Nothing leaves the phone, and there's no Google sign-in or API key: Android already syncs the calendars, and mbCal reads them through the system's calendar store, which also expands repeating events.
- Updates on its own when the calendar syncs.
- **◐ / ○ / ●** cycles auto, light and dark.
