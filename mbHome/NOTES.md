# mbHome: developer notes

A minimal text launcher with Plan 9 acme-style commands. Package `com.markbolding.pixelhome`. AGP 9.5.3 / Gradle 9.6.0.

## Mark's choices
- Minimal text, no icon grid, no widget hosting (for now).
- Acme-style commands, picked from a list of Plan 9 ideas.
- `g` opens Google results in the browser, not the Google app (no ACTION_WEB_SEARCH).
- Commands that reach into the other apps, instead of widgets, which he doesn't find useful (2026-12-25). Only ones quicker typed than tapped: not mbForecast or mbClock (opening them is enough), nor mbDrawer (a typed thought goes to `cap`). `timer` starts mbClock's dial since 0.6 (2026-12-26), and falls back to the phone's clock app.
- To remember the commands: a list on `?` or `help`, and one quiet hint while typing (`Help.hint`). He was unsure about the hint, so it sits above the keyboard, clear of the apps, and never changes what Go does (2026-12-25).
- `settings` became `set`, or just `s` (2026-12-31). `s` then Go opens settings rather than the first app under S; apps still list below it, and a second letter goes back to app search. `settings` still works, so a saved tag line keeps working.
- Autocorrect and auto-capitals are off in the search field, so short commands like `hn` aren't changed.

## Files
- `Apps.kt`: LauncherApps getActivityList for every user profile (work apps marked), sorted case-insensitively, reloaded on a background thread via LauncherApps.Callback. Favourites (ordered keys in prefs "fav") and hidden (string set "hidden"). Key = component.flattenToString() + "#" + user serial. Launch via startMainActivity, info via startAppDetailsActivity, uninstall via ACTION_DELETE. `matches()` ranks prefix, word prefix, initials, then contains.
- `Commands.kt`: Cmd(describe, keepOpen, run returns a message or null). Built-ins: timer (`MbApps.timer`, or ACTION_SET_TIMER with SKIP_UI without a recent mbClock), alarm, call/dial (ACTION_DIAL), text/sms (SENDTO smsto: with sms_body), mail/email, g/web/search, map (geo:), torch (CameraManager.setTorchMode with a TorchCallback), set (or s, or settings) + section, copy, share, a recursive-descent calculator (Go copies), and bare URLs. Names resolve as a commands-file alias, a phone number, or a contact (READ_CONTACTS, asked through an "allow contacts" row; display_name LIKE 'name%' or '% name%', is_super_primary first). `resumeTick` (bumped in onResume) makes a newly granted permission take effect. Commands file `filesDir/commands.txt`; saving it empty restores the default; user words override built-ins; URIs open, anything else re-parses, `$*` is the rest of the line.
- `MbApps.kt`: cap, soma, radio and cal, tried after the other built-ins. Each is an intent aimed at one app with `setPackage`: ACTION_SEND for mbCapture, `com.markbolding.action.PLAY` with a `query` extra for mbRadio, plus `list` = `soma` for a SomaFM channel (mbRadio matches the station, since it has the lists; `soma` alone sends just the `list`), `com.markbolding.action.SHOW_DAY` with a `day` extra for mbCal, `com.markbolding.action.START_TIMER` with a `seconds` int for mbClock. The date words are parsed here (`day()`). A missing or old app gives "isn't on this phone, or needs its update".
- `Help.kt`: the list shown for `?` or `help` (`Help.asked`, `Help.sections`), drawn at the top of the search results, with your own words read from the commands file. A new command needs a line here. Apps matching "help" still show below, but Go does nothing there.
- `Editor.kt`: the commands file in monospace with acme's Put / Get / Del (Del twice to discard); Back and Home save.
- `MainActivity.kt`: look, AppRow, the activity (singleTask; onNewIntent bumps homeTick unless it carries shared text), HOME / SEARCH / EDIT screens. ACTION_SEND text/plain opens search with the first line typed in (`key(sharedTick, prefill)`).
- `Home.kt`: time (opens mbClock or ACTION_SHOW_ALARMS), date (calendar), battery and next alarm, pinned apps, the tag line, search / edit / theme. Two columns when wider than tall. `FitOrScroll` scrolls only when its content doesn't fit, because a scrolling column takes the swipe up that opens search.
- `Drawer.kt`: search field (TextFieldValue so prefill puts the cursor at the end), the command row on top in red and underlined, apps below with letter headers, "N hidden".

## Manifest
HOME + DEFAULT, SEND text/plain and LAUNCHER filters. REQUEST_DELETE_PACKAGES, SET_ALARM, READ_CONTACTS. `<queries>` for MAIN/LAUNCHER.

## Notes
- Gestures and Recents still come from the Pixel launcher (QuickStep), so animations may be less smooth with a third-party home app.
- To switch back: Settings > Apps > Default apps > Home app > Pixel Launcher.

- The commands list in the comments of the commands file is part of the file, so a phone with a saved file keeps its old comments after an update. The commands themselves still work.

## Ideas
mbClock handling ACTION_SET_TIMER; Enlightenment's "Everything" (object, then action) and context desks (saved for later); BeOS Replicants (live pieces of the other apps on the home screen without Android widgets); widget hosting; wallpaper.
