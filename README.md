# Junction

A personal Android app for playing your own copies of Final Fantasy VII, VIII and IX (PS1, US discs) on a phone.

- Game library with cover art and play time
- Touch controls in the side strips, so they don't cover the 4:3 picture
- Save states anywhere (autosave, quick save and 6 slots) plus normal memory card saves
- Built-in cheats (no random battles, max gil, items, EXP) and your own GameShark codes
- HD 2× rendering, screen filters, fast-forward, accent colour picker
- Bluetooth controller support

## Installing

Every push to `main` builds the app on GitHub Actions and publishes it under **Releases**.
On the phone, open the latest release, download `Junction-N.apk` and open it. The first time,
Android asks you to allow installs from your browser. Later builds install over the top and keep your saves.

## How it's built

- UI: Kotlin + Jetpack Compose
- Emulator frontend: [LibretroDroid](https://github.com/Swordfish90/LibretroDroid) (GPL-3.0), built from source in CI
- PS1 core: [PCSX ReARMed](https://github.com/libretro/pcsx_rearmed) (GPL-2.0), downloaded from the libretro buildbot in CI
- No BIOS is required (the core's built-in HLE BIOS is used); you can add one from your own console in Settings.

Game files are never included. You copy your own disc images into the app.
