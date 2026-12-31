# Aurora Keep

## Unreleased (1.3.7)

- Give cold Shizuku/virtual-display startup up to 18 seconds on slower or memory-constrained devices.
- Keep the viewer open with a clear retry/back message if Shizuku does not answer, instead of silently finishing the viewer.
- Add a 14-second Shizuku daemon bind timeout so failed bindings do not leave launch requests stuck indefinitely.

### Install note for 1.3.7

Version 1.3.7 is signed with a new release key because the previous private signing key was unavailable. Android cannot install it as an in-place update over v1.3.6: uninstall v1.3.6 first, then install v1.3.7. Uninstalling clears Aurora Keep's local preferences. Keep the new release keystore backed up and use it for every later release; then the in-app updater can install future updates normally.

Runs an installed Android app or game inside an isolated virtual display backed by a persistent Shizuku daemon, so it keeps running in the background — even while you switch to other apps, lock the phone with the screen off (not powered off completely), or swipe Aurora Keep out of Recents.

Unlike full Android emulators or virtual machines, Aurora Keep does not clone the OS or duplicate app storage. It runs a single active session using the app already installed on your phone.

> **Shizuku required.** No root access is needed, but [Shizuku](https://shizuku.rikka.app/) must be running (via Wireless Debugging or USB ADB) to host the virtual display daemon and forward input.

<p align="center">
  <img src="docs/screenshots/home-live.png" width="245" alt="Aurora Keep v1.3.0 home screen with compact Dynamic Pill and Roblox streaming in the virtual display card" />
  &nbsp;
  <img src="docs/screenshots/home-idle.png" width="245" alt="Aurora Keep v1.3.0 idle screen on OLED black with liquid-glass controls" />
  &nbsp;
  <img src="docs/screenshots/settings.png" width="245" alt="Aurora Keep v1.3.0 settings tab showing System, Display, Session, Dynamic pill toggle, and version info" />
</p>

<p align="center">
  <img src="docs/screenshots/viewer-controls.png" width="372" alt="Fullscreen viewer displaying FPS, network speed, and the liquid-glass 7-action control strip" />
  &nbsp;
  <img src="docs/screenshots/viewer-autotap.png" width="372" alt="Fullscreen viewer showing the auto-tap interval panel and crosshair reticle" />
</p>

<p align="center">
  <sub>UI renders mirroring Aurora Keep v1.3.0 (incorporating a Roblox frame captured on Redmi 14C, HyperOS 3 / Android 16).</sub>
</p>

## Download

Get the latest signed APK from [Releases](https://github.com/michinini/aurora-keep/releases/latest).

Aurora Keep checks GitHub Releases automatically when opened and displays an inline update prompt with download progress. Tapping **Update** downloads the APK into private app cache and installs it through Android's `PackageInstaller` once **Install unknown apps** is enabled.

## Features

- Persistent Shizuku daemon (`daemon=true`) that owns the `VirtualDisplay`, CPU partial wake lock, task watchdog, and background surface parking, reconnecting automatically when you reopen Aurora Keep after swiping it from Recents
- Binder `DeathRecipient` fallback that immediately swaps the virtual display onto a draining offscreen `64x64` `ImageReader` if the app process dies, preventing stalled render queues
- OLED black + smoked liquid-glass interface with a sliding glass dock thumb, specular rim highlights, spring touch feedback, native Android 12+ blur behind floating dialogs/overlays where supported, and zero continuous blur over fullscreen gameplay
- Expanding top **Dynamic pill** inside the app for quick `Open`, `Auto-tap`, and `Stop` controls from any tab, plus an optional floating notch overlay while a session runs in the background (off by default; swipe up to dismiss until your next background hop)
- Live preview card on the Device tab showing the active display in real time; double-tap the card (or tap **Open**) to enter fullscreen, and return via **Home** inside the viewer bar without interrupting the session
- Automatic portrait and landscape rotation inside the fullscreen viewer while keeping the Home tab locked upright (horizontal streams frame centered at full width inside the preview card, with display density locked across swaps)
- Single active session by design, with a confirmation prompt before switching away from a running app
- Translucent **Tap to view again** overlay when returning to the fullscreen viewer after more than 30 seconds away while leaving the session active underneath
- Real measured FPS (counted from unique `TextureView` frame timestamps while viewing, and acquired `ImageReader` buffers while parked) alongside live network throughput (`TrafficStats`)
- Optional per-session auto-tap with a draggable target marker, test trigger, and intervals from `2 s` to `15 m` executed inside the Shizuku daemon so it keeps firing in the background or with the screen off (off by default)
- Adjustable **Scale** (`45%`, `60%`, `75%`, `100%`), **FPS cap** (`30`, `60`, `Max`), **Idle FPS** (`5`, `10`, `15`, `30`), and **Boost** mode (`deviceidle whitelist`, background app-ops, standby bucket `active`, `cmd game mode performance`, and fixed performance mode reverted when stopped)
- Plain Java built directly with Android SDK command-line tools (no Gradle wrapper)

## Requirements

- Android 11 (API 30) or newer
- [Shizuku](https://shizuku.rikka.app/) started via Wireless Debugging or ADB
- **Unrestricted battery** for **both Aurora Keep and Shizuku** (strongly recommended so Android and OEM battery savers do not kill the background bridge or session while the screen is off)
- **Notifications** on Android 13+ (for persistent session controls)
- **Active internet connection** while the screen is off for online apps or games (disable OEM sleep policies that cut Wi-Fi or mobile data when locked; Aurora Keep itself runs locally and only uses the network for in-app update checks)
- **Display over other apps** (optional, only if you turn on **Dynamic pill** for background notch status)
- **Install unknown apps** (optional, only for in-app updates)

## Setup

1. Install and start **Shizuku**.
2. Install `AuroraKeep.apk` from [Releases](https://github.com/michinini/aurora-keep/releases/latest).
3. Open **Settings** inside Aurora Keep to approve Shizuku, enable unrestricted battery, and allow notifications — and set **Shizuku** itself to unrestricted battery in Android's app settings too.
4. Pick the app or game you want in **Apps** (or from the **Device** screen) to start a session.
5. In the fullscreen viewer, tap the thin pill along the right edge for **Home**, **Back**, **Rotate**, **Auto-tap**, **FPS**, **Hide**, and **Stop**.

Pressing **Hide** (or leaving via Android gestures / turning off the screen) keeps the session alive. Pressing **Stop** ends the virtual display, force-stops the target app, releases locks, and reverts performance flags.

## Building from source

Requires `aapt2`, `javac` (JDK 11 target), `d8`, `apksigner`, Python 3 (for 4-byte ZIP alignment of `resources.arsc` and `classes*.dex`), and an Android SDK stub JAR (`tools/android.jar`, API 35 tested, or override with `ANDROID_JAR`). Shizuku 13.1.5 bindings are included in `libs/`.

```sh
sh build.sh
```

To sign with your own keystore:

```sh
KEYSTORE_PATH=/path/to/release.jks \
KEY_ALIAS=mykey \
KEYSTORE_PASS=changeit \
sh build.sh
```

By default, the build script reads `~/.config/aurora-keep/signing.env` and uses `~/.config/aurora-keep/aurorakeep-release.p12` when present. `AURORA_KEEP_SIGNING_ENV` can point at another private env file. Reuse and securely back up the same keystore for every release so Android allows in-place updates from the built-in updater. Never commit the keystore or its password.

## Notes

- Tested primarily on a Redmi 14C (MediaTek MT6769, HyperOS 3 / Android 16). Aggressive OEM battery savers may still throttle GPU or network activity after extended screen-off periods, and Android's low-memory killer can terminate apps when physical RAM runs out.
- Locking the phone / turning the display off normally keeps the session alive; powering the phone off completely or restarting ends the session and stops Shizuku (which has to be started again after reboot, since no root is used).
- Swiping away Aurora Keep's own card in Recents leaves the Shizuku daemon running, but OEM global **Clear all (`×`)** RAM-cleaner buttons (such as on HyperOS/MIUI without Recents app-lock or root) run at system level and may still terminate the game's process directly or pause Shizuku until battery restrictions are disabled for both apps.
- Aurora Keep runs everything directly on your phone rather than on a cloud server, so keep the device online (Wi-Fi or mobile data allowed in sleep mode) if the app or game stays connected to a server.
- Because this launches the real installed package rather than a cloned container, only one instance runs at a time.
- If a game detects secondary virtual displays, debugging tools, or restricts automated tapping in its terms of service, keep **Auto-tap** off or avoid using it in competitive modes.
- In-app updates only follow HTTPS downloads on GitHub release hosts and check the APK ZIP signature before passing the file to `PackageInstaller`.

## License

[MIT](LICENSE)
