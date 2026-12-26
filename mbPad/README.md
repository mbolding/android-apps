# mbPad

Turns the Pixel into a Bluetooth macro keyboard. The computer sees an ordinary Bluetooth keyboard, so nothing needs to be installed on it. A 3 x 4 grid of keys shows each key's label and what it sends, and tapping a key sends it.

## Key actions

Tap **edit**, then tap a key to change its label, action and color. Actions:

| Action | Example | What it does |
|---|---|---|
| `keys` | `keys cmd+shift+4` | a key combo. Modifiers: `cmd`, `ctrl`, `opt`, `shift`. Named keys: `enter`, `esc`, `tab`, `space`, `delete`, `up`/`down`/`left`/`right`, `home`, `end`, `pageup`, `pagedown`, `f1` to `f12` |
| `text` | `text Best,\nMark` | types text. `\n` is Enter, `\t` is Tab. US keyboard characters only |
| `media` | `media play` | `play`, `next`, `prev`, `mute`, `volup`, `voldown`, `brightup`, `brightdown` |
| `app` | `app Safari` | opens an app through Spotlight (⌘Space, type the name, Enter) |

Leave the action blank for a key with no job. Keys are saved on the phone.

## First-time pairing with a Mac

1. Open mbPad and allow the **Nearby devices** permission. The status line should read "ready, not connected".
2. Tap **pair new**, then allow the phone to be visible.
3. On the Mac, open System Settings > Bluetooth. The Pixel appears under Nearby Devices. Click **Connect**, then confirm the code on both screens.
4. If macOS opens the Keyboard Setup Assistant, quit it or pick ANSI.
5. Back in mbPad, use **connect to…** and pick the Mac. After the first time, mbPad reconnects to the last computer on its own.

Pairing from the phone's own Bluetooth settings also works.

## Notes

- Uses Android's Bluetooth HID device API (Android 9+, this build needs Android 12+). Only one app at a time can act as a Bluetooth keyboard.
- If Bluetooth is off, mbPad says so, and carries on by itself when you turn it on.
- The screen stays on while connected. The keyboard registration lasts while the app is open, including with the screen locked.
- Built with AGP 9.5.3 (built-in Kotlin), Gradle 9.6.0 and Compose.
