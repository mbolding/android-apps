# Android apps

Mark Bolding's native Android apps, written for a Pixel 6 in Kotlin with Jetpack Compose. Each folder is a separate Android Studio project.

| App | What it does |
|---|---|
| [mbGauss](mbGauss/) | Magnetometer gaussmeter: live \|B\| and X/Y/Z, tare, preset scales, vector projections, CSV logging, plus a list of every sensor on the phone |
| [mbPad](mbPad/) | Bluetooth macro keyboard: a 3 x 4 grid of labeled keys that send key combos, text, media keys or open apps on a paired computer, with nothing to install on the computer |
| [mbInfo](mbInfo/) | Spec sheet for the phone: live battery, thermal, memory, CPU and network readings with sparklines, plus hardware, display, cameras, radios and software details, copyable as a text report |
| [mbLog](mbLog/) | Any of the phone's sensors as live small multiples, recorded to CSV with markers, including with the screen off |
| [mbRadio](mbRadio/) | Internet radio: a fixed list of classical, eclectic, regional, niche and old time radio stations, and all of SomaFM, with one list of favorites, live titles, recent SomaFM tracks, background playback with lock-screen and headset controls, and a sleep timer |
| [mbYule](mbYule/) | Yule log: a live simulated fire with crackling sound, full screen, that keeps burning or burns down to embers; poke the logs for sparks |
| [mbRace](mbRace/) | Racing game steered by tilting the phone: your car is a pen that draws its line on the paper, against three rivals or your own best lap, on three tracks and a new one each day |
| [mbAir](mbAir/) | Wireless explorer: Wi-Fi networks with per-band channel charts, a live Bluetooth LE scan that names makers and Apple device types, an NFC tag reader, and cell towers with signal history |
| [mbClock](mbClock/) | Desk clock (digits or dial, full-screen desk mode), a Time Timer style dial timer you drag to set that rings even when locked, and a stopwatch with laps and a lap chart, plus a dial timer home-screen widget |
| [mbHome](mbHome/) | Minimal text launcher: clock, date, battery and next alarm, pinned apps as words, type-to-search all apps, and Plan 9 acme-style commands, some of which reach into the other apps (`cap buy milk`, `soma groove`, `cal fri`), with a tag line and an editable commands file |
| [mbCapture](mbCapture/) | Quick capture: type or dictate a thought, add pictures, and send it to Claude, Craft, Blogger or any app |
| [mbCal](mbCal/) | Calendar viewer: week at a glance, day timeline with free time marked, month and year as small multiples; reads the phone's Google calendars, never changes them |
| [mbPeople](mbPeople/) | Contacts page that starts empty: people appear when you look them up and fade when you stop using them; type `call dana` or `text dana running late`, and see which account each detail came from; reads contacts, never changes them |
| [mbDrawer](mbDrawer/) | Port of the Mac's Text Drawer: keep pieces of text and pictures from the Share sheet, a Quick Settings tile or a drop, as cards to copy again; with a home-screen widget |
| [mbGopher](mbGopher/) | Port of the Mac's Gopher Browser: gopher, Gemini, Spartan, finger and anonymous FTP, with bookmarks, history, searches and built-in start pages |
| [mbPulp](mbPulp/) | EPUB reader with a shelf of public domain pulp science fiction, early fantasy and academic satire: opens any EPUB, keeps your place, chapter contents, and paper, sepia or night pages |
| [mbCat](mbCat/) | Cat spotter: a live camera view that boxes every cat it sees with how sure it is, counts sightings, and saves snapshots with the boxes drawn in; runs fully on the phone |
| [mbCam](mbCam/) | Network camera: watch the phone's camera live from a browser on your own network, switch between its three lenses, and take stills and time-lapses from the page; password protected, and the camera is off when nobody needs it |
| [mbForecast](mbForecast/) | Forecast against fact: a log of what the Weather Service said for Birmingham and what the airport measured, for highs, lows and rain from one to seven days ahead, with the past year built in |

## Archived

Retired apps, kept in [archive/](archive/) with their code and notes. They still build (`tools/build.sh archive/mbSand`) but aren't part of the everyday set.

- [mbSand](archive/mbSand/): sand box toy, sand, water and mercury pushed with a finger or poured by tilting, simulated on the GPU (archived 2026-12-25)
- [mbSoma](archive/mbSoma/): SomaFM player, now part of [mbRadio](mbRadio/) (archived 2026-12-26)

Ideas for the next apps, in build order, are in [APP_IDEAS.md](APP_IDEAS.md).

## Building

Open an app's folder in Android Studio (File > Open), let Gradle sync, plug in the phone with USB debugging on, and press Run. Each app's README has the details.

From a terminal, `tools/build.sh` builds every app (or `tools/build.sh mbCal` just one) and prints a line per app.

## Working with Claude

[CLAUDE.md](CLAUDE.md) holds the shared rules: toolchain, the paper-and-ink style, lessons learned. Each app's `NOTES.md` has its developer notes. [docs/claude-project.md](docs/claude-project.md) describes the Claude Code project and cloud environment used to work on these apps.

## Icons

Each app has an adaptive vector icon with a monochrome layer for Android's themed icons. They're generated from one script, `tools/make_icons.py`, so they share a style. Edit the shapes there and run `python3 tools/make_icons.py . /tmp/icon-preview` to rewrite every app's icon files and write SVG previews.

## License

MIT, see [LICENSE](LICENSE).
