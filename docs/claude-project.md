# The Claude Code project for this repo

How the "Pixel apps" project in Claude Code is set up, so it can be rebuilt or adjusted. The repo's own rules are in `CLAUDE.md`, which every thread reads when it starts. Notes for each app are in its `NOTES.md`.

## 1. Create the project
1. At claude.ai/code (or the Code tab of the desktop app), open **Projects** and choose **New project**.
2. **Name:** Pixel apps. **What do you want to work on?** Native Android apps for the experiment Pixel 6 Pro.
3. **Context:** add the GitHub repository `mbolding/android-apps`. The Claude GitHub App must be installed on it, with push access from Mark's GitHub account.
4. Create it, then paste the instructions below into **Project settings > Memory > Project instructions**.

## 2. Project instructions (paste this)

```text
This project builds and maintains Mark's native Android apps (Kotlin + Jetpack Compose) for his experiment Pixel 6 Pro, in the public repo mbolding/android-apps, one folder per app. Read CLAUDE.md first, then the app's NOTES.md before changing it.

- Start from main. One branch and one pull request per piece of work, titled with the app name ("PixelCal: year view"). Never merge, push to main, or force-push without Mark saying so in the thread.
- Before calling work done, build every app you touched with tools/build.sh <App> and paste the result lines. If the build can't run (no Android SDK, Google's Maven unreachable), say so in your first message, read the code carefully instead, and never claim a build passed.
- Keep the paper-and-ink look and the writing style in CLAUDE.md. Use commas instead of em dashes.
- Keep each app's README.md (for people) and NOTES.md (for developers) current. For a new app, follow the checklist in CLAUDE.md, including the icon and the root README row.
- The repo is public: no secrets, keys or personal details in code, docs or commit messages.
- Installing on the phone happens on Mark's Mac. Run those threads on his computer (repo at ~/repos/android_pixel6) and use ./gradlew installDebug with the phone on USB.
- When you hand work to Mark, say what to try on the phone and what should happen. Keep replies short; he often reads them on his phone.
- Ask before adding a permission, a network call, or a new library. If something you need is missing, say exactly what and stop rather than guess.
```

## 3. Cloud environment
Threads run in the project's cloud environment (**Project settings > Environment**). The default one has Java and Gradle and reaches Maven Central, the Gradle servers and maven.google.com, but not dl.google.com, where Google's Maven files and the Android SDK are actually downloaded from. Make a new environment for this project:

- **Network access:** Limited, with **Allow package managers** checked, plus these in **Allowed domains**:
  ```
  dl.google.com
  dl-ssl.google.com
  ```
- **Environment variables:** `ANDROID_HOME=/opt/android-sdk`
- **Setup script:** the contents of `tools/cloud-setup.sh`. It installs JDK 25 (the Gradle daemon asks for it), the Android command-line tools, platform-tools, platform 36 and build-tools 36, and never fails the session. If it finishes in about five minutes the result is cached, so later threads start with the SDK ready.

To check it: ask the project for a thread that runs `tools/build.sh` and reports each app's line. The first build of each app downloads its Gradle and libraries, so it takes several minutes.

## 4. Threads on Mark's Mac (for installing on the phone)
- In the Claude desktop app on the Mac, open **Settings > Code** (or **Settings > Claude Code**), turn on **Let your phone and claude.ai start sessions here**, and add the folder `~/repos/android_pixel6`. Optionally turn on **Keep this computer awake for Remote Control**.
- In the project, choose **Work locally** from the **+** menu (or say the task should run on the Mac). The thread uses the Mac's Android Studio SDK at `~/Library/Android/sdk`, so `adb` and `./gradlew installDebug` work with the phone plugged in and USB debugging on.
- Threads on the Mac start with the project instructions but not its memory, and run only while the Mac is awake with the desktop app open.

## 5. First job: check the build
Once the environment is set, make this the project's first message:

```text
Run tools/build.sh and report each app's line. If an app fails, show the first error and say whether it's the environment (SDK, JDK, network) or the code. Don't change any code yet.
```

Every app should report `ok`. The first build of each app downloads Gradle and the libraries, so the whole run can take 15 to 30 minutes; later builds are much faster. If the Android SDK is missing, check the setup script's logs in `/tmp/setup-sdk.log` and `/tmp/setup-apt.log`.

## 6. The older chat project
The earlier claude.ai project "hardware." holds notes for these apps alongside microcontroller and home-lab projects. Its Android notes now live in this repo (`CLAUDE.md` and each app's `NOTES.md`), so the new project doesn't need it. It stays as it is for the hardware work.
