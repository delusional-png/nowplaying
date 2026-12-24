# NowPlaying

A clean, lightweight Android companion app that detects your running games and apps and shares live activity status on Discord.

## Editions

NowPlaying ships in two editions on every [GitHub Release](https://github.com/delusional-png/nowplaying/releases):

| Edition | APK | What it tracks | Google Play Protect |
| :--- | :--- | :--- | :--- |
| **Full** | `NowPlaying-vX.Y.Z-full.apk` | Games, apps, **and** YouTube / Spotify / music titles | May prompt on sideload due to Notification Access |
| **Play-Safe** | `NowPlaying-vX.Y.Z-play-safe.apk` | **Games & apps only** (no YouTube/music title reading) | **Not blocked** (Notification Access completely removed) |

## Features
- **Automatic Game & App Detection** via Android Usage Access—clears immediately when you close a game.
- **Official Game Icons & Steam Artwork Fallback**—matches games against Discord's game catalog, falling back to Steam and Google Play Store artwork.
- **Private Tab Safety**—ignores browsers by default and filters private/incognito media notifications.
- **Material You Dynamic Theme**—matches your device's light/dark mode and system accent color consistently across the entire app.
- **In-App Updates**—automatically detects new releases and installs updates directly inside the app.
- **Privacy-First & Lightweight**—no Discord login or account tokens required, private browser tabs stay hidden, and compact ~12 MB install.
