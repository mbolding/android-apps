# PixelHome: developer notes

A minimal text launcher with Plan 9 acme-style commands. Package `com.markbolding.pixelhome`. AGP 9.5.3 / Gradle 9.6.0.

## Mark's choices
- Minimal text, no icon grid, no widget hosting (for now).
- Acme-style commands, picked from a list of Plan 9 ideas.
- `g` opens Google results in the browser, not the Google app (no ACTION_WEB_SEARCH).
- Autocorrect and auto-capitals are off in the search field, so short commands like `hn` aren't changed.

## Files
- `Apps.kt`: LauncherApps getActivityList for every user profile (work apps marked), sorted case-insensitively, reloaded on a background thread via LauncherApps.Callback. Favourites (ordered keys in prefs "fav") and hidden (string set "hidden"). Key = component.flattenToString() + "#" + user serial. Launch via startMainActivity, info via startAppDetailsActivity, uninstall via ACTION_DELETE. `matches()` ranks prefix, word prefix, initials, then contains.
- `Commands.kt`: Cmd(describe, keepOpen, run returns a message or null). Built-ins: timer (ACTION_SET_TIMER, SKIP_UI), alarm, call/dial (ACTION_DIAL), text/sms (SENDTO smsto: with sms_body), mail/email, g/web/search, map (geo:), torch (CameraManager.setTorchMode with a TorchCallback), settings + section, copy, share, a recursive-descent calculator (Go copies), and bare URLs. Names resolve as a commands-file alias, a phone number, or a contact (READ_CONTACTS, asked through an "allow contacts" row; display_name LIKE 'name%' or '% name%', is_super_primary first). `resumeTick` (bumped in onResume) makes a newly granted permission take effect. Commands file `filesDir/commands.txt`; saving it empty restores the default; user words override built-ins; URIs open, anything else re-parses, `$*` is the rest of the line.
- `Editor.kt`: the commands file in monospace with acme's Put / Get / Del (Del twice to discard); Back and Home save.
- `MainActivity.kt`: look, AppRow, the activity (singleTask; onNewIntent bumps homeTick unless it carries shared text), HOME / SEARCH / EDIT screens. ACTION_SEND text/plain opens search with the first line typed in (`key(sharedTick, prefill)`).
- `Home.kt`: time (opens PixelClock or ACTION_SHOW_ALARMS), date (calendar), battery and next alarm, pinned apps, the tag line, search / edit / theme.
- `Drawer.kt`: search field (TextFieldValue so prefill puts the cursor at the end), the command row on top in red and underlined, apps below with letter headers, "N hidden".

## Manifest
HOME + DEFAULT, SEND text/plain and LAUNCHER filters. REQUEST_DELETE_PACKAGES, SET_ALARM, READ_CONTACTS. `<queries>` for MAIN/LAUNCHER.

## Notes
- Gestures and Recents still come from the Pixel launcher (QuickStep), so animations may be less smooth with a third-party home app.
- To switch back: Settings > Apps > Default apps > Home app > Pixel Launcher.

## Ideas
PixelClock handling ACTION_SET_TIMER; Enlightenment's "Everything" (object, then action) and context desks (saved for later); BeOS Replicants (live pieces of the other apps on the home screen without Android widgets); widget hosting; wallpaper.
