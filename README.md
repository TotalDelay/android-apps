# Android apps

David's Android apps, built in Modularity.

- `radio/`: Radio, an internet radio player for the phone and Android Auto (stations from Radio Browser).
  Pinned stations stay the same as the PC's Modularity radio, through the phone door (`/radio/pins`).
  APK: `http://<pc-tailscale-ip>:4190/radio.apk`. Test the Auto browse tree with `BrowseTreeTest`, and always
  set `ANDROID_SERIAL=emulator-5554` first (connected tests otherwise run on every attached phone).
