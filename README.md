# Kaimux

Kaimux is a Termux fork for Android with a redesigned interface and a dashboard around the
terminal. The shell, packages, plugins, and hardware keyboard behaviour come from upstream
Termux; Kaimux adds a home screen, file browser and editor, a music player with switchable
sources, and GitHub access.

- Package name: `com.kaimux`
- Version: `0.118.0`, based on Termux `0.118.0`
- Minimum Android: 7
- License: GPL-3.0

## Features

- **Terminal**: full Termux terminal, sessions in a glass rail, extra-keys toolbar with
  Keys/Type tabs, dynamic Material 3 color, independent terminal palette. The rail and
  the sessions drawer have a Home button back to the dashboard, and every other screen
  carries the same top-left back arrow.
- **Home**: wallpaper with scrim, terminal status, quick tiles, live device status
  (battery, storage, memory, network, uptime), file shortcut, and an upstream release check.
- **Files**: browse the Kaimux home and shared storage, create folders and text files,
  upload through the system picker, rename, move, delete, share, and inspect details.
- **Editor**: monospace text editor with unsaved-change prompt; refuses binary files and
  anything over 2 MB.
- **Music**: local library, Navidrome/Subsonic, JioSaavn, Audius, Monochrome,
  Openverse, and Radio Browser sources, queue, background playback with notification
  controls, and synced lyrics from local `.lrc` files or LRCLIB. The music UI is
  Jetpack Compose following Mochy Music's flagship player/home design. Visual language inspired by
  [Mochy Music](https://github.com/realidkroo/Mochy-Music) (GPL-3.0).
- **GitHub**: connect a personal access token, browse repositories, and reuse the same token
  from the terminal through `~/.config/kaimux/github_token` and `kaimux-github`.

## Install on a phone

Kaimux is a separate package from Termux, so it installs alongside it. Uninstall the
official app only after you have backed up what you need; the new app creates its own prefix
under `/data/data/com.kaimux`.

1. Copy `Kaimux-arm64-v8a.apk` to an arm64 phone and open it, or run
   `adb install Kaimux-arm64-v8a.apk`. Enable installation from unknown sources when asked.
   `Kaimux-universal.apk` is the fallback for other architectures.

Screenshots (emulator, build b43):

| Home | Music | Player |
| --- | --- | --- |
| ![Home](docs/screenshots/home.png) | ![Music](docs/screenshots/music.png) | ![Player](docs/screenshots/player.png) |

Current build artifacts (debug, v0.118.0):

| File | Size | SHA-256 |
| --- | --- | --- |
| `Kaimux-arm64-v8a.apk` | 69,351,973 B | `2bff5aed74c57e050d4ce230301074f69b9e737534479c05266978bdd2cf3785` |
| `Kaimux-universal.apk` | 155,784,776 B | `6bce84e66b1615c50e8a639769d5de1bad6fc03dcf11c491037df65a684b0ad5` |
2. Launch Kaimux and let the first-run screen download the official bootstrap. It is a large
   download; keep the screen open until the shell prompt appears.
3. Run `termux-setup-storage` if you want access to shared storage.

### Moving from Termux

In the official Termux app, before uninstalling:

```sh
termux-backup /sdcard/termux-prefix.tar.gz          # package prefix, optional archive
tar czf /sdcard/kaimux-home.tar.gz -C ~ .           # your home directory
pkg list-installed | cut -d/ -f1 > /sdcard/kaimux-packages.txt
```

Uninstall Termux (and any Termux plugins) after the copies finish. Then install Kaimux, open
a terminal, and restore the home directory:

```sh
cd ~
tar xzf /sdcard/kaimux-home.tar.gz
grep -rlI '/data/data/com.termux' ~ | xargs -r sed -i 's#/data/data/com.termux#/data/data/com.kaimux#g'
pkg update
while read -r pkg; do pkg install -y "$pkg"; done < /sdcard/kaimux-packages.txt
```

Do not restore the Termux `$PREFIX` archive: packages must be reinstalled so their compiled
paths point at `/data/data/com.kaimux`. Scripts and dotfiles in `$HOME` are safe after the
`sed` rewrite above.

## Music sources

Open Music, tap the source pill under the greeting, and pick one:

| Source | What it needs |
| --- | --- |
| Local library | Audio files in `~/Music`, `~/storage/music`, or the device Music folder, plus audio permission |
| Navidrome / Subsonic | Server URL, user, and password; works over HTTP on a LAN or HTTPS elsewhere |
| JioSaavn | Internet access; searches the public JioSaavn catalog, no account |
| Audius | Internet access; searches the public Audius catalog, no account |
| Openverse | Internet access; Creative Commons audio, full tracks, no account |
| Radio Browser | Internet access; stations come from `radio-browser.info` |

JioSaavn and Audius open with a browse list (trending or charts) and switch to search as
soon as you type. Browse cards are quick picks; the list below continues after them
(local songs are listed A-Z under Recently added). Monochrome opens with a Suggested list (merged popular searches); its
Cloudflare check only appears when you press play without a session, and Openverse with featured Creative Commons
tracks; both switch to search as soon as you type. Streams are AAC,
MP3, or FLAC and play in the same player, queue, and notification.

The player shows a LIVE label and hides seeking for live streams. Lyrics come from a
`.lrc` file next to the audio file when present, otherwise from LRCLIB (cached on
device), and open inline in place of the cover with tap-to-seek. Search stays pinned
at the top with a clear button, recent searches, and per-source suggestions.

## GitHub

Open the GitHub tab, paste a personal access token, and connect. The token is validated
against GitHub before anything is stored. It is kept in private app preferences and mirrored
to `~/.config/kaimux/github_token` with owner-only permissions, together with a helper:

```sh
kaimux-github whoami
kaimux-github repos
kaimux-github api user/repos
kaimux-github clone owner/repo [dir]
kaimux-github token
```

For private repositories the classic token needs the `repo` scope. Fine-grained tokens must
allow repository contents and metadata for the repositories you want to see. Public read-only
work needs no scopes. Disconnecting in the app deletes the token file and the helper.

## Files and updates

The Files tab opens at the Kaimux home. The folder icon in the toolbar jumps to internal
storage, and Upload uses the system document picker so no storage permission prompt is
needed there. The App card on the home screen sets or resets the wallpaper and opens the
regular Termux settings.

The update card checks the upstream Termux release feed. It reports when a newer Termux base
exists and links to the release notes; it does not install a foreign APK over Kaimux.

## How the prefix relocation works

Termux packages are compiled with `/data/data/com.termux` baked into binaries, scripts, and
shebangs. Kaimux keeps the official bootstrap download, then rewrites a copy at runtime:

- A small native helper (`tools/kaimux-relocate.c`, bundled per ABI under
  `app/src/main/assets/kaimux-relocate/`) swaps the 21-byte prefix in place. Both strings
  have the same length, so ELF offsets and file sizes stay valid. It is built as a dynamic
  PIE because Android's linker and `termux-exec` reject `ET_EXEC` helpers.
- The bootstrap tree is moved to `/data/data/com.kaimux/files`, symlinked prefix entries are
  fixed, and the terminal starts from the relocated prefix.
- A dpkg `Pre-Install-Pkgs` hook runs the same tool over downloaded `.deb` payloads and
  renames `data/data/com.termux` entries before dpkg unpacks them, which keeps `pkg install`
  working for the whole repository.

## Build

Requirements: JDK 17+, Android SDK with build tools and platform 35, and network access for
Gradle dependencies.

```sh
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export TERMUX_SPLIT_APKS_FOR_DEBUG_BUILDS=0
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/termux-app_apt-android-7-debug_universal.apk`.

The relocation tool is prebuilt in the source tree. To rebuild it with the NDK, compile
`tools/kaimux-relocate.c` once per ABI as a dynamic PIE, for example:

```sh
NDK=/path/to/android-ndk
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang"
"$CC" -O2 -fPIE -pie -o app/src/main/assets/kaimux-relocate/arm64-v8a tools/kaimux-relocate.c
```

Use `armv7a-linux-androideabi24-clang`, `i686-linux-android24-clang`, and
`x86_64-linux-android24-clang` for the other three assets. Do not add `-static`:
Termux's preload library refuses static `ET_EXEC` helpers when apt invokes the hook.

## Credits and license

- [Termux](https://github.com/termux/termux-app) app and [termux-packages](https://github.com/termux/termux-packages)
  bootstrap, GPL-3.0. Kaimux is an independent fork and is not affiliated with the Termux
  maintainers.
- [Mochy Music](https://github.com/realidkroo/Mochy-Music), GPL-3.0, for the player visual
  language, queue model, source-switching idea, and the JioSaavn catalog approach.
- [Audius](https://audius.co) for the public streaming API.
- Material Components for Android and AndroidX.

Kaimux is distributed under GPL-3.0. See `LICENSE.md`.
