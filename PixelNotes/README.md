# PixelNotes

A notepad after the Apple Newton's: write on ruled paper with your finger (or a capacitive stylus), and the phone turns your handwriting into text and erases what you scrub out. Same paper-and-ink style as the other apps.

## Writing and typing
- Each note is a page of ruled lines with its date and time at the top. Scroll with two fingers (one finger in type mode).
- Three modes, picked at the top:
  - **type**: the keyboard. Tap a line to type on it (tapping below the writing goes to the next free line). The keyboard's Enter saves the line and moves to the next, making room if there are lines below, like a text editor; Enter on an empty line finishes.
  - **write**: handwriting with your finger. A moment after you stop, each line becomes typed text.
  - **ink**: handwriting that stays as ink until you tap **recognize**.
- Recognition is Google's ML Kit Digital Ink, running entirely on the phone. It needs a one-time download of the English model (about 20 MB); after that it works offline. Nothing you write leaves the phone.
- **Scrub to erase**: zigzag quickly back and forth over ink or text, as on the Newton, and it's gone.
- **undo** steps back through your changes.

## Lines
**Rearrange lines by dragging**: long-press a line, then drag it up or down. It follows your finger in red, a red rule shows where it will land, and the lines in between shift to make room. Its handwriting moves with it.

Long-press a line and let go for:
- **edit**: type or fix its text
- **recognize**: turn just that line's handwriting into text
- **assist**: hand the line to PixelHome, which shows what it would do (`timer 10`, `call jenn`, `g plan 9`, …); press Go to do it. Like the Newton's Assist.
- **copy**, **delete** (the lines below move up to close the gap)

## Notes
- The notepad lists every note, newest first, with its first line. Tap to open, **new** to start one, long-press to delete. A note left empty is thrown away.
- **share** sends the note's typed text to any app.
- Notes are saved as you go, as small files on the phone.
