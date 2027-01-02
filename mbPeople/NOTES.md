# mbPeople: developer notes

Package `com.markbolding.mbpeople`. AGP 9.5.3 / Gradle 9.6.0. Version 0.1, 2027-01-02.

## Mark's choices (2027-01-02)
- His complaints about contacts apps: a list too long to be any use, old contacts he'll never use, several sources, editing that is a hassle.
- From four sketches he picked "starts empty" with the typed commands, in this app rather than in mbHome. Showing sources is good.
- He wants to edit real contacts, in a later version, and to go step by step.

## Files
- `Find.kt`: no Android in it, so it can be tested off the phone. The model (`Person`, `Fact`, `Mark`), fading (`FADE_DAYS` = 180), search and the typed line (`Finder.answer`), and the count by account. Search ranks a name that starts with the word, then any name match, then details, and inside each the people on the page, then starred, then by name. In `text` and `mail`, the first word picks people and further words narrow them only if they are whole words of a name; the rest is the message.
- `People.kt`: reads the contacts provider, one query each for raw contacts (accounts), data rows and contacts. Repeated values are folded, phone numbers by their last ten digits.
- `Page.kt`: `files/page.json`, who is on the page, pinned, and notes. Keyed by lookup key with the id beside it. `follow` moves a mark when Android re-merges or re-keys a contact, and keeps marks whose person can't be found.
- `MainActivity.kt`: look, the page, card, sources and help.

## How Android contacts work
- Each account has its own raw contact, and Android merges them into one person. An app can read all of them with READ_CONTACTS.
- Writing (a later version) needs WRITE_CONTACTS. An edit marks that account's raw contact as changed and its account syncs it back to the server, so it reaches other devices on that account. Some accounts are read-only (`RAW_CONTACT_IS_READ_ONLY`). An edit therefore has to choose which account's copy to change.
- Since Android 10, "last contacted" is always 0, so the app counts only its own use. The call log would need another permission.

## Ideas
Editing real contacts as plain text, one fact to a line, showing which account each line will go to; adding a number with `dana 205 555 0199`; new people with `new`; clearing out dead groups by questions; counting calls from the call log, if Mark wants that permission.
