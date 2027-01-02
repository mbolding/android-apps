# CLAUDE.md

Mark Bolding's native Android apps, one folder per app. They run on his **experiment phone, a Pixel 6 Pro** (codename raven, Android 17 QPR1, API 37, software support ended October 2026). His everyday phone is a Pixel 10 Pro; only build for the 6 Pro unless he says otherwise. This repo (`mbolding/android-apps`) is **public** and MIT licensed.

## Layout
- Each app folder is its own standalone Gradle project (Mark opens the folder in Android Studio). There is no root build.
  - `README.md`: what the app does, for a person using it.
  - `NOTES.md`: developer notes: design, files, choices Mark made, lessons, ideas. Read it before changing the app and keep it current when you do.
- `archive/`: retired apps, kept whole (code, README, NOTES). `tools/build.sh` and `tools/make_icons.py` leave them out unless named: `tools/build.sh archive/mbSand`, `python3 tools/make_icons.py . /tmp/icon-preview --archived`. To bring one back, `git mv` it to the top level and remove it from `ARCHIVED` in `make_icons.py`.
- `README.md` at the root: a table of every app, and a short list of archived ones. `APP_IDEAS.md`: what's done and what's next.
- `tools/make_icons.py`: every app's launcher icon (adaptive, with a monochrome layer). `tools/cloud-setup.sh`: Android SDK for cloud sessions. `tools/build.sh`: build one app or all of them.
- `docs/claude-project.md`: how the Claude Code project for this repo is set up.

## Toolchain
- **AGP 9.5.3 + Gradle 9.6.0**: mbAir, mbCal, mbCam, mbClock, mbDrawer, mbForecast, mbGauss, mbGopher, mbHome, mbCapture, mbPad, mbPeople, mbPulp, mbRadio, and every new app.
- **AGP 9.2.1 + Gradle 9.4.1**: mbInfo, mbLog. Mark's rule: upgrade an app only when it's being changed for another reason. The upgrade is two lines: the AGP version in the app's `build.gradle.kts`, and `distributionUrl` in `gradle/wrapper/gradle-wrapper.properties`.
- AGP 9 has Kotlin built in: no `org.jetbrains.kotlin.android` plugin. Use top-level `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`, not `android.kotlinOptions`.
- Compose compiler plugin `org.jetbrains.kotlin.plugin.compose` 2.2.10, Compose BOM 2024.12.01, core-ktx 1.15.0, lifecycle-runtime-ktx 2.8.7, activity-compose 1.9.3, kotlinx-coroutines-android 1.9.0.
- compileSdk and targetSdk 36, minSdk 31, Java 17. The Gradle daemon asks for JDK 25 (`gradle/gradle-daemon-jvm.properties`).
- App names use the **mb** prefix (mbCal, mbDrawer), Mark's choice. The apps were first called Pixel… (and PhonePad), and the renamed ones keep their old package and applicationId (`com.markbolding.pixelcal`, `com.markbolding.phonepad`) so they update in place and keep their data. New apps use `com.markbolding.mb<appname>`, all lower case.

## Building and checking
- Build before calling anything done: `tools/build.sh mbCal` (or `cd mbCal && ./gradlew assembleDebug`). `tools/build.sh` with no argument builds every app.
- Cloud sessions need the Android SDK from `tools/cloud-setup.sh` and the network rules in `docs/claude-project.md`. If the SDK or Google's Maven isn't reachable, say so plainly at the start, then fall back to a careful read-through. Never claim a build passed that didn't run.
- Installing on the phone happens on Mark's Mac (an M1, repo at `~/repos/android_pixel6`): Mark runs ▶ in Android Studio, or a thread on the Mac runs `./gradlew installDebug` with the phone on USB.
- Mark tests on the phone. When you hand work over, say what to try and what should happen.

## Style: paper and ink (after Edward Tufte)
Every app shares one look. Copy the look block from the top of a recent app's `MainActivity.kt` (mbDrawer or mbCal): `Pal`, `LightPal`, `DarkPal`, `LocalPal`, `Num`, `serifTypography()`, `Hairline`, `ActionText`, `Hint`, `TokenPicker`.
- Palette, light: paper `#FFFFF8`, ink `#111111`, muted `#77756C`, hairline `#D9D6CA`, accent red `#C21F1F`. Dark: paper `#151515`, ink `#E8E6DF`, muted `#8E8C85`, hairline `#3A3936`, red `#FF6B5E`.
- Serif type everywhere. Numbers in tabular lining figures (`fontFeatureSettings = "lnum, tnum"`).
- Hairline rules, not cards or shadows. Text actions ("paste", "today", "clear") and underlined text pickers, not Material buttons, chips or FABs. Red sparingly: now-lines, the one thing that matters, destructive actions.
- Light, dark and auto, cycled by **◐ / ○ / ●** and saved in the app's prefs under `theme`. Edge to edge, with system bar icons that follow the theme.
- Sparklines and small multiples over big charts. Italic muted hints instead of empty-state art.
- Widgets use the same colours from `res/values/widget.xml` and `res/values-night/widget.xml`.

## Writing
- Plain, short, friendly English in the UI, READMEs and commit messages. Say what the person will see and do.
- Use commas instead of em dashes (Mark's preference).
- Markdown for documents.

## Compose and Kotlin lessons from these apps
- Read changing state inside a Canvas draw block (or only in the draw phase), or the plot redraws in jumps.
- Compose subscribes to a state only when it's read. Read it unconditionally (`val t = now`) before using it inside lambdas such as `filter { }`.
- A class in the same package named like a Compose function (`Box`) shadows the star-imported one. mbCapture renamed its `Box` to `Bounds`.
- Local functions inside a composable must be declared before the code that calls them.
- `kotlin.math` has no `rint`; use `v % 1.0 == 0.0` for a whole-number check.
- Assignments as the last statement of a `when` branch inside a lambda with an inferred type can fail to compile. Give the lambda a `(…) -> Unit` type or use if/else.
- A property `var host` makes a JVM setter `setHost`, which clashes with a function you name `setHost(...)`.
- Use `rememberUpdatedState` for callbacks used inside `pointerInput(Unit)`.
- Widget layouts can't contain a plain `View` (use an empty `FrameLayout` for a hairline), or the home screen says "Can't load widget". Check a widget on a home screen, since the build won't catch it.
- Give each LazyColumn item a single root (wrap several children in a Column).
- Verify library package names against the library's samples rather than memory. ML Kit Digital Ink 19.0.0 is `com.google.mlkit.vision.digitalink.recognition`.
- On Android 17, `ACTION_PROCESS_TEXT` (the select-text menu) didn't show third-party apps on this phone. Use the Share sheet (`ACTION_SEND`) instead.

## New app checklist
1. Copy the build files from mbDrawer: `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `.gitignore`, `gradlew`, `gradlew.bat`, `gradle/`, `app/build.gradle.kts` (rename the package). Keep `gradlew` executable.
2. Write the app with the look block, a theme toggle, and `README.md` plus `NOTES.md`.
3. Add its icon to `ICONS` in `tools/make_icons.py` and run `python3 tools/make_icons.py . /tmp/icon-preview`. Look at the preview.
4. Add a row to the root `README.md` and an entry to `APP_IDEAS.md`.
5. Build it.

## Rules
- **Public repo:** never commit secrets, tokens, keys or personal data. Keys go in each app's gitignored `local.properties`. Keep personal details (Mark's hostnames, network names, badges, cards) out of code, docs and commit messages.
- **Git:** work on a branch and open a pull request. Don't merge, push to `main`, force-push or rewrite history unless Mark says so. Mark syncs his Mac with `git fetch && git reset origin/main` (or `git pull`).
- Repo settings such as visibility are Mark's to change, not a session's.
- Don't add analytics, ads, network calls or permissions an app doesn't need. Ask for runtime permissions when the feature is used, with a plain explanation and a way to Settings if refused.
