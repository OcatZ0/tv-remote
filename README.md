# TV Remote

Control an Android TV, Google TV box or Android projector from your phone over Wi-Fi. No app to install on the TV: the phone talks to it over ADB and starts a small helper process there.

<p align="center">
  <img src="docs/screenshots/remote.png" width="200" alt="Remote">
  <img src="docs/screenshots/touchpad.png" width="200" alt="Touchpad">
  <img src="docs/screenshots/play.png" width="200" alt="Play">
</p>
<p align="center">
  <img src="docs/screenshots/apps.png" width="200" alt="Apps">
  <img src="docs/screenshots/system.png" width="200" alt="System">
  <img src="docs/screenshots/tv-list.png" width="200" alt="TV list">
</p>

## Features

- **Remote:** D-pad, OK, back, home, mute, media keys and volume. The phone volume keys control the TV volume too.
- **Touchpad:** drag to move a mouse cursor on the TV, tap to click, two fingers to scroll.
- **Keyboard:** type on the phone and the text goes straight to the TV.
- **Play:** search songs or YouTube videos and play them on the TV. Share a YouTube or Spotify link (track, album or playlist) to the app to queue it.
- **Apps:** launch any installed TV app, pin favorites.
- **System:** live CPU and memory stats, heaviest processes, brightness, sleep timer, screen rotation, TV screenshot, sleep and power off.
- **Multiple TVs:** save several TVs and switch between them.
- Latency badge shows the round trip to the TV.
- English and Indonesian.

Some System features only show up when the TV supports them (for example brightness and screen rotation need firmware that exposes them).

## Requirements

- Phone: Android 8.0 or newer.
- TV: Android TV / Google TV with Developer options. Phone and TV on the same network.
- One of:
  - **Network debugging** (ADB over TCP, usually port 5555), or
  - **Wireless debugging** (Android 11 and newer), paired once with a pairing code.

## Setup

1. On the TV open **Settings > About > Build** and press OK 7 times to unlock Developer options.
2. In **Developer options** turn on **USB debugging**, then **Network debugging** if it is listed.
3. Find the TV IP address in **Settings > Network**.
4. In the app tap the TV icon (top right), **Add TV**, enter the name, IP and port, then **Save & connect**.
5. The TV asks to allow debugging. Tick **Always allow** and choose **Allow**.

No network debugging on your TV? Turn on **Wireless debugging** instead and use the pairing option when adding the TV. Pairing uses the pairing port and code once; after that the app connects with the IP and the connection port shown on the Wireless debugging screen.

## How it works

The app connects with [libadb-android](https://github.com/MuntashirAkon/libadb-android), pushes `tvremote-server.jar` to `/data/local/tmp` and runs it with `app_process`. The server runs as the shell user, injects key and mouse events, and answers commands over a single ADB stream. Nothing is installed on the TV and nothing stays running after the TV reboots.

## Install

Download the latest `app-release.apk` from [Releases](https://github.com/OcatZ0/tv-remote/releases) and install it on your phone.

## Build

Requires JDK 17 and the Android SDK.

```powershell
./gradlew assembleRelease
```

The TV-side server lives in `server/`. After changing it, rebuild the jar into the app assets:

```powershell
./server/build.ps1
```

CI builds the APK on every push to `main` and attaches it to a release when a `v*` tag is pushed.
