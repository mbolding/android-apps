# mbHome

A minimal text launcher: a home screen of words instead of icons, with acme-style commands, in the same paper-and-ink style as the other apps.

## Home screen
- The time in large digits (tap it to open mbClock, or the phone's clock app if mbClock isn't installed) and the date (tap it to open the calendar).
- A status line: battery level and charging, and the next alarm from any clock app.
- Your pinned apps as a list of names. Tap one to open it; long-press for **unpin**, **move up**, **info** and **uninstall**.
- Turned sideways, the clock and search sit on the left and your pinned apps on the right. If there are more pins than fit, they scroll.
- **search** at the bottom, or swipe up (anywhere but on a list that scrolls), opens all apps. ◐ switches light, dark or automatic.
- Back does nothing here, and the Home button always brings you back to this screen.

## All apps
- Every app with an icon, alphabetical under letter headers, with the keyboard already up.
- Type to filter: names that start with what you typed come first, then names with a word that starts with it ("maps" finds Google Maps), then initials ("gm"), then anything containing it. The first match is underlined, and the keyboard's Go key opens it.
- Long-press an app to **pin** it to the home screen, **hide** it from the list, see its **info** or **uninstall** it. Hidden apps sit behind "N hidden" at the bottom of the list.
- Work profile apps are included, marked "work".
- The list updates by itself as apps are installed, updated or removed.

## Commands, acme style
Borrowed from Plan 9's acme editor, where any text is a command. Type a command in search: the top result (red, underlined) says what it will do, and Go does it. Apps that also match are listed under it.

**Forgotten one?** Type `?` or `help` and every command is listed, your own words too. Tap a line to have it typed for you. Put `?` on the tag line to have the list one tap away. As you type an app's name, one quiet line above the keyboard also mentions a command that fits: `so` shows *soma groove, play a SomaFM channel*. Tap it to have the command typed, or ignore it, Go still opens the app.

- `timer 5`, `timer 90s`, `timer 4:30` (starts mbClock's dial, in place of any timer already on it, or the phone's clock app if mbClock isn't installed)
- `alarm 6:30`, `alarm 7am` (handed to the phone's clock app)
- `call 2055551234`, `text NAME see you at 6`, `mail NAME subject` (these open the dialer, Messages or email with everything filled in; you press call or send)
- `g plan 9` (Google results in the browser), `map coffee`, `example.com`
- `torch`, `torch on`, `torch off`
- `set` opens the phone's settings, `set wifi` goes straight to that page (or bluetooth, battery, display, sound, apps, location, nfc, internet, date, home, developer). `s` is short for it: `s`, `s wifi`. The full word `settings` works too.
- `copy text`, `share text`
- Into the other mb apps:
  - `cap buy milk` opens mbCapture with the words on the page, below anything already there
  - `soma groove` plays the SomaFM channel that fits best (part of a name, or a genre such as `soma ambient`)
  - `radio fip` does the same in mbRadio (`radio 3`, `radio swiss`, `radio jazz`). Both open mbRadio, and `soma` alone opens its SomaFM list
  - `cal fri` shows that day in mbCal. Also `cal tomorrow`, `cal 12`, `cal jan 12`, `cal 1/12` (month first), `cal 2027-01-12`. Without a year or month you get the nearest one, before or after today, and the line shows the full date before you press Go.
- Arithmetic: `2+2*3`, `sqrt(2)`, `2^10`, `2*pi`. The answer shows as you type; Go copies it.

**Your own words** live in a plain-text commands file: tap **edit** on the home screen. Each line is `word = what it does`. A URI (`https:`, `tel:`, `smsto:`, `mailto:`, `geo:`) opens; anything else runs as a command, and `$*` is whatever you type after the word. For example `w = https://en.wikipedia.org/wiki/Special:Search?search=$*` makes `w plan 9` search Wikipedia, and `mom = tel:+1…` makes `call mom` and `text mom hi` work. Your words override the built-in ones.

**The tag line** is a row of words on the home screen, set by the file's `tag = g · w · timer 5 · torch · set` line. Tap a word to run it; one that needs more (like `w`) opens search with it typed in.

The editor works like acme's: **Put** saves, **Get** goes back to the saved copy, **Del** closes (press it twice to throw away changes). Back and Home save. Saving the file empty brings back the original.

## Shared text
mbHome also takes text shared to it: from **Share** in any app, mbCapture included. The first line opens in search, so you see what it would do, and Go does it.

## Making it your home screen
Run it once, then tap **make default** on its home screen (or Settings > Apps > Default apps > Home app) and choose mbHome. To go back to the Pixel launcher, pick **Pixel Launcher** in the same place. mbHome also has a normal app icon, so you can try it first without switching.

## Notes
- No widgets or wallpaper for now: the background is plain paper (or dark).
- Gesture navigation and the Recents screen still come from the Pixel launcher, which handles them for whichever home app is active. Switching apps works as usual, though the animations can be a little less smooth than with the Pixel launcher.
- Nothing is sent anywhere. Pins and hidden apps are stored on the phone.
