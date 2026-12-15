# Sindbad Launcher

An independent Android launcher for **Minecraft: Java Edition**, built for phones that were never meant to run it.

Sindbad Launcher is a fork of [Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2) by MovTery and contributors, which is where the launcher core, the UI framework and most of the code come from. This repository is the Sindbad build: it keeps upstream's engine work and adds the things described below. See [NOTICE.md](NOTICE.md) for exactly what this fork changes and for the third-party components it adds.

**Download:** [latest release](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/latest)

## What it does

- Runs Minecraft: Java Edition on Android, using [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher)'s launch core the same way upstream does.
- Installs and manages several versions side by side, with mods, resource packs, shaders, worlds and servers per version.
- Downloads game files, mod loaders, mods, packs and Java runtimes from inside the app.

## What this fork adds

- **Arabic UI.** The launcher's own screens are translated and reviewed in Arabic, not machine-translated, and Arabic is treated as a first-class language rather than a fallback.
- **A profile for 3 GB phones.** A low-end video profile applied once on first launch, plus a per-version low-end button that rewrites that version's `options.txt` with a backup you can restore in one tap.
- **Java runtimes inside the APK.** Every build carries Java 8, 17, 21 and 25 for its architecture, so a fresh install can launch a game without downloading a runtime first. The on-demand "light" build is retired: on a real phone it never offered the runtimes for install.
- **Crash analysis that names the mod.** When a launch dies, the launcher reads the crash report and the log, matches what the exception names against your mods folder, and tells you which mod it was instead of showing a wall of log.
- **Screen recorder.** Start and stop from the in-game menu, with a foreground service so recording survives the game window.
- **Local capes** for offline and ely.by accounts, picked from your phone's gallery. Microsoft accounts keep their Mojang cape.
- **Export out of the sandbox.** Send single files or a whole folder from the file manager to a folder you choose in the system file picker.
- **Backup and restore** of settings, accounts, skins and capes.
- **A Rust fingerprint path** for mod hashing (SHA-1 and CurseForge's MurmurHash2) with the original Kotlin implementation kept as a fallback and a parity test in CI.
- **Horizon**, an experimental second engine (MIT), available on arm64 from Settings. The Java launch path is unchanged and remains the default.
Work in progress on the `4.0-foundation` branch, not in a release yet: per-version resolution scale (so a heavy modpack can render lower without dragging the vanilla instance next to it down), per-launch performance and crash records, a version screen that shows them, and a decision layer that may only suggest changes — never apply them — until it is approved. Nothing in a shipped build changes a setting by itself.

## Install

1. Open the [latest release](https://github.com/midjdhhjddjdjd-source/SindbadLauncher/releases/latest).
2. Pick the APK for your phone's CPU architecture — `arm64` covers almost every phone made since 2017, `armeabi-v7a` is for older 32-bit devices, `x86`/`x86_64` for emulators and x86 tablets, `universal` if you do not want to think about it.
3. Take the `offline` APK. It carries the Java runtimes inside the APK, so it works with no connection at all, including the first launch. The smaller `light` APKs on older releases download the runtime on demand; that path is retired and those downloads stay only for people who already have them.
4. Install it. You will need to allow installs from your browser or file manager the first time.

The APK is signed with the Sindbad release key. It installs alongside upstream Zalith Launcher 2 — different package name (`com.sindbad.launcher`), different app.

**Tested on:** itel A70, Android 13 Go, 3 GB RAM. If it runs there, it runs on most things.

## Requirements

- Android 8.0 (API 26) or newer
- A 64-bit ARM device is strongly recommended; 32-bit works but Minecraft will be slow
- A Minecraft: Java Edition account (Microsoft), or an offline/ely.by account for offline play

## Before you add a feature here

Search for what already does it. This codebase is a fork of a complete launcher, and the thing you are
about to write very often exists already: an exporter, an importer, a downloader, a settings screen.
Two duplicate implementations were written into it in a single afternoon - a mrpack writer beside the
existing exporter, and a modpack import path beside `ModpackImporter` - and both times the existing
code was better than the new one, because it was the code that had actually been run.

`grep` for the format name, the file extension and the user-facing verb before opening a new file.

## Build it yourself

You need JDK 21, the Android SDK with NDK 27, and Rust for the native parts.

```bash
git clone https://github.com/midjdhhjddjdjd-source/SindbadLauncher.git
cd SindbadLauncher
./gradlew :ZalithLauncher:assembleDebug
```

The release APKs for all five architectures are built by the `Build CI` workflow on `release-dual-apk`, and published by `Fork Release`.

## Licence

GNU General Public License v3.0 — see [LICENSE](LICENSE). Sindbad Launcher is a modified version of Zalith Launcher 2 and is distributed under the same licence, with the additional terms of section 7 honoured: it carries a different name, a different application id, a notice that it has been modified, and the attribution in [NOTICE.md](NOTICE.md).

## Not official, not affiliated

Sindbad Launcher is not affiliated with, endorsed by or supported by the Zalith Launcher 2 project, Mojang Studios or Microsoft. Minecraft is a trademark of Mojang Synergies AB. You need to own a copy of Minecraft: Java Edition to play it. This launcher does not download the game for you and does not include it.

The upstream project this is forked from is at [ZalithLauncher/ZalithLauncher2](https://github.com/ZalithLauncher/ZalithLauncher2). Bug reports about this build belong here, not there.
