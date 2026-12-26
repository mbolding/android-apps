# mbCapture: developer notes

A quick capture page for text and pictures, sent on through Android's share. Package `com.markbolding.pixelnotes` (from its first name, PixelNotes, so it updates in place and keeps its data). AGP 9.5.3 / Gradle 9.6.0. No permissions. Portrait only.

## Mark's requests so far
- It began as a Newton-style handwriting notepad (ML Kit Digital Ink). Writing with a finger didn't work well for him, and his notes now live in Claude and Craft, so on 2026-12-25 it became a quick capture, with pictures. He asked for Craft and Blogger by email to their private addresses the same day.
- The old notes didn't need keeping. The app no longer reads them; any files from before are still in `filesDir/notes`, untouched.
- Smaller text on the page (21 sp on 34 sp lines became 17 on 27).
- Renamed from mbNotes to mbCapture, and the ruled lines on the page taken out (2026-12-25).

## Files
- `Capture.kt`: the one current capture. Text and picture names are saved in prefs on every change, pictures are files in `filesDir/capture`. Also the sending: ACTION_SEND, or ACTION_SEND_MULTIPLE for several pictures, with FileProvider URIs. `Target` lists the places with their own button: by package (which also needs a `<queries>` line in the manifest) or by email. `Addresses` holds the private addresses.
- `CapturePage.kt`: the page, the picture strip, camera and photo picker, the send row.
- `MainActivity.kt`: look and theme.

## How it behaves, and why
- The camera app (ACTION_IMAGE_CAPTURE) and Android's photo picker need no permission. Don't declare CAMERA in the manifest: Android would then require it to be granted before the camera app can be used.
- The camera file's name is saved before the camera opens, so the picture still arrives if Android closes mbCapture meanwhile.
- JPEG, PNG, GIF and WebP are copied as they are; anything else (HEIC) becomes a JPEG.
- Android doesn't say whether a share was finished, so the app asks instead of clearing by itself.
- Cleared pictures are deleted a day later, at launch, because the app they went to may still be reading them.
- The Claude app has been reported (October 2026) to keep shared pictures and drop the text with them. So the words are also copied when both are sent. Android's own copy bubble covers the camera button for a few seconds after that.

- The text field is the TextFieldState kind and scrolls itself. The older BasicTextField inside `verticalScroll` didn't follow the cursor on a long note. Typing flows from the field to `Capture`; only clear and undo go the other way.

- Craft's Android app (version 3) is its website in a wrapper and accepts no shares at all, so Craft goes by email.
- A SEND with a `mailto:` selector, the usual way to reach only mail apps, throws ActivityNotFoundException on Android 17. `mailIntent` looks up the mail apps instead, uses the default if there is one, and otherwise asks.
- Blogger's emails end with `#end`, which marks the end of the post, to keep a mail signature out. Blogger's help doesn't mention signatures, so check the first post.
- The private addresses are in their own prefs file, left out of backups and phone-to-phone transfers by `res/xml/backup.xml`. Never log them or put them in the repo.

- Pasted pictures come in three ways: the **paste** action, the text field's own menu, and the keyboard's clipboard chip. The last two (and drops) go through `Modifier.contentReceiver`.
- The activity is `singleTask`, so a share always reaches the one open page (`onNewIntent`). With two copies of the page, the older one could save its old text over the new. Shared words go from `Capture` to the field through `Capture.arrived`.
- Only `content://` pictures are read, never file paths.

## Tested, and not
- On the emulator (API 37), with stand-in apps using Claude's and Craft's package names: text, one picture, several pictures, words with pictures, an app that refuses pictures, HEIC, restart, and being closed behind the camera.
- Email with stand-in mail apps: words, one picture, two pictures. Sharing in (words, a web page, one and two pictures, with mbCapture open and closed) and pasting words and pictures.
- On the Pixel 10 Pro (2026-12-25), Mark sent to the real Claude app, and by email to Craft and Blogger, and all three worked.
- Not yet on the Pixel 6 Pro.

## Ideas
A Quick Settings tile or widget that opens it, sending to a fixed Craft document through Craft's API (needs network and a key).
