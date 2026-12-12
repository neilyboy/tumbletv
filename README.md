# TumbleTV

**A standalone, open-source IPTV player for Android TV and Google TV.**

TumbleTV does not include channels and does not require a particular backend. Connect your own Xtream Codes or M3U source, then browse live TV in fast TV-first guide layouts with profiles, favorites, multiview, optional Movies & Series, and automation hooks for local fleet managers.

[![Release](https://img.shields.io/github/v/release/neilyboy/tumbletv)](https://github.com/neilyboy/tumbletv/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)

<p>
  <img src="docs/assets/tumbletv-banner.png" alt="TumbleTV banner" width="420" />
  <img src="docs/assets/tumbletv-icon.png" alt="TumbleTV icon" width="120" />
</p>

<details open>
<summary><strong>Guide and playback</strong></summary>

![TumbleTV guide preserving source categories](docs/assets/tumbletv-guide.png)

![TumbleTV fullscreen playback](docs/assets/tumbletv-playback.jpg)
</details>

## Contents

- [Highlights](#highlights)
- [Connect a source](#connect-a-source)
- [Remote-control model](#remote-control-model)
- [Category and sports ordering](#category-and-sports-ordering)
- [Optional backend integrations](#optional-backend-integrations)
- [Automation interface](#automation-interface)
- [Privacy and security](#privacy-and-security)
- [Build](#build)
- [Releases](#releases)
- [Project layout](#project-layout)

## Highlights

- **Three live-guide styles:** Classic, River, and Surf.
- **TV-first playback:** press OK to preview, OK again for fullscreen, Back to return to the guide, or hold Back to return fullscreen.
- **Source-order categories by default:** the playlist's category order is preserved unless you explicitly enable sports promotion.
- **Profiles:** separate favorites, recents, and viewing preferences for people or rooms.
- **Multiview:** watch multiple channels at once on capable hardware.
- **Movies & Series:** browse VOD from supported Xtream-compatible sources.
- **Favorites and recents:** quickly return to channels you actually use.
- **Reminders and recording controls:** available when the configured source/DVR service supports them.
- **Custom look:** adjust the guide appearance per profile.
- **Local automation:** a local controller can configure sources, tune channels, open tabs, restore look/favorites, or open supported VOD items.

## Connect a source

Open TumbleTV and choose either:

| Source type | Best for | Notes |
|---|---|---|
| **Xtream Codes login** | Full live TV plus Movies & Series | Use a device-specific login when your server supports one |
| **M3U playlist** | Simple playlists | Add the XMLTV URL separately when available |

For ChanMesh, use the TV's device login—not the ChanMesh admin login. TumbleTV also works with other Xtream-compatible servers and ordinary M3U/XMLTV sources.

## Remote-control model

| Input | Behavior |
|---|---|
| OK once | Preview the highlighted channel |
| OK again | Open fullscreen playback |
| Back | Return from fullscreen to the guide |
| Hold Back | Return from guide to fullscreen |
| Hold OK on a programme | Open available actions such as reminder, recording, or catch-up |
| Left/Right | Move through time or guide columns depending on layout |
| Up/Down | Move through channels/categories |
| Menu/Settings | Open profile, layout, look, sports-order, and source settings |

## Category and sports ordering

TumbleTV now follows the source playlist's category order by default. This matters for curated servers such as ChanMesh: the categories you organize upstream remain the categories you see on the TV.

The optional **Sports category order** setting controls sports promotion:

| Mode | Behavior |
|---|---|
| **Source order** | Preserve playlist ordering exactly |
| **First while live** | Promote sports only while live games are active |
| **Always first** | Keep sports categories at the front all the time |

Category matching tolerates punctuation and emoji differences such as `News` versus `News 🗞️`. Local-channel grouping understands both legacy `Locals — State` names and hierarchical `US Locals / State / Network` names.

## Optional backend integrations

TumbleTV is standalone. These capabilities appear only when the configured backend supports them:

| Capability | Requirement |
|---|---|
| Catch-up | Source provides catch-up metadata |
| Server recording/DVR | Configured server exposes a compatible DVR API |
| Source-quality controls | Server exposes the documented source-quality endpoints |
| Xtream Movies & Series | Xtream-compatible login with VOD enabled |
| XMLTV guide | Playlist/server provides guide data |

No backend is required for basic local playback beyond your own playlist source.

## Automation interface

TumbleTV's main activity accepts local Android intent extras. This is intended for trusted local controllers such as Gander or a home-screen launcher.

| Extra | Purpose |
|---|---|
| `config_url` | Download a JSON config and cache it |
| `config_b64` | Write a base64-encoded JSON config directly |
| `prefs_b64` | Restore exported look/favorites preferences |
| `m3u_url` | Set the M3U playlist URL |
| `epg_url` | Set the XMLTV guide URL |
| `xc_url`, `xc_user`, `xc_pass` | Set Xtream server credentials |
| `tune` | Tune a channel name or `game:<team abbr>` |
| `start_in` | Delay tuning by milliseconds |
| `tab` | Open a specific tab |
| `vod_id` / `vod_key` | Open or resume a VOD item |

Example shape:

```sh
am start -n tv.vanilla.live/.MainActivity \
  --es xc_url "http://server.local" \
  --es xc_user "device-user" \
  --es xc_pass "device-pass"
```

A look/favorites export is available through `content://tv.vanilla.live.glance/prefs`. It intentionally covers the look and favorite-channel preferences, not source passwords.

> Treat these intents as privileged local automation. Android launcher activities are inherently invokable by other local apps, so do not install untrusted apps on a TV that stores IPTV credentials.

## Privacy and security

- No account, subscription, telemetry, ads, or remote analytics.
- Playlist credentials stay on the device except when talking to your configured source.
- TumbleTV does not require ChanMesh, Dispatcharr, Gander, or any particular server.
- Keep source credentials device-specific where possible so one TV can be revoked without replacing every login.
- Release APKs are signed; Android will refuse upgrades signed by a different key.

## Build

Use JDK 17 and Android SDK Platform 34. Set `ANDROID_HOME` or create an untracked `local.properties` with `sdk.dir`.

```sh
./gradlew :livetv:testDebugUnitTest :livetv:assembleRelease
```

The APK is built under `livetv/build/outputs/apk/release/`.

For a custom release key, create an untracked `keystore.properties` with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. Without it, the build uses the local debug signing key.

## Releases

Tagged releases are built by `.github/workflows/release.yml` and signed with the maintainer-held release key stored in GitHub Actions secrets. Always use the same signing key for future releases: Android refuses to upgrade an existing install signed by another key, and changing keys requires uninstalling the app first.

## Project layout

| Path | Responsibility |
|---|---|
| `livetv/` | Android TV application |
| `livetv/src/main/java/tv/vanilla/live/MainActivity.kt` | activity, playback lifecycle, automation intent handling |
| `livetv/src/main/java/tv/vanilla/live/Data.kt` | source models, settings, playlist/category ordering |
| `livetv/src/main/java/tv/vanilla/live/Ui.kt` | Compose UI and settings |
| `livetv/src/main/java/tv/vanilla/live/Layouts.kt` | Classic/River/Surf guide layouts |
| `livetv/src/main/java/tv/vanilla/live/Glance.kt` | home-screen snapshot and look/favorites export |
| `livetv/src/test/` | focused unit tests for ordering, grouping, and data behavior |
| `.github/workflows/release.yml` | signed release automation |

## License

MIT. See [LICENSE](LICENSE).
