# mbPad: developer notes

The phone as a Bluetooth macro keyboard: the computer sees a normal keyboard and needs no software. Every key has an on-screen label. Package `com.markbolding.phonepad`, single file `MainActivity.kt`. AGP 9.5.3 / Gradle 9.6.0.

## Design
- A 3 x 4 grid of keys, each with a label, a colour dot and a one-line summary of its action (⌘⇧4, types "…", opens Safari).
- **edit** mode: tap a key to change its label, action and colour. Keys are saved as JSON in SharedPreferences.
- Actions: `keys cmd+shift+4`, `text Best,\nMark`, `media play|next|prev|mute|volup|voldown|brightup|brightdown`, `app Safari` (⌘Space, type the name, Enter).
- Defaults: Copy, Paste, Undo, Find, Save, Screenshot, Spotlight, Mission Control, Lock, Signature, Safari, Terminal. No media row (Mark doesn't need volume keys); media keys are still available as actions.

## Bluetooth
- `BluetoothHidDevice` profile proxy, `registerApp` with SUBCLASS1_KEYBOARD and a report descriptor for a keyboard (report ID 1, 8 bytes) plus consumer control (report ID 2, 16-bit usage).
- BLUETOOTH_CONNECT and BLUETOOTH_ADVERTISE. "pair new" makes the phone discoverable for 120 s, then the Mac connects from System Settings > Bluetooth.
- Reconnects to the last host (address saved in prefs). Actions go through a coroutine channel so keys go out in order, 10 to 15 ms apart.
- `HidController` listens for Bluetooth being switched (ACTION_STATE_CHANGED), since the Quick Settings panel doesn't pause the app and onResume would miss it. When it comes back on, Android normally hands the HID service over again by itself, so mbPad waits 3 s before asking for it a second time (two would both try to register the keyboard).
- The activity handles uiMode and other config changes itself, so the link survives theme flips.

## Lessons
- A property `var host` gets a JVM setter `setHost`, so a function named `setHost(...)` fails with "Platform declaration clash". The helper is `updateHost`.

## Ideas: wired mode
A stock Pixel can't act as a USB keyboard (apps can't choose the phone's USB role). Options: (1) mbPad sends keys over Bluetooth LE (Nordic UART) to an Adafruit CLUE, which types them over USB, so the computer sees a plain wired keyboard; (2) a Mac helper app; (3) the phone as a USB MIDI device plus Keyboard Maestro. Mark hasn't chosen. Also: trigger keys with hand gestures (MediaPipe).
