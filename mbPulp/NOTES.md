# mbPulp: developer notes

A native port of Mark's "Pulp shelf" web page (a single-file EPUB reader he had on his phone's home screen). Package `com.markbolding.mbpulp`. AGP 9.5.3 / Gradle 9.6.0. Only the internet permission, no EPUB library, no WebView. Written 2026-12-26.

## Mark's choices
- Download straight into the app rather than through the browser (2026-12-26), so it has the internet permission. Only Gutenberg's files: Standard Ebooks discourages scripted downloads, so its links still open in the browser.

## Same as the web version
The reading list and its links, books kept on the device with a saved place, text size 14 to 30 (19 to start), serif or sans, paper, sepia and night pages, prev, next and contents, links inside the book, and dropping the book's own styling.

## Different on purpose
- **Contents and prev/next go by chapter.** Gutenberg packs several chapters into one file, and the web version could only step from file to file.
- **Percent is of the whole book**, by the size of its files, not of the current file.
- **The place is a block and an offset**, not a fraction of the page's height, so changing the text size doesn't lose it.
- **Back after a link** returns to where you were.
- Books also arrive from the "Open with" and Share menus.
- The covers' bright colours went, for the paper-and-ink look. "For the Academia RPG" is called "Academic satire" here.

## Files
- `Markup.kt`: a forgiving tag parser for XML and XHTML, with entities. Pure Kotlin.
- `Epub.kt`: opens the zip, reads the OPF, the reading order and the contents (EPUB 3 nav, else NCX), and turns a section into blocks (`Words`, `Picture`, `Rule`). Each block carries the ids that links can point to. Pure Kotlin and java.util.zip, so it runs on a computer against real books without a phone.
- `Library.kt`: copies books into `filesDir/books/<hash>.epub` and keeps the list and places in `filesDir/books.json`. The id is a hash of the file, so opening the same file again finds the same book and place.
- `Downloads.kt`: fetches a listed book from Project Gutenberg, with percent, stop and errors. It runs outside any screen, so it carries on while you read, but not after Android closes the app.
- `Shelf.kt`: the reading list, and matching it to the books you have by title.
- `Reader.kt`: the reading screen. A section is a LazyColumn with one item per block.
- `MainActivity.kt`: look, theme, taking in books, and the shelf.

## Lessons
- A LazyColumn stays put when an item is added above the first one showing, so a new book at the top was hidden. `requestScrollToItem(0)` when a book is added.
- Top `contentPadding` shows the end of the item before when you scroll to a heading. The space above a section is part of its first block instead.
- The next section can carry on the same chapter, so at the end of a section "next" goes to the next section's top, not to its first chapter heading.
- The list matches a book by title, so the same title from another source counts as having it.

## Checked
On the emulator (Pixel 6 Pro, API 37) with Gutenberg's Space Viking, A Princess of Mars and Zuleika Dobson. The parser also ran over The Night Land and On Growth and Form (57 sections, 4,852 links, 395 pictures) with no missing pictures or dead links. A Standard Ebooks Space Viking, zipped from its public source, reads well too. Neither phone has been tried yet, nor a download opened straight from Chrome.

## Ideas
- Search in a book, bookmarks, covers on the shelf, turning pages with a tap or the volume keys.
- Books and places in the web version can't be moved over, since they live inside the browser.
