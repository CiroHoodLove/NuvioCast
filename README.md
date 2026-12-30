<div align="center">

<img src="assets/brand/app_logo_wordmark.png" alt="NuvioCast" width="420">

# NuvioCast

**A modern Android TV app for Live TV, Sports and On Demand — built for weak TVs and a remote, nothing else.**

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue?style=for-the-badge)](LICENSE)
[![Platform](https://img.shields.io/badge/Android%20TV-32--bit%20%26%2064--bit-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#downloads)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#building-from-source)

[Downloads](#downloads) · [What it is](#what-it-is) · [Mistral](#mistral--the-iptv-only-app) · [Features](#features) · [Building](#building-from-source) · [Credits](#credits) · [License](#license)

</div>

---

## What it is

NuvioCast is a personal fork of the Nuvio TV app with a completely redesigned,
modern interface. It brings together:

- **Live TV** — your IPTV playlists in a fast channels screen with a full
  programme guide (EPG), catch-up, recordings and multiview.
- **Sports** — fixtures, live scores and tables for the leagues and teams you
  follow, matched to the channels in your own playlists so you can jump
  straight to the match.
- **On Demand** — your provider's movies and series in a tidy catalogue view.
- **The Nuvio core** — movies, shows and addons, with your setup synced to
  your Nuvio account.

It is designed and tuned on a low-end 32-bit TV (1.5 GB RAM, 128 MB app heap,
720p interface), so performance on weak hardware is a first-class goal:
light animations, shimmer placeholders instead of black blanks, and
background refresh that never fights playback.

> NuvioCast does not provide any channels, playlists or content. You bring
> your own IPTV provider and your own Nuvio account.

## Mistral — the IPTV-only app

<img src="assets/brand/mistral_banner.png" alt="Mistral" width="560">

The same codebase builds a second app, **Mistral** (`dev.mistral.tv`): a
standalone IPTV app with the Nuvio core removed. It keeps Live TV, Sports,
On Demand (provider VOD), Recordings, Downloads, Calendar and the relevant
settings — and nothing else. Mistral installs alongside NuvioCast, updates
separately, and syncs the same settings through the same account, so both
apps always match.

| | NuvioCast (`full`) | Mistral (`iptv`) |
|---|---|---|
| Package | `com.nuvio.cast` | `dev.mistral.tv` |
| Live TV + EPG | ✅ | ✅ |
| Sports | ✅ | ✅ |
| On Demand (provider VOD) | ✅ | ✅ |
| Movies / Shows / Addons | ✅ | — |
| Updates | [NuvioCast-Releases](https://github.com/CiroHoodLove/NuvioCast-Releases) | [Mistral-Releases](https://github.com/CiroHoodLove/Mistral-Releases) |

## Downloads

- **NuvioCast:** [github.com/CiroHoodLove/NuvioCast-Releases](https://github.com/CiroHoodLove/NuvioCast-Releases)
- **Mistral:** [github.com/CiroHoodLove/Mistral-Releases](https://github.com/CiroHoodLove/Mistral-Releases)

Both apps update themselves in-app (Settings → About → Updates) and ship
32-bit (`armeabi-v7a`) and 64-bit (`arm64-v8a`) builds. If your TV is
32-bit only, use the `armeabi-v7a` APK.

## Features

### Live TV
- Channels screen with categories, search, favourites and pinned groups
- Full EPG guide with now/next, programme details and reminders
- Catch-up / archive playback where your provider supports it
- Recordings and downloads
- Multiview — up to four channels at once
- Backup-channel fallback when a stream drops
- Hideable Guide and Channels buttons for a cleaner top bar
- EPG de-duplication: SD/HD/FHD/4K copies of a channel share one guide

### Sports
- Fixtures, live scores and league tables (including last-five form)
- Follow teams, countries and leagues; flags for national teams, crests on
  match cards
- Finds which of **your** channels is showing each game
- Match reminders with team colours

### Interface
- Modern dark interface designed for a TV remote, in French and English
  (plus the upstream app's other languages)
- Changeable app icon and logo colours
- Settings search, per-setting sync choices, phone-based setup pages

## Building from source

Requirements: JDK 17+, Android SDK. Copy `local.example.properties` to
`local.properties` and fill in your own values (Supabase URL/anon key and
the optional client IDs). **Never commit `local.properties`** — it is
git-ignored.

```bash
# NuvioCast (full app)
./gradlew assembleFullRelease

# Mistral (IPTV-only)
./gradlew assembleIptvRelease
```

There is also a `playstore` flavour. Release builds in CI are signed with
repository secrets; a local release build needs your own signing config.

### Project structure

```
app/                  Android app (Kotlin, Jetpack Compose)
  src/main/           shared code
  src/full/           NuvioCast-only code
  src/iptv/           Mistral-only code and branding
  src/playstore/      Play Store flavour
baselineprofile/      startup baseline profiles
ffmpeg-decoder-downmix/  optional local FFmpeg decoder module
vpn-android/, vpn-core/  built-in VPN modules
assets/brand/         logo artwork used in this README
docs/                 extra documentation
```

## Credits

NuvioCast stands on the work of others:

- **[NuvioTV](https://github.com/NuvioMedia/NuvioTV)** by NuvioMedia — the
  original app and Nuvio core.
- **[NuvioPlusIPTV](https://github.com/homelessbrian/NuvioPlusIPTV)** by
  homelessbrian — the IPTV layer (Live TV, guide, Sports) this fork builds on.
- Sports data from 365Scores and TheSportsDB (crests).

This fork's contribution is the modern interface redesign, the Sports
presentation, performance work for low-end TVs, and the Mistral split.

## License

Licensed under the [GNU General Public License v3.0](LICENSE), the same
license as the upstream projects. NuvioCast and Mistral are personal,
non-commercial projects and are not affiliated with NuvioMedia.
