# PixelNotes: developer notes

A notepad after the Apple Newton: handwriting on ruled lines, recognised on the phone, with a keyboard mode and lines you can drag to rearrange. Package `com.markbolding.pixelnotes`. AGP 9.5.3 / Gradle 9.6.0, plus `com.google.mlkit:digital-ink-recognition:19.0.0`. Portrait only.

## Mark's requests so far
- Lines 2.5× farther apart (ROW 44 → 110 dp).
- Shape cleanup taken out for now.
- A keyboard mode and drag-to-rearrange, "given the practicalities of my phone".
- Fixed: the long-press menu vanished on a wobble; no feedback on press; dragging up landed one too high; editing didn't follow a held line.

## Files
- `Store.kt`: HEADER 64, ROW 110, MARGIN 18 (dp). Pt, Bounds (not `Box`, which would shadow Compose's), Scribble (points in dp, cached smoothed Path, `shifted(dy)`), Note (strokes plus a rows map Int→String), Notes (one JSON file per note in filesDir/notes). `dropGap`/`dropRow`: a dragged line drops into the gap nearest the finger.
- `Hand.kt`: ML Kit Digital Ink, package `com.google.mlkit.vision.digitalink.recognition`; en-US model via RemoteModelManager (about 20 MB, downloaded on request); Ink.builder / Ink.Stroke.builder / Ink.Point.create(x, y, t).
- `Shapes.kt`: pathLength, isScrub (4+ horizontal reversals with 6 dp hysteresis, wider than tall, path > 2.5× width).
- `Page.kt`: NoteScreen with modes type / write / ink (pref "mode") and one custom `awaitEachGesture` handler: tap, stroke, two-finger scroll (one finger in type mode), long press. Long press buzzes, shades the line and shows its menu at once; moving more than 20 dp drags it (grey where it was, red copy under the finger, a red rule at the drop gap, edge auto-scroll). Line menu: edit, recognize, assist (ACTION_SEND to com.markbolding.pixelhome), copy, delete (closes the gap). Type mode: tap a line to edit; Enter (ImeAction.Next) saves and moves on, inserting room if needed; an empty Enter finishes. The edit is held in NoteScreen (commitEdit / startEdit / stopEdit) so switching lines, Back or "‹ notes" saves it. Undo keeps 40 snapshots. Empty notes are deleted on leaving.
- `MainActivity.kt`: look, notes list (newest first, long-press to delete), App.

## Lessons
- Local functions inside a composable must come before the code that calls them (BackHandler was moved below them).
- A same-package `Box` class shadowed Compose's `Box`.

## Ideas
Word-level scrub, shape cleanup back, beaming notes between two phones, Newton-style to-dos that carry forward.
