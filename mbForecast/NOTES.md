# mbForecast: developer notes

A log of the National Weather Service's forecasts for Birmingham's airport against what the airport measured. Package `com.markbolding.mbforecast`. AGP 9.5.3 / Gradle 9.6.0. INTERNET is the only permission.

## Mark's choices
- Something different from the many weather apps: a log of predicted against actual. Forecasts feel inaccurate to him and he had no data, so the app has to be fair whichever way it comes out.
- BHM as the station, internet access yes. Location access was never asked for and isn't needed.
- After trying 0.1: **next** was the most useful page, so it comes first. **score** was good to see once and is gone. **rain** should show the coming days and the last few. **days** is one day at a time, with every prediction for it and the actual. Little weather icons.

## Sources (checked 2026-12-25)
Everything comes from the Iowa Environmental Mesonet (IEM), no key. Its disclaimer page puts its materials in the public domain. One host, two addresses:
- **Forecasts:** `cgi-bin/afos/retrieve.py?pil=PFMBMX&sdate=…&edate=…&limit=9999&fmt=text`, the Point Forecast Matrices the Birmingham office issues several times a day. These are the real issued forecasts, not computer guidance (MOS, which was the first idea). Products are separated by `\x01`. A 404 means none in that time.
- **Readings:** `cgi-bin/request/asos.py?station=BHM&data=metar&report_type=3&report_type=4…`, the raw airport reports.
- Left out: Open-Meteo's Previous Runs API (model output at fixed lead times; free for non-commercial use, CC-BY) as a second opinion, and api.weather.gov, which has no past forecasts.

## Making the comparison fair
- **Which forecast:** the last one issued from noon to 8 PM Standard Time (usually 5 to 7 PM). It reaches seven whole days ahead.
- **Hours:** the [PFM specification](https://www.weather.gov/media/notification/dir/PFM_Specifications.pdf) gives the high as 7 AM to 7 PM and the low as 7 PM to 8 AM, Standard Time all year, and the rain chance as 0.01 inch or more in twelve hours ending 12Z or 00Z. The readings are cut to the same hours. The official daily high can come from just after midnight, and on such days it differed from ours by up to 30°.
- **Highs and lows** come from the reports' tenths of a degree C plus the six-hour extremes. An extreme that reaches outside the hours counts only if the extra hours can't own it. Up to about two hours may be missing.
- **Rain** adds the 12 hourly reports at :53, and all 12 must be there. Specials just after :53 start the next hour's count, so they must not be used. Counting rain seen in a period with a gap, while dropping dry ones, would lean wet.
- **The record** (± on next, the dots on rain) leaves out anything missing on either side.
- **Calibration** shows a 90% Wilson interval. Red needs at least 15 times, to be outside it and more than 5 points off, since chances are rounded to tens.
- **Checked:** the daily highs match the official climate report on 371 of 385 days, and on the other 14 the official high came outside 7 AM to 7 PM.

## Icons
Drawn in `Icons.kt` as ink lines on a 24 x 24 grid. A `Sky` is twelve hours of average cloud cover plus one letter for what falls (r, t, s, i).
- **Forecast:** cover from the PFM's Clouds and Avg clouds rows, weather from its Rain, Tstms, Snow and similar rows. A slight chance (S, IS) counts only if nothing stronger is listed. Rain, storm and snow icons need a chance of 30% or more (`WET_FROM`).
- **Actual:** cover from the hourly reports (10 of 12 needed), weather from their codes. Wet only if 0.01 inch or more was measured, so the icon never disagrees with "dry". VCTS (thunder nearby) doesn't count. The automatic sensor sees no cloud above about 12,000 feet, so thin high cloud can read as clear.

## Files
- `Parse.kt`: both sources to daily values. No Android in it, so it runs on a computer.
- `Log.kt`: the log, the two CSV files, the catch-up fetch. The past year ships in `assets/`; the app writes its own full copy to `filesDir` in the same format and lays it over the assets. One request per missing evening, one for readings.
- `Score.kt`: the arithmetic. `Icons.kt`: the icons. `MainActivity.kt`: look and pages.
- `tools/build_history.py`: builds the assets from downloaded text, with the same rules as `Parse.kt`. Change both together and compare: on 2026-12-25 they agreed on every line of 390 evenings and 391 days.

CSV: `evening,issued UTC,day,low,high,night %,day %,night sky,day sky` and `day,low,high,night rain,day rain,night sky,day sky` (rain in hundredths of an inch, sky like `60t`). 0.1 saved no sky, so where its copy is of the same forecast, the shipped one wins. A night belongs to the morning it ends on.

## Lessons
- PFM columns are read by where each number ends, against the UTC hours line. Times are counted on from the first column, which makes daylight saving changes harmless.

## Ideas
A tap for "it rained here" to keep a record for the yard; Open-Meteo as a second opinion; other stations (needs each office's PFM name and place line); seasons; a word for mbHome.
