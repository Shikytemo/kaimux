# Kaimux Glass

The design system for Kaimux, a Termux fork. The app is a terminal first: the shell,
packages, plugins, and hardware keyboard behaviour come from Termux. Around that terminal
Kaimux wraps a home dashboard, file tools, a music player, and GitHub access, all in one
soft-glass-over-ink visual language.

## Design Read

Reading this as: a developer terminal for Android power users, in a soft-glass-over-ink
visual language, dial ENERGY 2 / RHYTHM 2 / MOTION 1.

- **ENERGY 2**: the chrome is present and confident, but the terminal stays the loudest
  thing on screen. No decorative gradients, no glow, no ornamental badges.
- **RHYTHM 2**: one repeated shell (rail, terminal, toolbar) with deliberate breaks: the
  drawer and settings screen use a panel composition, the home dashboard uses a card
  stack, and the music player uses its own dark stage.
- **MOTION 1**: standard Android drawer, ripple, and pressed states only. Nothing loops,
  nothing floats, nothing animates for decoration.

## Identity

The name of the direction is **Kaimux Glass**. It treats the terminal as ink and the app
chrome as a sheet of frosted glass laid over it. The prompt glyph stays as the brand mark,
redrawn with the same chevron-and-underscore construction rather than replaced by a new
logo.

Reasons:

- The terminal is the product. Chrome that competes with ANSI output makes the app worse.
- Glass is used because chrome floats above terminal content and needs to recede; it is not
  used to make the app look "modern".
- The green fallback palette is drawn from the forest-green phosphor family long associated
  with terminals, while staying tonal and calm enough for Material 3. The music screen
  keeps a separate near-black stage so artwork and controls read the same in both themes.

### Owner override of antislop R-10

The owner explicitly asked for glassmorphism across **all** chrome: session rail, drawer,
bottom toolbar, settings cards, home dashboard cards, and dialogs. That is an intentional
override of the R-10 dose cap of one or two elements, recorded here as required by R-37.

The override does not suspend the rest of the gate. The following safeguards remain:

- Glass is **simulated** with a translucent fill, a 1dp outline, and a single top highlight.
  There is no live blur, so scrolling and typing keep full frame rate on low-end devices.
- Only chrome is glass. Terminal content, preference rows, and extra-key labels keep their
  own opaque or near-opaque backgrounds for contrast.
- Every glass surface is paired with a contrasting text color, verified in both themes.
- On the terminal screen glass is limited to four surfaces: rail, drawer, toolbar, and the
  selected session chip. The home dashboard puts its cards on the same glass tokens over a
  dimmed wallpaper. Dialogs use a stronger, near-opaque fill because live content behind a
  dialog is not useful.

## Palette

Material 3 dynamic color is applied on Android 12 and later with
`DynamicColors.applyToActivitiesIfAvailable`. On older devices, and as the base before
dynamic colors resolve, the app uses this green tonal palette.

### Light

| Token | Value | Use |
| --- | --- | --- |
| primary | `#2E6B4F` | active controls, filled buttons |
| onPrimary | `#FFFFFF` | text on primary |
| primaryContainer | `#B2F2CE` | tonal highlights |
| onPrimaryContainer | `#002113` | text on primary container |
| secondary | `#4E6355` | secondary actions |
| secondaryContainer | `#D1E8D8` | selected session, active key |
| onSecondaryContainer | `#0B1F14` | text on selected session |
| tertiary | `#3B6470` | supporting accent |
| surface | `#F7FBF5` | app surfaces |
| onSurface | `#191D19` | primary chrome text |
| onSurfaceVariant | `#404943` | secondary chrome text |
| outlineVariant | `#C0C9C0` | hairlines |
| glassSurface | `#DEFFFFFF` | rail, drawer, cards |
| glassStrong | `#F2FFFFFF` | toolbar, dialogs |
| glassBorder | `#24000000` | 1dp edge |
| glassHighlight | `#80FFFFFF` | top edge catchlight |

### Dark

| Token | Value | Use |
| --- | --- | --- |
| primary | `#96D5AF` | active controls |
| onPrimary | `#003823` | text on primary |
| primaryContainer | `#145138` | tonal highlights |
| onPrimaryContainer | `#B2F2CE` | text on primary container |
| secondary | `#B5CCBA` | secondary actions |
| secondaryContainer | `#374B3E` | selected session, active key |
| onSecondaryContainer | `#D1E8D8` | text on selected session |
| tertiary | `#A3CDDB` | supporting accent |
| surface | `#101410` | app surfaces |
| onSurface | `#E1E4DE` | primary chrome text |
| onSurfaceVariant | `#C0C9C0` | secondary chrome text |
| outlineVariant | `#404943` | hairlines |
| glassSurface | `#DE121316` | rail, drawer, cards |
| glassStrong | `#F21C1D21` | toolbar, dialogs |
| glassBorder | `#33FFFFFF` | 1dp edge |
| glassHighlight | `#1AFFFFFF` | top edge catchlight |

The terminal palette is independent. Changing the chrome never rewrites the user's
`termux.properties` colors or the ANSI palette. The home wallpaper is likewise independent:
the scrim sits between the image and the cards, so text contrast never depends on the photo.

### Music stage

The music screens always use a near-black stage (`#070708` background with a `#CC070708`
scrim and white text) so cover art keeps its color and the player matches a dark listening
room in both system themes. Provider pills, search, and cards use `bg_music_pill` and the
Mochy-inspired rounded geometry. This is the one intentional exception to dynamic color.

## Typography

- **Chrome**: the Android system sans (Roboto on most devices), medium weight for titles,
  regular for body. Reason: it localizes with the OS, renders consistently, and stays out
  of the terminal's way. No display font was added.
- **Terminal**: the existing monospace face. Reason: character-cell alignment is a hard
  requirement of a terminal emulator.
- **Music**: system sans for the greeting and track titles, monospace for metadata
  (source name, duration, labels) so numbers line up.
- Scale: 20sp drawer title, 14sp session row, 12sp labels and chips, 13sp extra keys; 30sp
  music greeting, 18sp track rows, 10sp uppercase monospace metadata.

## Shape and spacing

Radii: 28dp drawer outer edge, 20dp rail and settings panel, 20dp home cards, 16dp home
hero card, 14dp session rows, 12dp text input, 10dp chips and extra keys, pill radius for
music controls. Nothing is a pill except controls that need a round hit area and the
Mochy-inspired music controls.

Spacing scale: 4, 8, 12, 16, 20dp. The rail uses 6dp outer margins so it reads as a floating
sheet; the drawer uses 20dp inner padding; session rows use 14dp vertical padding to meet
the 44dp touch target. The home dashboard uses 16dp outer margins and 14dp card spacing.

## Layout

Terminal screen:

```
+--------------------------------------------------+
|  (menu)  [ session chip ] [ chip ] ...     (+)    |  glass rail
+--------------------------------------------------+
|                                                  |
|                 terminal (ink)                   |
|                                                  |
|  +--------------------------------------------+  |
|  |  Keys        Type                          |  |  glass toolbar
|  |  [ key ] [ key ] [ key ] ...               |  |
|  +--------------------------------------------+  |
+--------------------------------------------------+
```

The drawer slides in from the left at 300dp. It carries the session list, a real rename
hint, and three footer actions: Settings, Keyboard, New session.

The settings screen keeps the same glass top bar, with the preference list on a glass
panel below it. Preference rows stay on the panel surface, not on individual floating
cards, because preference scanning is a list task.

### Home dashboard

```
+--------------------------------------------------+
| wallpaper (centerCrop) + vertical black scrim    |
| +----------------------------------------------+ |
| | [glyph] Kaimux                Terminal workspace | |  brand card
| +----------------------------------------------+ |
| +----------------------------------------------+ |
| | TERMINAL                                     | |
| | Your shell, one tap away                     | |  hero card (opaque ink)
| | ...preview...                                | |
| | [ Open terminal ]                            | |
| +----------------------------------------------+ |
| [ Terminal ] [ Files ] [ GitHub ]                |  quick tiles
| +----------------------------------------------+ |
| | Device status              live        [refresh] | |
| | Battery / Storage / Memory / Network / Uptime | |
| +----------------------------------------------+ |
| +----------------------------------------------+ |
| | Files ...                                    | |  files card
| +----------------------------------------------+ |
| +----------------------------------------------+ |
| | App: Wallpaper Choose|Reset, Settings, Updates | |  app card
| +----------------------------------------------+ |
|              Kaimux · based on Termux             |
+--------------------------------------------------+
| [Home] [Files] [Music] [GitHub] [Terminal]        |  glass bottom nav
+--------------------------------------------------+
```

- The wallpaper (when set) is decoded off the main thread, capped at 1600px, center-cropped
  and covered by a vertical black gradient scrim (45% top, 35% middle, 65% bottom). Without a
  wallpaper the scrim is hidden and the surface color is used.
- The bottom navigation has five labeled destinations. The middle three are real screens;
  Terminal goes to the terminal workspace. Every secondary screen carries the same
  top-left back arrow (44dp target, "Back" description) to its parent: Files, Editor, and
  GitHub toolbars, the music header and player, and the Monochrome check. The terminal
  rail starts with a Home button and the sessions drawer footer repeats it full-width, so
  the way back to the dashboard is always visible; opening the drawer hides the soft
  keyboard so the drawer keeps its full height.
- The status card refreshes on resume and on demand; bars use theme primary, labels use
  `onSurfaceVariant`, values use monospace.
- Status and navigation bars are repainted after night mode is applied
  (`KaimuxSystemBars`), so their icons always match the resolved surface color.

### Files and editor

- The browser has a glass toolbar (back, title, parent, overflow), a path line, a count,
  and a scrollable list with file name and meta (size/date or "Folder").
- Primary actions sit in two equal glass buttons at the bottom: New (Folder / Text file)
  and Upload (system document picker).
- Long-pressing a row opens an action sheet whose first action depends on the item: Open for
  folders, Edit for text files, Open with for other files; then Rename, Move, Delete, Share
  (files only), Details.
- The editor is monospace on the terminal ink surface, shows `UTF-8 · lines · size`, and
  refuses files over 2 MB or binary files with a message pointing to the terminal. Leaving
  with unsaved changes asks before discarding.

### Music

The music section is a Mochy-inspired dark stage with seven switchable sources:

- **Local library** scans device audio and `~/Music`.
- **Navidrome / Subsonic** uses the Subsonic REST API (`search3`, `getRandomSongs`,
  `stream`, `getCoverArt`) over LAN or WAN; cleartext HTTP is allowed so self-hosted
  servers work.
- **JioSaavn** searches the public `jiosaavn.com` catalog and streams AAC up to 320 kbps
  without an account.
- **Audius** searches the public `audius.co` catalog and streams free tracks without an
  account.
- **Monochrome** searches the public `tracks.monochrome.st` catalog and streams full-length
  FLAC after a one-time Cloudflare Turnstile check in a WebView; the session it returns
  is cached on the device and the check runs again when it expires.
- **Openverse** searches Creative Commons audio and streams full tracks from the
  original providers.
- **Radio Browser** queries `radio-browser.info` for stations and plays live streams.

The source pill in the header opens a bottom sheet; server settings open a dialog for URL,
user, and password. The header subtitle shows the concrete source: "On this device", the
server host, `jiosaavn.com`, `audius.co`, `monochrome.st`,
`openverse.org`, or `radio-browser.info`. Empty and error states keep a source chip visible
so the user can switch sources without leaving the state screen. Openverse opens on its featured tracks and Monochrome on a Suggested list merged from
broad popular searches; both switch to search as you type. Before its first session
Browsing and search need no session (tracks.monochrome.st search is
public); pressing play without a session opens the check screen, and
playback resumes with the fresh session once the check passes. The
check itself runs invisibly first in a detached WebView (the activity
window stays transparent) and only shows its screen when Cloudflare
wants a tap; sessions renew silently 30 minutes before expiry.
Search is a sticky bar outside the scrolling list: clear button, inline loading
indicator, IME search commit, a 2-character minimum for remote queries, and a
sequence guard that drops stale replies. Recent searches are stored per source;
suggestion chips come from the most frequent artists in the current list with
per-source fallbacks. Browse keeps the first items as quick-pick cards and the list
continues after them ("More from ..."); local songs list A-Z below Recently added.

The player uses MediaPlayer behind a foreground service with MediaSession and notification
controls. Layout is fixed (no scroll): adaptive cover, title/artist line, Material3
slider, evenly weighted transport, and circular icon actions for lyrics and share.
Lyrics open inline in place of the cover: sidecar `.lrc` first, then an on-device
cache, then LRCLIB (`/api/get`, then scored `/api/search`), with a negative cache for
misses; the active line stays centered and tapping a line seeks. Live radio streams
hide the slider and show a LIVE label. Attribution to Mochy Music (GPL-3.0) is kept
in the README and the home footer.

### GitHub

The GitHub tab opens the repository screen when a token is stored, otherwise it routes to
the connect screen. Connect validates the pasted token against `api.github.com/user`, keeps
it in private app storage, and writes it to `~/.config/kaimux/github_token` (owner-only)
together with the `~/.local/bin/kaimux-github` helper. Disconnect removes both. The repo
screen shows avatar, name, login, stats, a search field, private badges, tap-to-open in the
browser, and long-press actions.

## Motion

MOTION 1. Motion exists only where Android already provides it: drawer slide, ripple,
pressed key fill, and the standard activity transition. There are no entrance animations,
no looping pulses, and no decorative motion.

## Icons

Line icons at 2dp stroke, drawn on the same 24dp grid so they feel like one family with the
Kaimux prompt glyph. Icons carry literal meaning: menu lines, plus, keyboard, send, gear,
folder, music note, download, refresh, GitHub mark. No sparkles, stars, robots, or generic
AI symbols.

The launcher icon keeps the prompt glyph and places it on a deep forest field with a mint
foreground. That is the one place where the palette is allowed a stronger contrast because
launcher icons are viewed at 48dp on a busy home screen.

## States

- **Session rail, loading**: "Starting session" label until the service binds.
- **Session rail, empty**: "No sessions" plus the add button remains active.
- **Drawer, empty**: the list area shows the same empty message, and New session is the
  primary action.
- **Terminal exited**: the existing strike-through and red title treatment is preserved,
  now using theme error color instead of hardcoded red.
- **Settings**: preference rows use the platform's normal enabled, disabled, and summary
  states.
- **Home without wallpaper**: wallpaper hidden, scrim alpha 0, Reset wallpaper disabled.
- **Home with wallpaper**: Reset enabled; choosing an image opens the system picker; a
  failed decode clears the preference and shows "Could not load that image."
- **GitHub disconnected**: tab routes to Connect; token errors show the server message on
  the connect screen and nothing is stored.
- **Music permission / empty / search / error**: each has a dedicated state screen with the
  source chip; live streams show LIVE and no slider; lyrics fall back from sidecar to
cache to LRCLIB with inline loading, empty, and retry states.

## Accessibility

- Every icon-only control has a content description.
- Extra keys keep at least a 44dp touch height and use text contrast from the theme, not
  from the terminal palette.
- Music provider pill, source chip, Play all, and status refresh controls are 44dp tall.
- Session chips expose their full title through `contentDescription` and use the activated
  state for selection, not color alone: the selected chip also gains a filled container and
  an outline.
- Both light and dark themes are shipped and verified. Dynamic color does not remove the
  outline or the selected-state shape. System bar icons follow the resolved surface.
- The layout avoids horizontal overflow at 320dp width; the rail scrolls horizontally by
  design and the chip labels ellipsize.

## Reasons for the major decisions

- **Rail instead of a hidden drawer-only switcher**: switching sessions is the most frequent
  navigation action; keeping it one tap away earns the vertical space.
- **Rail is its own row, not an overlay**: a floating overlay would cover the first terminal
  lines, which are usually the prompt. A dedicated row keeps every line readable.
- **Glass on all chrome**: owner request. The terminal remains the focal point because the
  glass is neutral and the only saturated colors are active states.
- **Dynamic color**: the owner asked for Material 3 dynamic color; it lets the app belong to
  the device without changing terminal colors.
- **Keys/Type tabs**: the old toolbar made the text-input page discoverable only by swiping.
  Two labeled tabs make both modes visible without adding a menu.
- **No live blur**: blurring a live terminal on every frame is expensive and distracts from
  text. A translucent fill plus a hairline border gives the depth cue at a fraction of the
  cost.
- **No new logo**: the prompt glyph already identifies the app; redrawing it keeps plugin
  and user recognition.
- **Wallpaper under a scrim**: a wallpaper is a personal backdrop, not a content surface.
  The scrim keeps text contrast independent of the chosen image.
- **Source pill instead of a settings-only provider choice**: switching between local files,
  a home server, and public catalogs is a primary music action, so it belongs in the header.
- **Music always dark**: matching a listening stage keeps artwork color and controls stable;
  the rest of the app still follows system theme and dynamic color.
- **GitHub tab hides until connected**: without a token the repo screen has nothing to
  show, so the tab routes directly to the one useful action and returns when done.
