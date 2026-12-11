# Android apps

Small Android apps I use every day, written in Kotlin with Jetpack Compose. Several of them talk to my PC over a
private Tailscale network.

| App | What it does |
|---|---|
| `radio/` | Internet radio for the phone and Android Auto. Stations from the Radio Browser directory, falls back across its servers, pinned stations synced with the PC. |
| `radio-online/` | The public variant: built-in station list for when the directory is down, self-update from a release feed. APKs: [radio-releases](https://github.com/DavidGrubesic/radio-releases). |
| `room-light/` | Controls a Bluetooth room light: its BLE protocol, a colour grid, a home-screen widget, and "PC control" over HTTP protected by a code. |
| `room-light-pc/` | The PC side of Room Light: a top-bar bulb and panel for the Omarchy shell and a Modularity widget. PC → Tailscale → phone → Bluetooth → light. |
| `photo-to-pc/` | Camera, gallery or share → pick a chat on the PC → sent. Opens straight into the camera, also from a quick settings tile. |
| `modularity-phone/` | The phone client for Modularity, my agent app ([early public snapshot](https://github.com/DavidGrubesic/modularity-0.2)): its phone layout full screen, plus what only a phone can do (camera, clipboard, share, notices). |

![Room Light on the PC](room-light-pc/docs/bar-panel-on.png)

## Build
Each app is a Gradle project with its own wrapper. `./build-all.sh` builds every app (debug); in an app folder
`./gradlew testDebugUnitTest` runs its unit tests. `room-light-pc`: `python3 -m unittest discover -s tests`.
For the Android Auto browse-tree test, set `ANDROID_SERIAL` to one device first (connected tests otherwise run on
every attached phone). A debug build of Radio can be served from the PC (`http://<pc-tailscale-ip>:4190/radio.apk`).

Release signing reads its passwords from a file outside the repo (`radio-online/release.sh` makes it). The PC
address and key for `photo-to-pc` and `modularity-phone` come from an untracked `pc.properties`.

## Tests
Unit tests for the parts without Android in them: the light protocol, colour store, server fallback, backup list,
update check, remote API address filter; an instrumented test of the Android Auto browse tree.

## Licence
MIT, see `LICENSE`.

By [David Grubešić](https://github.com/DavidGrubesic).
