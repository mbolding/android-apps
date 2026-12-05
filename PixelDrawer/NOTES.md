# PixelDrawer: developer notes

A port of Text Drawer, one of Mark's Mac widgets in [my_web_clocks](https://github.com/mbolding/my_web_clocks/tree/main/desktop_widget) (`desktop_widget/Drawer`, Swift). Package `com.markbolding.pixeldrawer`. AGP 9.5.3 / Gradle 9.6.0. No permissions.

## Mark's choices
- The Android-native design rather than a floating edge tab (which would need "display over other apps" and a running service).
- The select-text menu entry (ACTION_PROCESS_TEXT) never showed on the Pixel 6 on Android 17, so it was dropped for the Share sheet. Possible cause, not confirmed: AOSP has an aconfig flag `permissions/ignore_process_text` that empties PROCESS_TEXT queries, and Android 17 moved the selection toolbar into a system process.

## How text gets in
- `TakeActivity` (no window, Theme.Translucent, label "Drawer"): ACTION_SEND text/plain and a private PASTE action. Paste waits for `onWindowFocusChanged(true)`, because only the focused app may read the clipboard. The source app's name comes from `getReferrer()`, with `<queries>` for launcher apps so its label can be looked up.
- `PasteTile`: Quick Settings tile, `startActivityAndCollapse(PendingIntent)` on API 34+.
- Drag and drop onto the window in split screen (Compose `dragAndDropTarget`).
- The clipboard is never watched, as on the Mac.

## Files
- `Cards.kt`: Card (id, text, date, app, pinned), the store in `filesDir/cards.json` (20 unpinned plus pinned; the same text again moves to the top and keeps its pin), `copyText`, `clipboardText`, `appName`, `caption` (relative time) and `stamp` (absolute, for the widget).
- `Take.kt`: TakeActivity, PasteTile, CopyReceiver.
- `Widget.kt`: DrawerWidgetProvider and DrawerWidget: a ListView filled with `RemoteViews.RemoteCollectionItems` (API 31+, no RemoteViewsService). The click template is a mutable broadcast to CopyReceiver and each card fills in its id. The title opens the app; "paste" opens TakeActivity.
- `MainActivity.kt`: look, the card list (tap copies; long press opens pin, edit, share, delete), paste, clear (tap twice), theme.
- Resources: `layout/widget_drawer.xml`, `layout/widget_card.xml`, `xml/drawer_widget_info.xml` (3 × 3), `values(-night)/widget.xml`, `drawable/ic_tile.xml`, `drawable/widget_bg.xml`.

## Not ported yet
Dragging a card back out into another app, the main use on the Mac. Copy and share cover it for now; dragging out in split screen could come later.
