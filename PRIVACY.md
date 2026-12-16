# Kaimux privacy policy

Kaimux is a local-first Android application. It does not collect, transmit or
sell personal data, and it contains no analytics, advertising or telemetry.

## What stays on your device

- Your shell home and installed packages live inside the app's private storage.
- Music preferences, loved tracks, play history, recent searches, provider
  settings and cached audio/artwork are stored locally in the app's data and
  cache directories.
- Wallpaper and other appearance settings are stored locally.

Nothing above is uploaded anywhere. Uninstalling the app deletes it, and
`Settings > Apps > Kaimux > Storage > Clear cache` removes cached media.

## Network requests

Kaimux only talks to the network when you use a feature that needs it:

- Music providers you choose (Monochrome, JioSaavn, Audius, Openverse, Radio
  Browser, Navidrome/Subsonic, or a local library), plus LRCLIB for lyrics. Those
  services receive the usual technical data of any HTTP request (IP address,
  search terms you typed, requested track ids) and are governed by their own
  policies.
- GitHub, only when you connect an account and use the GitHub screens.
- Termux package repositories, when you install packages in the terminal.
- URL redirects in the browser module, only for links you open.

Kaimux keeps no copy of that traffic beyond the local caches described above.

## Permissions

- `INTERNET` / `ACCESS_NETWORK_STATE`: music streaming, lyrics, GitHub, packages.
- Audio read permission (Files & media): only for the Local music source.
- Notifications: playback controls and download status.
- Storage access for saving downloads into `Music/Kaimux` (handled through
  MediaStore on modern Android).

You can deny any optional permission and keep using the rest of the app.

## Contact

Open an issue at https://github.com/Shikytemo/kaimux if something here is
unclear or you want data-related behavior changed.
