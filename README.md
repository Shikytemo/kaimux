# Kaimux

Kaimux is a Termux fork for Android with a redesigned interface and a dashboard around the
terminal. The shell, packages, plugins, and hardware keyboard behaviour come from upstream
Termux; Kaimux adds a home screen, file browser and editor, a music player over one merged
Monochrome + SoundCloud catalog, a configurable Kaimux Agent, and GitHub access.

- Package name: `com.kaimux`
- Version: `0.118.0`, based on Termux `0.118.0`
- Minimum Android: 7
- License: GPL-3.0

## Screenshots

| Home | Music | Kaimux Agent |
| --- | --- | --- |
| ![Kaimux Home](docs/screenshots/home.png) | ![Kaimux Music](docs/screenshots/music.png) | ![Kaimux Agent empty state](docs/screenshots/ai.png) |

## Features

- **Terminal**: full Termux terminal, sessions in a glass rail, extra-keys toolbar with
  Keys/Type tabs, and an independent terminal palette. A floating pill navbar with
  always-visible labels moves between Home, Files, Music, GitHub, and Terminal.
- **Home**: greeting, terminal session status with one-tap shell, quick tiles, live device
  status (battery, storage, memory, network, uptime), and an upstream release check.
  First run opens a short Indonesian onboarding (name, terminal/music/GitHub entry
  points, storage permission); existing users skip it automatically. The interface is
  Indonesian-first across Home, Music, Files, Settings, dialogs, and notifications.
- **Files**: browse the Kaimux home and shared storage, create folders and text files,
  upload through the system picker, rename, move, delete, share, and inspect details.
- **Editor**: monospace text editor with unsaved-change prompt; refuses binary files and
  anything over 2 MB.
- **Music**: one merged Monochrome + SoundCloud catalog, no account needed. Search songs,
  artists, and albums across both, with loved tracks, history, downloads, queue, background
  playback with notification controls, and synced lyrics. Recommendation cards show the
  title, artist, and the honest reason the track was picked (for example because of an
  artist you love, your chosen taste, or an Agent pick); when there is no personal reason,
  the shelf is labelled as plain picks instead of pretending. Empty states explain the
  next step (loved, history, downloads, lyrics, radio), stale saved state is pruned
  instead of shown broken, and partial downloads are never claimed as finished. Visual language inspired by
  [Mochy Music](https://github.com/realidkroo/Mochy-Music) (GPL-3.0).
- **Kaimux Agent**: chat, exact terminal commands, error explanations, summaries,
  translation, a read-only Plan mode, approval policies (Tanya Dulu / Terima Edit /
  Aman Saja / YOLO), diff review and undo, memory, skills, MCP, and parallel tools.
  Answers come in Indonesian and use your own configurable provider API key kept on
  the device; the first screen leads with tappable example prompts, and music keeps
  working without a key. The Agent screen is a dark stage like Music.
- **Accessibility and loading**: primary touch targets are at least 48dp, selected state
  is never colour alone, and every loading screen (catalog, AI, GitHub, Files, editor,
  bootstrap) has an honest Indonesian label plus a watchdog timeout into a retryable
  error state instead of an endless spinner.
- **GitHub**: connect a personal access token, browse repositories, and reuse the same token
  from the terminal through `~/.config/kaimux/github_token` and `kaimux-github`.

## Install on a phone

Kaimux is a separate package from Termux, so it installs alongside it. Uninstall the
official app only after you have backed up what you need; the new app creates its own prefix
under `/data/data/com.kaimux`.

1. Copy `kaimux-universal.apk` to the phone and open it, or run
   `adb install kaimux-universal.apk`. Enable installation from unknown sources when asked.
2. Launch Kaimux; it opens on Home. The first time you open the terminal, Kaimux downloads
   the official bootstrap. It is a large download; keep the screen open until the shell
   prompt appears.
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

## Music catalog

Music is one catalog, not a source switcher: Monochrome and SoundCloud results are merged
into a single search and home feed, and duplicates are folded together. No account is
needed; internet access is. Monochrome may ask for a one-time "verify you are human"
check before it streams; Kaimux keeps that session afterwards.

The home feed mixes lanes such as popular artists, picks related to your loved tracks and
recent plays, and discovery. Every recommendation card carries the reason its lane picked
it, in Indonesian, such as "Karena kamu suka …" (because you like …) or "Pilihan Agent
buatmu" (an Agent pick for you). Starter picks on a fresh install are labelled plainly as
"Lagu pilihan" rather than dressed up as personal.

Loved, History, and Downloads sit above the feed. Playback continues in the background
with notification controls, and the player shows synced lyrics when they are available.

## Kaimux Agent

Open Kaimux Agent from Home or Lainnya. Modes cover Agent (full tool loop), Plan
(read-only investigation and a written plan), chat (Ngobrol), terminal commands
(Perintah), error explanations (Jelaskan error), summaries (Ringkas), and translation
(Terjemah), and answers come back in Indonesian. Terminal mode gives the exact command
first, then the explanation. Runs keep going in the background while you open other
pages, and agent terminal tabs are reused and cleaned up automatically.

Kaimux Agent uses your own API key for any OpenAI-, Anthropic-, or Gemini-compatible
provider configured in Provider & Model AI. The empty state shows example prompts first;
set your provider when you are ready. The key stays on the device, and everything else,
music included, works without one.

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

- A small static tool (`tools/kaimux-relocate.c`, bundled per ABI under
  `app/src/main/assets/kaimux-relocate/`) swaps the 21-byte prefix in place. Both strings
  have the same length, so ELF offsets and file sizes stay valid.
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
`tools/kaimux-relocate.c` once per ABI as a static PIE, for example:

```sh
NDK=/path/to/android-ndk
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang"
"$CC" -O2 -static -fPIE -pie -o app/src/main/assets/kaimux-relocate/arm64-v8a tools/kaimux-relocate.c
```

Use `armv7a-linux-androideabi24-clang`, `i686-linux-android24-clang`, and
`x86_64-linux-android24-clang` for the other three assets.

## Credits and license

- [Termux](https://github.com/termux/termux-app) app and [termux-packages](https://github.com/termux/termux-packages)
  bootstrap, GPL-3.0. Kaimux is an independent fork and is not affiliated with the Termux
  maintainers.
- [Mochy Music](https://github.com/realidkroo/Mochy-Music), GPL-3.0, for the player visual
  language and queue model.
- Monochrome and SoundCloud for the public catalogs behind the merged music feed.
- Material Components for Android and AndroidX.

Kaimux is distributed under GPL-3.0. See `LICENSE.md`.
