# Changelog

## Unreleased

- Kaimux Glass is now the only theme: the Default option and Glass toggle are removed from
  Settings; legacy theme preferences are ignored.
- Wallpaper now applies to every Kaimux page (Home, Music, Player, Files, GitHub, Agent,
  Settings, editor, and the other tools) behind a dark scrim; the terminal stays black.
- Settings > Wallpaper picks an image directly from the gallery, shows the chosen file,
  and resets on long-press instead of showing a static label.
- Repository docs reorganized: README rewritten as the entry point, docs index added,
  design system and historical handoff moved under `docs/`.

## Beta — 2026-12-17

Indonesian-first interface across Home, Music, Files, GitHub, editor, Settings,
dialogs, notifications, and errors; README stays English. Provider names and raw
provider errors no longer reach the UI.

- Dynamic island removed (owner decision): every screen, terminal included, uses the
  same floating pill bottom navbar with always-visible labels.
- First-run Indonesian onboarding (name, entry points, storage permission); existing
  users skip it. The Agent empty state leads with tappable example prompts, key second.
- Music and Agent are dark stages; the rest follows the system theme.
- Recommendation cards show title, artist, and the honest reason for the pick.
- Empty states explain the next step; stale saved state (loved, history, downloads,
  search history, taste, profile name, theme, wallpaper, lyrics/artwork/seed caches)
  is pruned or sanitised on read with an Indonesian hint. Partial downloads are
  never claimed as finished.
- Accessibility: 48dp primary touch targets, selected semantics never colour alone,
  heading semantics, contrast fixes on bright covers and light theme.
- Loading on every screen has an honest Indonesian label and a watchdog timeout into
  a retryable error state; no endless spinners.
- Unit tests cover prune/sanitise logic (profile name, taste, search history, track
  metadata, seed cache, session names).

Not yet verified on the owner's physical arm64 phone or with real TalkBack.
