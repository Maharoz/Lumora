# Lumora

Lumora is an offline course player. Point it at a folder of downloaded course videos and it turns the folder into a course you can work through. It has sections, a lecture list, progress tracking, subtitles, notes, and resume where you left off. No account, no internet, no server.

There is a Windows desktop app and an Android app. When both are on the same Wi-Fi, they sync which lectures you have completed.

## Features

**Desktop (Windows, Electron)**
- Library of your courses, with a progress bar for each
- Sections and lectures built from the folder structure
- Remembers your position in every lecture and resumes from there
- Mark lectures complete; it marks them automatically and moves to the next lecture when one ends
- Subtitles from `.srt` or `.vtt` files placed next to the video
- Playback speed from 0.5× to 2×, remembered between sessions
- Notes for each lecture, and a Resources tab that opens PDFs, zips, slides and other files in the course folder
- Keyboard shortcuts (see below)
- Built-in sync server for the Android app

**Android (Kotlin, Jetpack Compose, Media3 ExoPlayer)**
- The same folder scanning, sections and lecture list as on the desktop
- Resume position, playback speed and autoplay
- Picture-in-picture
- Wi-Fi sync with the desktop app

## How it works

### Folder → course

Lumora reads a course folder like this:

```
My Course/
├── 01 Welcome.mp4               → section "Introduction"
├── 01 Getting Started/
│   ├── 01_Install.mp4
│   ├── 01_Install.srt           → subtitles for 01_Install.mp4
│   ├── 02 First steps.mp4
│   └── cheatsheet.pdf           → shown under Resources
└── 02 Advanced/
    └── 01 Deep dive/
        └── 01 Intro.mkv         → section "Advanced / Deep dive"
```

- Each folder that contains videos becomes a **section**. Nested folders become sections named like `Parent / Child`.
- Videos directly inside the course folder go into an **Introduction** section.
- Files and folders are sorted in **natural order**, so `2` comes before `10`.
- Leading numbers and underscores are removed from titles: `01_Install.mp4` → "Install".
- A subtitle file is matched to a video when its name starts with the video's file name.
- Supported video files: `.mp4 .mkv .webm .mov .m4v .avi .ogv`. Android also plays `.3gp` and `.ts`.

Lumora never changes the course folder. Your progress is stored separately:
- Desktop: `%APPDATA%\Lumora\courseplayer-data.json`
- Android: the app's private storage

### Text courses (HTML)

A folder that holds an HTML course page and **no videos** opens as a text course:

```
MCP course/
├── MCP course.html          → opened by the desktop app
└── MCP course mobile.html   → opened by the Android app
```

- The Android app prefers a page whose name ends in `mobile` (`… mobile.html`, `…-mobile.html`, `…_mobile.html`). The desktop app prefers the other page. Each falls back to whichever page exists.
- The page runs as it is: its own navigation, quizzes and saved progress (in the page's browser storage).
- The progress bar in the library is filled when the page answers the `claude:export` event with one row per lesson and a `Completed: yes/no` column. Pages without it still open; the card just shows "Text course".
- Desktop runs the page in a sandboxed view with no access to Lumora or your files. Links to websites open in your browser.
- Text-course progress stays on each device; it is not part of phone ↔ PC sync.

### Sync between phone and PC

```
 Android                                   Windows desktop
 ───────                                   ───────────────
 UDP broadcast "LUMORA_DISCOVER"  ──────▶  :47801
                                  ◀──────  "LUMORA_HERE 47800 <pc-name>"
 POST /lumora/sync (local changes) ─────▶  :47800  merge, save
                                  ◀──────  full completed-marks for all courses
```

- The **PC is the main copy** of your progress. The phone sends only the changes it has not synced yet, and then takes the PC's state.
- Courses are matched by **folder name**, and lectures by their **path inside the folder**. The course can live at different paths on the two devices, as long as the folder names and the layout inside them match.
- Conflicts are settled by timestamp: the most recent mark wins.
- If the phone has a course the PC has not opened yet, the PC keeps that progress. It is applied when you add the same course on the PC.
- Only the completed marks are synced. Resume positions and notes stay on each device.
- If discovery does not find the PC, enter the PC's IP address in the app. The desktop app shows its IP addresses.

> Windows Firewall must allow Lumora on **private networks** (TCP 47800 and UDP 47801). Windows usually asks the first time the app runs.

## Getting started

### Desktop

Requires [Node.js](https://nodejs.org/) 18 or later.

```bash
npm install
npm start          # run in development
npm run dist       # build a Windows installer into dist/
```

### Android

Requires Android Studio (or JDK 17 + Android SDK 35).

```bash
cd android
./gradlew assembleDebug        # APK in android/app/build/outputs/apk/
```

Minimum Android version is 8.0 (API 26). The app asks for **All files access** so it can read course folders anywhere on the device.

## Keyboard shortcuts (desktop)

| Key | Action |
| --- | --- |
| `Space` / `K` | Play / pause |
| `←` / `→` | Back / forward 5 seconds |
| `↑` / `↓` | Volume up / down |
| `F` | Fullscreen |
| `M` | Mute |
| `C` | Subtitles on / off |
| `Shift+N` / `Shift+P` | Next / previous lecture |
| `>` / `<` | Faster / slower |

## Project structure

```
main.js        Electron main process: folder scanning, data storage, IPC
preload.js     Safe bridge between the UI and the main process
sync.js        LAN sync server (HTTP 47800, UDP discovery 47801)
src/           Desktop UI (HTML, CSS, JavaScript)
android/       Native Android app (Kotlin + Jetpack Compose)
Mobile/        Earlier .NET MAUI version of the mobile app, without sync
branding/      Logo and icon source files
build/         Icon used by the Windows installer
```

## License

Personal project. No license has been chosen yet.
