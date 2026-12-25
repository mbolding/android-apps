# mbNotes: developer notes

A quick capture page for text and pictures, sent on through Android's share. Package `com.markbolding.pixelnotes` (the old name, so it updates in place). AGP 9.5.3 / Gradle 9.6.0. No permissions. Portrait only.

## Mark's requests so far
- It began as a Newton-style handwriting notepad (ML Kit Digital Ink). Writing with a finger didn't work well for him, and his notes now live in Claude and Craft, so on 2026-12-25 it became a quick capture, with pictures.
- The old notes didn't need keeping. The app no longer reads them; any files from before are still in `filesDir/notes`, untouched.

## Files
- `Capture.kt`: the one current capture. Text and picture names are saved in prefs on every change, pictures are files in `filesDir/capture`. Also the sending: ACTION_SEND, or ACTION_SEND_MULTIPLE for several pictures, with FileProvider URIs. `Target` lists the apps with their own button; each package also needs a `<queries>` line in the manifest.
- `CapturePage.kt`: the page, the picture strip, camera and photo picker, the send row.
- `MainActivity.kt`: look and theme.

## How it behaves, and why
- The camera app (ACTION_IMAGE_CAPTURE) and Android's photo picker need no permission. Don't declare CAMERA in the manifest: Android would then require it to be granted before the camera app can be used.
- The camera file's name is saved before the camera opens, so the picture still arrives if Android closes mbNotes meanwhile.
- JPEG, PNG, GIF and WebP are copied as they are; anything else (HEIC) becomes a JPEG.
- Android doesn't say whether a share was finished, so the app asks instead of clearing by itself.
- Cleared pictures are deleted a day later, at launch, because the app they went to may still be reading them.
- The Claude app has been reported (October 2026) to keep shared pictures and drop the text with them. So the words are also copied when both are sent. Android's own copy bubble covers the camera button for a few seconds after that.

- The text field is the TextFieldState kind and scrolls itself. The older BasicTextField inside `verticalScroll` didn't follow the cursor on a long note. Typing flows from the field to `Capture`; only clear and undo go the other way.

## Tested, and not
- On the emulator (API 37), with stand-in apps using Claude's and Craft's package names: text, one picture, several pictures, words with pictures, an app that refuses pictures, HEIC, restart, and being closed behind the camera.
- Not yet with the real Claude and Craft apps. Craft's help pages don't say what its Android app accepts from the Share sheet.

## Ideas
Taking shares from other apps into the page, a Quick Settings tile or widget that opens it, sending to a fixed Craft document through Craft's API (needs network and a key).
