# Documentation

Start with the root [README](../README.md) for features, install steps, and build
instructions. The rest of the project documentation:

| Document | Read it for |
| --- | --- |
| [DESIGN.md](DESIGN.md) | Kaimux Glass design system: colours, typography, glass surfaces, motion and layout rules |
| [AGENT_HANDOFF.md](AGENT_HANDOFF.md) | Historical engineering handoff for the `beta` branch (feature map, build VM, OTA pipeline). Treat the commit numbers and push workflow as historical; current work waits for owner approval before pushing. |
| [../CHANGELOG.md](../CHANGELOG.md) | User-visible changes by release |
| [../PRIVACY.md](../PRIVACY.md) | What stays on device and which network calls the app makes |
| [../SECURITY.md](../SECURITY.md) | Security reporting notes |
| [en/index.md](en/index.md) | Upstream Termux documentation page |

## Reading the repository

| Path | What lives there |
| --- | --- |
| `app/src/main/java/com/termux/app/home/` | Kaimux-specific screens and logic: Home, Music, Files, GitHub, Agent, Settings, OTA checker and the shared design system |
| `app/src/main/java/com/termux/app/activities/` | App activities shared with the Termux shell: terminal settings, Help |
| `app/src/main/res/` | Layouts, drawables, fonts, strings and themes |
| `terminal-emulator/` | Terminal emulator core (upstream Termux) |
| `terminal-view/` | Terminal rendering view (upstream Termux) |
| `termux-shared/` | Shared Termux utilities, preferences and constants |
| `tools/` | `kaimux-relocate.c`, the prefix relocation helper |
| `.github/workflows/` | CI: OTA beta release, debug build, unit tests, Gradle validation |
| `docs/screenshots/` | Screenshots referenced by the README |

## Verification rules

- Do not run Gradle builds on the phone's Termux; build on the InstaBox Android VM or
  GitHub Actions.
- Pushing to `beta` triggers the OTA pre-release workflow, so confirm with the owner
  before pushing.
- Run the focused unit tests for the area you touched; UI changes should be checked on
  the emulator.
