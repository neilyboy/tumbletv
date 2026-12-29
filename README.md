# TumbleTV

**Search** once, then move left or right between **All**, **Live TV**, **Movies** and **TV Shows**. Enter two letters or a channel number. Live TV matches station names, exact channel numbers and current or upcoming program and episode titles throughout the loaded guide. Episode titles require XMLTV `sub-title` data. OK on a future listing opens its options instead of tuning the current show.

Movies and TV Shows search the configured Xtream catalogs by title. OK plays a movie through the regular resume player or opens a show's seasons and episodes. Search does not fetch every series' episode list. It shares Home's catalog refresh, builds a private temporary title index per source and uses local matches instead of sending search terms upstream. A cold catalog may take time to load. Refine broad searches to narrow the top 40 channels, 80 airings or 60 cards per on-demand section.

When a game takes a moment to open, **Checking feeds** shows the matchup. Press Back to cancel the lookup without leaving the page. Moving to another card or switching tabs also cancels the pending selection. A late response cannot replace your newer choice. If you reported a wrong game, cancelling the search for an alternative does not erase the report.

On Game Day, **5 EPG** means five distinct feeds have a current guide match for that game. Hold OK on a live card to compare guide-checked feeds with other options. The count excludes feeds you reported and does not guarantee playback.

The stream picker can reuse a recent card scan on the same visible lineup, guide and network aliases. Results expire at the next listing boundary, when a show enters the 30-minute lookahead, or after one minute, whichever comes first. Reports are applied separately so you can still restore a feed. Automatic tuning checks the guide independently.

**Guide loading** means the lineup is visible before the first guide data arrives. The picker updates when the guide arrives without automatically opening a stream. **Guide unavailable** means loading finished without guide data. With a populated guide, **No current guide match** means the listed options have no current, unreported confirmation for this game.

Readiness requests have a 900 ms call timeout, do not follow redirects, and ignore invalid responses or bodies over 256 KiB. A busy alternate-language feed cannot jump ahead of a preferred-language guide match on readiness alone. If the visible lineup or guide changes while checking, the player opens the picker rather than tuning from the old results.

In **Classic grid**, a thin rail along the bottom of each live programme shows how much of the full show has elapsed, even when the grid shows only part of it. Very narrow cells omit the rail. Focus a live programme to see when the next listing starts, including any gap in the schedule. The countdown appears within 99 minutes.

![TumbleTV: Watch on the TV](docs/assets/suite.svg)

[Gander](https://github.com/neilyboy/gander/tree/feat/unified-fleet)  /  [ChanMesh](https://github.com/neilyboy/chanmesh/tree/feat/operations-console)  /  **TumbleTV**

Use a remote to browse, preview and play live TV. Connect a playlist directly or use a ChanMesh login and carry the Gander Home scene into the guide.

Building the whole system? The [Home TV Ubuntu installer](https://github.com/neilyboy/gander/blob/feat/unified-fleet/UBUNTU.md) stages the signed household player and matching launcher on the controller. Gander installs the APK on the TV after pairing. It does not run the Android player on Ubuntu.

**[Complete setup: server to first TV](https://github.com/neilyboy/gander/blob/feat/unified-fleet/HOUSEHOLD.md)** · [Set up the TV](#from-home-to-fullscreen) · [Remote controls](#remote-control-model) · [Recovery lab](tools/README.md)

Each app can run independently. Stable v0.2.4 uses the same signed APK as RC7. If you already have RC7, no reinstall is needed.

## Game day preview (development branch, not 0.2.4)

1. Open **Sports**. Choose Live, My teams, Close games, Upcoming, Reminders or Finals. My teams uses the configured team abbreviations. Close games includes live football within eight points, basketball within five and listed baseball, hockey or soccer leagues within one. Missing scores do not count as a tie.
2. Choose **Hide scores** to hide results, winner shading and close-game filtering on the game board. It does not redact video, Home, guide titles or the fullscreen ticker. Select an upcoming game to toggle its reminder. OK on a live game prefers a current guide matchup; if uncertain it shows the choices. Hold OK for the list. A guide match is not a playback guarantee. If startup stalls and another current matchup exists, the watchdog can act after eight seconds without progress. Up to two distinct alternate routes share the existing three-retry allowance; they are not probed in parallel. With a ChanMesh source, the player first asks the relay (one short local request per candidate, first three only, no stream opened) which guide-confirmed broadcast is already playing in another room or has the best recent record, and starts there; if the relay does not answer within about a second the guide order is used. A live card names a channel only when exactly one feed is guide-confirmed; otherwise it shows the advertised network and the number of guide-checked feeds. If a feed opened for a game shows something else, **hold OK** in fullscreen: that feed is skipped for that matchup on this TV for five hours and the next guide-checked feed opens, or the stream list if there is none. Reported feeds stay at the end of the stream list marked **Reported wrong**; selecting one restores it. Reports stay on the TV and are not sent anywhere. Feeds the provider labels as another language (for example a `FRCAN:` or `ES:` prefix, or `(ESP)`) remain in the list as the right game but rank after other guide-confirmed feeds, so they are not the first one opened. **Back** from a game opened on this page returns to the game board with focus on that game and the stream still playing in the small preview; hold Back for fullscreen again, or leave the page to close the stream.
3. Choose **From Guide** for the next six hours of sports groups and recognized sports titles on other stations, including local broadcasts. This works from the loaded guide even without scoreboard events. It is not a complete sports classifier; the original Guide remains available. OK watches a current channel or toggles a future programme reminder. Hold OK for programme options. Programme reminders are separate from scoreboard game reminders.
4. Choose **Multiview**, select two to four distinct channels, then start. Check your device and provider limits first. Four tiles are not a guarantee of four available connections. The selected tile has audio. Arrows change audio; OK opens fullscreen. A refused HTTP request stops that tile. Transient network errors get at most two player-level retry attempts per tile per session.
5. In **Classic grid**, select Now or the evening shortcut when available. The A–Z control expands the letter filter in large groups. When previewing, the playing channel remains labeled beside the video while programme details follow the cursor. Browsing the grid does not tune a different channel.

## From Home to fullscreen

In v0.2.4, a malformed managed transport may request a fresh ChanMesh join during an already-budgeted reconnect. This does not add a retry, change saved URLs or rewrite HLS and standalone sources. Compatible relays skip cached bytes for that response only. Older relays may ignore the hint.

1. **Install the player.** Choose a signed APK from [Releases](https://github.com/neilyboy/tumbletv/releases), or use Gander's household build. Keep stable and preview builds separate. An existing install must accept the same signing identity. Do not uninstall to work around a mismatch.
2. **Choose a source.** On a managed TV enable Live TV in Gander and choose a login. For standalone use [Connect a source](#connect-a-source). A ChanMesh device credential is sufficient. Do not add the original providers again alongside the relay unless you deliberately want independent connections.
3. **Select a profile.** Set favorites, recents and look preferences. Check the available categories. A hidden row or a local profile preference is not a substitute for server-side account restrictions.
4. **Pick a guide.** Try Classic, River or Surf. Leave Sports category order at Source order to preserve a curated lineup. Compare the guide to the server after reloading. Missing schedules can be an XMLTV issue even when video works.
5. **Match Home.** In Gander's Box setup choose a scene, tone, shape, size and clock side. Preview QLauncher and TumbleTV, then apply to a compatible build. Ridge, Slate dark, small circles, visible labels and a left clock form the default Home look. TumbleTV applies the scene and accent to supported surfaces. It does not theme other apps or replace the Android launcher.
6. **Watch.** Press OK to preview, OK again for fullscreen. In fullscreen use Up/Down to change channel, Left for the channel list, Right for the previous channel, digits for a channel number and Back for the guide. Hold OK on a guide programme for supported actions.
7. **Explore extras.** Use Favorites and Recents for shortcuts. Multiview can require a separate stream for each distinct channel. Check device decoder capacity and account limits. Movies, series, catch-up and server DVR depend on source support; a Live TV login does not guarantee every service.
8. **Check recovery.** Let a brief interruption recover before switching channels. In Gander open Household playback to compare actual frames, retry events and relay status. Intentional failure testing belongs in the [offline lab](tools/README.md), not on a subscription.

### What a reconnect means

The integration preview checks both playback position and rendered video frames, with position-only checks for audio. Its watchdog allows extra startup time. When video resumes during a pending watchdog retry, the player can withdraw that retry without spending an attempt. Hard errors are handled separately. Ordinary delayed retries use one-, two- and four-second delays; a period of stable playback replenishes the budget.

| On screen or in Gander | Next step |
|---|---|
| Waiting for video | Leave the player open briefly. It is checking whether the existing connection recovers. |
| Retry avoided | The pending attempt was withdrawn. This is not a second feed. |
| Ready after retry | Check for moving video and sound. Ready is a player state, not a visual test. |
| Repeated failure on one channel | Inspect that channel's available sources and guide mapping in ChanMesh. |
| Trouble across many channels | Check Wi-Fi, tunnel, server and account availability before changing the app. |
| Appearance did not change | Check the installed player supports the scene command. Reapply appearance without changing logins. |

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
| Hold Back | Expand the playing preview to fullscreen as soon as the hold registers. Release without triggering another Back action. |
| Hold OK on a programme | Open available actions such as reminder, recording, or catch-up |
| Left/Right | Move through time or guide columns depending on layout |
| Up/Down | Move through channels/categories |
| Menu/Settings | Open profile, layout, look, sports-order, and source settings |

### Classic Guide controls

The top row controls the timeline. Now follows live TV, Tonight jumps to the local primetime hour (Settings → Guide → Primetime, default 7 PM), and Tomorrow shows the same half-hour slot on the following day relative to now. Jump to… opens a date and time selector: Up/Down switches fields, Left/Right adjusts by a day or 30 minutes, OK applies, and Back cancels. Browse from seven days ago through tomorrow; actual listings and replay depend on the source. The A–Z filter for large groups and Multiview also live here.

Press Down to reach channel categories, then Down again for the grid or applicable filters. Changing categories keeps the chosen time. OK on a future programme opens options such as reminders instead of tuning the current live broadcast.

### Theme Studio (v0.2.5-rc.16)

1. Open Settings → Display → Theme Studio. The editor starts on the current look. Use Up/Down to move through three pages and Left/Right to adjust a row. Only the sample guide changes while browsing.
2. Under Scene, use Collection to try Slate Ridge, Alpine, Tidewater, Evergreen, Copper, After Hours, Blackout or Scoreboard. Changing collections replaces the draft. Pick a background and optional artwork, then adjust the tone and strength. The six pictures ship in the APK; the obsolete Vanilla Home wallpaper option now falls back to Ridge.
3. Under Colors & cards, choose a decorative accent or adjust Custom hue in five-degree steps. Set card color, opacity and corner radius. Focus and selection remain mint green.
4. Under Type & navigation, choose a typeface, text contrast, tab shape, spacing and clock position. Screen and text size are separate Display controls. Guide dimensions are in Settings → Guide.
5. Press Back to discard the draft or OK to save on this TV. The active design persists across restarts. Choosing a different design replaces the player's link to a look sent from Home, not the launcher itself. Use Gander's “Match player scene only” to restore that link.

Theme Studio does not change your profiles, channel sources, recording destinations or privacy settings. Reset appearance requires confirmation.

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
