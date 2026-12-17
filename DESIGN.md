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

- Every card is glass: translucent fill (about 68% opaque), a gloss gradient down the
  top half, a 1dp outline and a top catchlight, painted by `KaimuxGlassCard` at no
  per-frame cost. Cards sit over an ambient green backdrop or the user's wallpaper.
- Real backdrop blur is reserved for the floating bottom nav, the one surface content
  actually moves under. It snapshots only the strip beneath it, downscaled to a
  quarter, throttled, bitmap reused, Android 12+ only, translucent fallback below.
  Per-frame full-screen blur (as in IosGlassAndroid, reviewed 2026-12-16) is rejected:
  it redraws the whole root every frame for every glass view.
- Glass is everywhere chrome exists: home cards, files, settings panel, music search,
  chips, cards and miniplayer, terminal rail, drawer, toolbar and session chips.
  Terminal content and extra-key labels keep opaque or near-opaque backgrounds for
  contrast. Music keeps its dark identity over a green ambient pool instead of flat black.
- Every glass surface is paired with a contrasting text color, verified in both themes.
- On the terminal screen glass is limited to four surfaces: rail, drawer, toolbar, and the
  selected session chip. The home dashboard puts its cards on the same glass tokens over a
  dimmed wallpaper. Dialogs use a stronger, near-opaque fill because live content behind a
  dialog is not useful.

## Palette

The brand palette is locked. Dynamic color was removed on 2026-12-16 after an audit
showed wallpaper palettes replacing the green identity on every device (blue in light,
lavender in dark). The app always uses this green tonal palette, in both themes.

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
Mochy-inspired rounded geometry. This is the one intentional exception to the green palette.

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

Radii: 28dp floating bottom nav, 20dp drawer outer edge and home hero card, 16dp cards,
panels, search and player artwork, 14dp session rows, miniplayer and music cards, 12dp
text input, 10dp extra keys, pill radius only for chips, buttons and music controls that
need a round hit area. Large surfaces stay firmer than small controls so the hierarchy
reads at a glance; one radius for everything is slop.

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
  Terminal goes to the terminal workspace.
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

The music section is a Mochy-inspired dark stage with one merged catalog, owner
decision 2026-12-16: **Monochrome** (full-length FLAC) and **SoundCloud** (remixes, DJ
sets, independent artists) are a single provider. There is no source switcher; search
queries both catalogs in parallel, duplicates keep the Monochrome copy, and results are
ranked by title/artist match. SoundCloud uses its public web-player API with a
runtime-derived client_id; only progressive MP3 and plain HLS transcodings are listed,
encrypted HLS is skipped. Loved, History and Downloads remain local collections.

Recommendations work like Spotify's: the home feed ("Made for you") seeds from the
artists in loved songs and play history, weighted by recency, holds back the last ten
played tracks, and always mixes chart lanes so a narrow history cannot starve it. When
playback reaches the last queued track, autoplay radio quietly appends related tracks
(SoundCloud's related graph plus same-artist results from both catalogs) so the queue
never just ends. Repeat and shuffle disable radio, as on Spotify.

The player uses MediaPlayer behind a foreground service with MediaSession and notification
controls. It shows artwork, transport, queue, and `.lrc` lyrics. Live radio streams hide the
seek bar and show a LIVE label; the duration of remote tracks is cached once known so the
seek bar stops jumping to zero. Attribution to Mochy Music (GPL-3.0) is kept in the music
footer string.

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
  source chip; live streams show LIVE and no seek bar; local-only lyrics show the `.lrc` hint.
- **Loading, every screen**: catalog/search, AI thinking, GitHub lists, Files, editor open,
  and onboarding bootstrap show an honest Indonesian loading label with a watchdog timeout
  that lands on a retryable error state. No spinner runs forever.
- **Stale saved state**: loved/history/downloads/search-history/taste/profile-name/theme/
  wallpaper/lyrics/artwork/seed caches are pruned or sanitised on read when they no longer
  resolve, with an Indonesian hint explaining the cleanup instead of a broken row.

## Accessibility

- Every icon-only control has a content description.
- Primary touch targets are at least 48dp: extra keys, chips, Play all, overflow, dialog
  and list actions. Text contrast comes from the theme, not the terminal palette.
- Selected state is never colour alone: chips and toggles expose selected semantics and a
  filled container plus outline. Headings carry heading semantics for TalkBack.
- Session chips expose their full title through `contentDescription` and use the activated
  state for selection, not color alone: the selected chip also gains a filled container and
  an outline.
- Both light and dark themes are shipped and verified with the locked palette.
  System bar icons follow the resolved surface.
- The layout avoids horizontal overflow at 320dp width; the rail scrolls horizontally by
  design and the chip labels ellipsize.

## Reasons for the major decisions

- **Rail instead of a hidden drawer-only switcher**: switching sessions is the most frequent
  navigation action; keeping it one tap away earns the vertical space.
- **Rail is its own row, not an overlay**: a floating overlay would cover the first terminal
  lines, which are usually the prompt. A dedicated row keeps every line readable.
- **Glass on all chrome**: owner request. The terminal remains the focal point because the
  glass is neutral and the only saturated colors are active states.
- **No dynamic color**: the owner first asked for Material 3 dynamic color, then reversed
  it on 2026-12-16. Wallpaper palettes made the brand colour unstable across devices;
  the green palette is now locked so Kaimux looks like Kaimux everywhere.
- **Keys/Type tabs**: the old toolbar made the text-input page discoverable only by swiping.
  Two labeled tabs make both modes visible without adding a menu.
- **Blur only where content moves**: blurring a live terminal on every frame is expensive
  and distracts from text. Cards use gloss over translucency; the floating bottom nav
  gets throttled quarter-size backdrop blur because scrolling content passes under it.
- **No new logo**: the prompt glyph already identifies the app; redrawing it keeps plugin
  and user recognition.
- **Wallpaper under a scrim**: a wallpaper is a personal backdrop, not a content surface.
  The scrim keeps text contrast independent of the chosen image.
- **One merged catalog instead of a source switcher**: Monochrome and SoundCloud answer
  the same search box; provider names never appear in the UI.
- **Music and Agnes AI always dark**: both are listening/thinking stages, so artwork,
  controls, and example prompts stay stable; the rest of the app follows the system
  light/dark theme with the locked palette. (AI dark stage recorded 2026-12-17.)
- **No dynamic island**: removed by owner decision 2026-12-17. Every screen, terminal
  included, uses the same floating pill bottom navbar with always-visible labels;
  extra keys sit above the navbar.
- **Indonesian-first UI**: all user-facing copy is Indonesian; the README stays English.
  Provider names and raw provider errors never reach the UI.
- **Home is an operate screen**: since 2026-12-16 the home shows real running sessions
  (tap to resume) and recent files instead of a marketing hero with a decorative
  terminal preview. The bottom nav is the only duplicate-free route to each tool.
- **GitHub tab hides until connected**: without a token the repo screen has nothing to
  show, so the tab routes directly to the one useful action and returns when done.
