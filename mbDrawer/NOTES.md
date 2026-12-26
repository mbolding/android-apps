# mbDrawer: developer notes

A port of Text Drawer, one of Mark's Mac widgets in [my_web_clocks](https://github.com/mbolding/my_web_clocks/tree/main/desktop_widget) (`desktop_widget/Drawer`, Swift). Package `com.markbolding.pixeldrawer`. AGP 9.5.3 / Gradle 9.6.0. No permissions.

## Mark's choices
- The Android-native design rather than a floating edge tab (which would need "display over other apps" and a running service).
- The select-text menu entry (ACTION_PROCESS_TEXT) never showed on the Pixel 6 on Android 17, so it was dropped for the Share sheet. Possible cause, not confirmed: AOSP has an aconfig flag `permissions/ignore_process_text` that empties PROCESS_TEXT queries, and Android 17 moved the selection toolbar into a system process.

## How text gets in
- `TakeActivity` (no window, Theme.Translucent, label "Drawer"): ACTION_SEND (text/plain, image/*), ACTION_SEND_MULTIPLE (image/*) and a private PASTE action. With pictures it stays open until they're copied in, because closing gives up the right to read them. Words sent along with a picture become their own card. Paste waits for `onWindowFocusChanged(true)`, because only the focused app may read the clipboard. The source app's name comes from `getReferrer()`, with `<queries>` for launcher apps so its label can be looked up.
- `PasteTile`: Quick Settings tile, `startActivityAndCollapse(PendingIntent)` on API 34+.
- Drag and drop onto the window in split screen (Compose `dragAndDropTarget`); pictures need `requestDragAndDropPermissions`. Dropping pictures hasn't been tested.
- The clipboard is never watched, as on the Mac.

## Files
- `Pictures.kt`: picture files in `filesDir/pictures`, named by a hash of their contents (so the same picture is the same card), each with a `.thumb` for the list and widget. Unused files are deleted a day after their card goes, at launch.
- `Cards.kt`: Card (id, text, date, app, pinned, picture), the store in `filesDir/cards.json` (20 unpinned plus pinned; the same text again moves to the top and keeps its pin), `gone` and `undo` (the last delete or clear, in memory only, put back in date order), `copyCard`, `clipboardText`, `appName`, `caption` (relative time) and `stamp` (absolute, for the widget).
- `Take.kt`: TakeActivity, PasteTile, CopyReceiver.
- `Widget.kt`: DrawerWidgetProvider and DrawerWidget: a ListView filled with `RemoteViews.RemoteCollectionItems` (API 31+, no RemoteViewsService). The click template is a mutable broadcast to CopyReceiver and each card fills in its id. The title opens the app; "paste" opens TakeActivity. Up to 12 pictures show, as small bitmaps, since the whole widget goes to the home screen in one parcel. Until 2026-12-25 it never loaded ("Can't load widget"), because its hairline was a plain `View`, which widgets don't allow.
- `MainActivity.kt`: look, the card list (tap copies; long press opens pin, edit, share, delete), paste, clear (tap twice), theme.
- Resources: `layout/widget_drawer.xml`, `layout/widget_card.xml`, `xml/drawer_widget_info.xml` (3 × 3), `values(-night)/widget.xml`, `drawable/ic_tile.xml`, `drawable/widget_bg.xml`.

## Not ported yet
Dragging a card back out into another app, the main use on the Mac. Copy and share cover it for now; dragging out in split screen could come later.
