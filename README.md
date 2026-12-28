<p align="center">
  <img src="docs/aurral-icon.png" width="112" height="112" alt="Aurral logo">
</p>

<h1 align="center">Aurral Android</h1>

<p align="center">A native Android player for your self-hosted Aurral music library.</p>

<p align="center">
  <a href="https://github.com/Azugot/Aurral-Android/releases">Download APK</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#features">Features</a> ·
  <a href="https://github.com/Azugot/Aurral-Android/issues">Report an issue</a>
</p>

> I wanted to use Aurral on my phone, but I didn’t want it to be a web app like the official [Aurral Pocket](https://github.com/dylfrancis/aurral-pocket) so here we are.

Requires **Android 8.0 or later** and an account on an Aurral server. The client targets the [Aurral 3.4.0 API v2 contract](https://github.com/lklynet/aurral/blob/v3.4.0/docs/src/content/docs/api/app-contract.mdx).

## Support the Aurral developers!
[Sponsor them](https://github.com/sponsors/lklynet/) or [Buy them a coffee!](https://buymeacoffee.com/lkly)

## AI Disclosure
This was developed using AI, mostly by GPT Astra. If this is a deal-breaker for you, I strongly recommend the official [Aurral Pocket](https://github.com/dylfrancis/aurral-pocket).

## Personal note
I am treating this as a personal project, but feel free to submit requests and issues. This project is under [The Unlicense](LICENSE), so do whatever you want with it. Apart from the libs used this is to be treated as Public Domain.

## Screenshots

The Android app in English with a sample library, captured from **0.20.0-dev**. Brazilian Portuguese is also available. Select any screenshot to open it at full size.

| Library | Playlist | Now playing | Save to playlists |
| :---: | :---: | :---: | :---: |
| <a href="docs/screenshots/overview.png"><img src="docs/screenshots/overview.png" width="190" alt="Genres and recently added music"></a> | <a href="docs/screenshots/playlist.png"><img src="docs/screenshots/playlist.png" width="190" alt="Download, shuffle and playback controls alongside track availability"></a> | <a href="docs/screenshots/player.png"><img src="docs/screenshots/player.png" width="190" alt="Artwork, synchronized lyrics and player controls"></a> | <a href="docs/screenshots/picker.png"><img src="docs/screenshots/picker.png" width="190" alt="Liked songs, playlist search and multiple selection"></a> |

| Listening profile | Settings | Streaming quality |
| :---: | :---: | :---: |
| <a href="docs/screenshots/profile.png"><img src="docs/screenshots/profile.png" width="190" alt="Top artists, tracks and listening stats"></a> | <a href="docs/screenshots/settings.png"><img src="docs/screenshots/settings.png" width="190" alt="Playback, experience and account preferences"></a> | <a href="docs/screenshots/streaming.png"><img src="docs/screenshots/streaming.png" width="190" alt="Preload count, mobile data switch, preferred source and bitrate limits"></a> |

## Getting started

1. Open [Releases](https://github.com/Azugot/Aurral-Android/releases) and download the APK from the newest pre-release. Open it on your phone and allow installation from that source if Android asks.
2. Choose **English** or **Português** on the connection screen. You can switch later under **More → Settings → Language** or **Mais → Configurações → Idioma**.
3. Enter your server’s base URL, including any port or reverse proxy path. For example, use `https://music.example.com/`.
4. Sign in with your server credentials or enter a one-time, 10-character pairing code from a signed-in Aurral session. Available methods depend on your server.
5. Open **Library**, choose a track, and start listening. Tap the mini player to open Now Playing.

**Updating an installation** — Release APKs built from a tagged version use the signing key configured by the project maintainers. Android requires the same signing certificate for an in-place update. Pull request and branch builds use debug signing and cannot update a release installation. If Android reports a package conflict, check the build source before uninstalling. Signing out clears Aurral’s private download index. Shared files stay in the selected download folder. Keep the app installed to migrate older private downloads.

## Features

### Find and organize music

- **Discover** shows personalized mixes, editorial playlists, suggested artists, new releases and listening history when available. Use the sliders to reorder or hide Discover sections.
- **Library** brings together albums, EPs, singles, artists, tracks, playlists and favorites. Start in Overview for genre shortcuts and album shelves. Switch between grid and list views and change the sort order. Use the three-dot menu or long-press a collection to open its actions.
- **Search and requests** cover your library and the server catalog. Combine artist and title words in any order, with or without accents. Filter by availability on your phone or in the server library. Open a track’s info to compare local and server audio details when available. Request an individual missing track or the missing tracks in an album, EP, single or playlist. Follow progress in Activity. Available results and request actions depend on your server and account permissions.
- **Playlists** can be created, renamed, shared and downloaded. Add tracks through the song menu or search your library, recent plays and suggestions in the playlist editor. Hold and drag tracks to reorder them, or select tracks to remove or move them. Owners can change artwork, collaborators, sync and listening history settings. A synced import follows its source until an owner stops syncing.
- **Flows** live under **More → Flows**. Set track counts by recommendation source, tune deeper cuts, filter by artists, tags and release years, and choose the weekdays and server time. Run a flow immediately, enable automatic server downloads, show it in Library or save the results as a static playlist. Disabling or deleting a flow can remove its tracks on the server and requires confirmation.
- **Pull to refresh** by pulling down from the top and releasing with the spinner visible. Reverse the gesture before releasing to cancel.

### Listen and control playback

- Tap the duration to switch between total and remaining time. On seekable songs over 20 seconds, **Fine seek** zooms the slider to a 20-second window around the current position. Release to seek and return to the full timeline.
- The local player shows the active source and available codec, bitrate and sample rate. Open **⋮ → Sleep timer** to pause after 5–120 minutes or at the end of this track. The end-of-track option suspends the crossfade and is unavailable during Jumpy Shuffle.
- **Up next** shows remaining queue time and an estimated finish time for uninterrupted playback. A lower bound indicates missing durations. Undo the most recent removal, clear or reorder while the queue is still unchanged.
- Use **Pin** in a playlist to sort it first, and **Jump to current** to find the playing song in an album or playlist.

- **Local Lounge** works on a shared Wi-Fi network or hotspot, even without internet, after signing in. Open **Devices → Local Lounge · Wi-Fi**, or open **Devices** while offline. Create a room or tap a nearby room to join. Anyone on that network with the app can see the current track and cover and join, so use a trusted network. If rooms do not appear, refresh and check that the network allows devices to communicate.
  - The host chooses whether everyone hears audio or only the host does, controls playback, and can restrict additions or remove guests.
  - Turn on **Share offline library** in the room menu to let participants browse and queue music from your device for this session. Turn it off to stop new requests. Music already added stays in the queue.
  - Tap **Add songs** to search tracks, albums and playlists from **Everyone** or filter by participant. The name beside each title identifies the device supplying the audio. Select tracks and confirm sharing, or choose an audio file from the device. Keep the owner’s device connected while its tracks are in the queue. Rooms support 16 devices and 32 queued tracks including the current song. Each file can be up to 200 MiB.
  - Open **Queue** to see who is supplying each track. The host can drag upcoming songs to reorder them, move one up next or remove it. Minimize the player to browse while the Lounge continues in the app.
- **Server Jams** use Aurral Lounge. Open **Devices** from the player or **More → Devices**. Choose **Start Jam** or **Join a Jam** at the bottom. Under Friends on this server, tap **Join** beside a live room. No code is needed for an authenticated account on the same server. Manage the session in Devices. Listeners follow the host’s playback and can submit tracks when allowed. Leaving restores your own queue paused. Requires Lounge and WebSocket support.
- **Look ahead** temporarily caches the next two full tracks in playback order. In **Settings → Streaming quality**, choose 0–8 tracks. Set the slider to zero to disable it. Mobile preloading is off by default. A fully cached track in the current queue can play after a disconnection. Use downloads for permanent offline access. Jumpy Shuffle skips preloading because the next track is unknown.
- **Track gestures** let you swipe right to add a playable track to the queue or left to play it next. Release after the queue icon appears and the phone vibrates, or slide back before releasing to cancel. Both gestures are on by default and can be disabled independently in **Settings → Quality of life (QOL)**.
- **Player gestures** let you swipe left or right on the miniplayer or full player artwork. Turn the cover over to read lyrics without accidental skips. Hide either skip button in **Settings → Appearance**. Swiping still works with both buttons hidden.
- **Track position** lets you tap or drag the progress bar while playing or paused. For streams without a seek index, jumping beyond the buffer may require reading earlier audio first, which can take longer and use more data.
- **Save to playlists** shows existing memberships and likes. Search, sort, select multiple playlists or create one, then tap **Done** to apply changes.
- **Pending requests** show a clock beside unavailable tracks. Individual and bulk actions skip requests already in progress.
- **Mini player and Now Playing** show artwork, download status and playback controls. Tap the miniplayer to expand it. Use the top three dots for current track actions and the bottom queue icon for upcoming tracks. Long titles and artist credits scroll automatically. In Now Playing, like a track, add it to a playlist or open Track details to see the current source and available audio format, bitrate and sample rate. Tap the song title to open its release, or tap the artist name to open their page. If several artists are credited, choose one from the artist picker.
- **Queue and radio** let you play a track next, append it, jump to it, drag upcoming tracks to reorder them, or clear the upcoming queue. Reordering a shuffled queue keeps the displayed order and turns off shuffle. Use shuffle, repeat, autoplay or track radio to keep listening.
- **Radio** works from the player and a song’s menu, including in airplane mode. If the server is unavailable, Radio and autoplay pick up to 20 playable downloads or linked files using shared artists, playlists, album, favorites and available tempo estimates. Local picks play from the phone. Once the server returns, the next refill can use it again. Autoplay recycles older songs when the library runs out of fresh choices.
- **Jumpy Shuffle** is optional. Enable **More → Settings → Quality of life (QOL) → Allow Jumpy Shuffle**, turn on repeat and tap Shuffle five times in the expanded Android player. Each advance draws from the whole queue, so the current song can play again. Tap Jumpy, turn off repeat or disable the setting to leave this mode.
- **Nocapella and Nostrumental** in Quality of life filter the current queue on this device and new additions. They look for explicit version labels like “Song (A Cappella)” or “Song – Instrumental”, leaving unmarked compositions alone. The app looks for the same title and artist in downloads, then the queue and server library when online. If the original is missing, only the queue entry is removed. Turning off a filter stops future changes. It does not undo previous edits.
- **Home screen widgets** come in two sizes. Add Aurral from your launcher's widget picker for playback controls and cover art, or choose Aurral · Recent for up to eight recent song shortcuts. Android controls the appearance of the lock-screen media card.
- **Always-on display** is available from the full-screen player’s settings. It dims the display and moves the clock, title and artist periodically. Tap to exit. This mode keeps the screen awake with the app open and uses more battery than locking the phone.
- **Lyrics** appear beneath the artwork when available. Tap the lyric strip to switch between artwork and lyrics, even when the strip is blank. Tap the cover to flip to the detailed view, or tap the microphone to open full-page lyrics. Synced lyrics follow playback.
- **Full-screen player** offers Minimal and Tabbed layouts with Chill, Beat or black backgrounds. Beat uses local audio. The top controls fade after inactivity and return when you touch the screen.
- **Playback devices** let you control an Aurral player on the same account. Use **Move playback** to transfer the current track, position and queue between Android and another player, or between two remote players. The transfer replaces the destination queue. Enable incoming control under **Settings → Server** while the Android app is open.

### Mix tracks on this phone (experimental)

In **More → Settings → Mixing**, turn on **Local mixing** and choose a crossfade of 0–12 seconds or enable **Automix**. Mixing is off by default. The first activation uses four seconds. The expanded player’s **⋮** menu and fullscreen settings share this switch. Turning it off keeps your saved transitions. Tracks from the same album keep their original transition by default. Automix uses a four-second fade when it cannot estimate the tempo. Enable **Analyze downloads while charging** to prepare waveforms in the background.

In **Library → Offline**, the **Mixing** chip beside the sort control toggles local mixing. Open a downloaded playlist or album with at least two playable tracks and tap **Enable mixing** or **Mix**. Offline collections keep their own transition settings on this device.

Open a playlist and tap **Mix → Edit transition** between two songs. Compare **Original** with **Mix** in the loop preview, adjust the fade handles, bass or filters, then tap **Save**. Start playback from that playlist in order. The saved transition overrides the defaults for that song pair. **Use default** removes the override.

Waveforms and tempo estimates require compatible local or cached audio. Bar lengths assume 4/4. Beat matching limits speed changes to ±5%. Test with two downloads first. Remote playback, Lounge sessions, repeat-one and Jumpy Shuffle skip the crossfade.

Use **×2**, **×4** or **×8** and the position slider to inspect both waveforms together. **Three bands** sets independent bass, mid and treble crossover times. The editor estimates the Camelot key, the first likely vocal and a possible bass drop from local audio. Instruments can resemble a voice, and weak key estimates are hidden.

### See your listening activity and personalize the app

- **Activity** shows listening history and server download progress. Review pending files if your account has permission.
- **Profile** compares top artists, albums and tracks across 30 days, six months and all time. Charts show genre, era, obscurity and listening patterns when the server has enough data.
- **Appearance** includes light, dark and OLED themes, accent colors and artwork-based player backgrounds. Choose **Blurred cover** for a soft album-art background in the expanded player. Full-screen styles have their own settings.
- **Artwork cache** stores small and large images separately for each account so previously loaded art can appear offline. Android can reclaim cached files when storage is low.

## Settings and streaming

Search Settings by category or keyword. Under **Quality of life**, choose the Radio, Lyrics and Devices shortcuts, hide the source badge, adjust lyric timing by up to three seconds in either direction, or set minimum spacing for repeated songs and artists. Normal shuffle relaxes spacing when the queue runs out of alternatives. Jumpy Shuffle stays unrestricted.

- **Catalog albums and EPs** have a **View tracks** action. Request a single track from the list or use **Request** on the release for the entire album.

Open **More → Settings** to manage appearance, streaming quality, offline listening, the server, your account and language.

- **Automatically switch to offline** under Server opens downloaded music when the server stops responding. The app periodically checks for recovery. Manual offline mode stays active until you turn it off.
- **Server** accepts local and remote base URLs for the same account. The app tries the local address first and displays the active address. Both receive the session credential. Use trusted addresses and HTTPS for remote access. Downloads, artwork and the saved queue keep their original account identity.
- **Offline favorites and listening history** sync when the app reconnects or you reopen it online. Manual offline mode holds pending changes. The latest favorite choice wins. Plays keep their original timestamp. If delivery is uncertain, the app checks server history before retrying. Older downloads may need a matching library entry before a favorite can sync.
- **Streaming quality → Online first** (default) prefers the server. **Local first** prefers an existing download. If playback fails and the other source is available, the app tries to resume at the same time position. Later tracks use the selected preference again.
- **Offline listening → Offline mode** restricts playback to saved audio and blocks network requests. Turn it off to reconnect.
- **Streaming quality** lets you set separate Wi-Fi and mobile data limits. Both default to Original. Choose 64, 96, 128, 192, 256 or 320 kbps. At 128 kbps, one hour uses roughly 58 MB of audio. The app requests Aurral’s `maxBitRate` on the next track loaded. It keeps that rate when seeking in the same stream. A metered connection with no identifiable transport uses the mobile limit.
- Aurral needs server-side transcoding to reduce the bitrate. Older servers may ignore the limit. Seeking can be limited on live transcoded streams. Select Original if playback fails. Offline files, downloads and playback on another device use their own settings.
- **About** links to both projects and checks GitHub releases. Automatic checks run in the foreground at most once a day. You can turn them off or check manually. Development builds include pre-releases. Enable automatic updates to download a newer APK into temporary storage and open Android’s installer. The app checks the package name, version and signing certificates before handing it to Android. You may need to allow installs from this source and confirm the update.
- **Backup and restore** lets you export selected preferences, Discover layout, the saved playback queue and local file references as JSON. Store it privately. It contains listening and file metadata. Audio, credentials and Android folder permissions are excluded. Sign in with the same server address and username, restore the file, select your music folder again and restart the app. Only unique filename and byte-size matches are linked automatically.

## Offline listening

The app reuses its offline index while browsing and searching. With automatic offline mode enabled, a slow server check lets you browse downloads while the connection is being verified. Refresh the library after moving files outside Aurral.

**Download manager** shows transfer speed, estimated time left once a song finishes, active downloads, active and waiting conversions, and the before/after size of compressed downloads. Allow notifications for **Pause**, **Resume** and **Cancel**. An encoder already running may finish before pausing. In **Settings → Offline listening**, set automatic retries for temporary network failures (default 2, range 0–5). On Android 10 and newer, thermal protection limits new conversions to one at a time when Android reports moderate heat or higher.

### Keep a playlist downloaded

Tap the playlist download icon for recurring downloads, or choose **Sync now** from the menu for a single refresh. Tap the icon again to stop syncing and either keep the files or remove exclusive downloads. Track progress in **More → Download manager**. Android checks roughly every six hours by default. Choose 1, 3, 6, 12 or 24 hours in Offline listening. Power and network constraints can delay a check. Use **Settings → Offline listening** to request a sync, allow mobile data or change the free-space reserve (512 MB by default). By default sync requires unmetered Wi-Fi. It uses your download quality, reuses matching copies and keeps local files when tracks leave the playlist. Choose **Keep downloaded tracks** to stop automatic sync without removing files.

### Find music already on your phone

Choose **Settings → Offline listening → Scan current folder** or **Scan another folder**. Grant Android read access to the music folder and its subfolders. On newer Android versions you may need to select a subfolder inside Downloads. Connect to your Aurral server for the initial scan.

The app compares the track title, artist, album, duration and file size with your library. It uses the filename when tags are missing and asks you to choose or skip ambiguous matches. A match links the file in place. Linked tracks appear under their album in Offline and remain searchable in Tracks. Album and playlist downloads reuse matching files, including when a playlist uses a different entry ID. Removing a link leaves the original file intact. Changing its quality creates a new copy.

### Download location

Music is saved to **Download/Aurral/<album>** by default. Tracks without an album go in **Singles**. The same layout applies in a custom folder. When a file goes missing, Aurral checks subfolders for a unique match by filename suffix and file size. Keep the suffix if you move a song. Under **Settings → Offline listening → Choose folder**, select or create a folder such as **Internal storage → Aurral**. Tap **Move existing downloads** to move existing files too. Use a local folder visible to your other music players. On Android 8 and 9, allow storage access. Existing supported downloads migrate on startup. Each track needs temporary free space while it moves. Unrecognized formats stay private. Removing a file downloaded by Aurral also deletes its shared copy. Files linked by a scan are preserved.

Use **Save offline** on a track or the download button on an album or playlist. A circled arrow marks music available on the phone. Select **Offline** in Library and narrow the results to albums, playlists or tracks. Clear the Downloads filter while disconnected to see previously opened collections, including those without local audio. Dimmed songs are skipped in playback. Long-press a cover or tap its three dots for queue, download and sharing options. Owners can rename editable playlists. Use **Sync now** to fetch new playlist tracks without downloading existing copies again.

While online, open an album, EP, single or playlist and choose **Request missing tracks** to send the missing songs to your Aurral server. Review the count before confirming. Tap **+** next to a dimmed song to request it individually. Your account needs the server’s `addAlbum` permission. The app can only identify tracks returned by the server or its release catalog. Server requests are separate from saving files to your phone.

Under **Settings → Offline listening**, enable **Save space** to convert new downloads to AAC on the phone. Choose 64, 96 (default), 128, 192, 224, 256, 320, 384, 448 or 512 kbps. Four minutes of audio use about 2.9 MB at 96 kbps, 9.6 MB at 320 kbps or 15.4 MB at 512 kbps before container overhead. Higher targets depend on the Android encoder, sample rate and channel count. New downloads keep the original if the requested conversion is unsupported or would save no space. Conversion is lossy and savings depend on the original file.

**Settings → Offline listening → Parallel downloads** sets how many songs can download at once. The default is 3. Choose 1–16 or turn it off for one transfer at a time. Changes apply to the next batch, including playlist sync.

Downloads continue when you turn off the screen or dismiss the app from Recents. Allow notifications on Android 13 or later to see the number saved out of the total missing songs. If Android kills the process during a batch, a scheduled recovery job checks local files and restarts missing tracks when network and storage conditions allow. The system can delay recovery. Force-stopping the app interrupts work until you reopen it.

Open **More → Download manager** to check each track, pause or resume the current batch and retry failures. Pausing allows an active conversion to finish. The queue lives in the current session.

**Simultaneous conversions** sets the number of tracks compressed at once, from 1 to 4 (default 2). It applies to the next batch and to **Compress existing downloads**. Reduce the limit if your device gets hot or runs out of codec resources.

With **Save space** enabled, **Download while compressing** lets transfers continue during conversion. The waiting list defaults to three tracks and accepts 1–16. Downloads in progress reserve slots in that queue to limit temporary storage. Turn off **Download while compressing** for sequential processing.

**Compress existing downloads** uses the selected bitrate. The app verifies each replacement and keeps the original local file when conversion fails or saves no space. For one song, open **⋮ → Download quality**. Compress the local file to save space, re-encode from a fresh server original to increase the bitrate, or restore the original. New AAC files include common tags and available cover art. To recover tags lost in an earlier conversion, re-encode from the server original. Server files are unchanged.

## Private networks and troubleshooting

- **Connection refused** — Check the port and confirm your phone can reach the server over Wi-Fi or VPN. Use the final server URL without redirects.
- **Private DNS** — Keep the HTTPS hostname and enter the proxy’s private IPv4 address under Manual DNS. The certificate must match the hostname. Debug builds also trust user-installed certificate authorities.
- **HTTP** — Cleartext connections are limited to private IPv4, shared VPN addresses and loopback. For example, `http://192.168.1.50:3001/` can work on a trusted LAN. HTTP exposes credentials, tokens and audio to network observers. Prefer HTTPS.
- **Remote player missing** — Check that both devices use the same account and that your reverse proxy supports WebSockets.
- **Session security** — Session credentials are encrypted using Android Keystore. Aurral 3.4.0 requires the session token in the WebSocket handshake URL for remote playback and Jams. Configure reverse proxies to omit query strings from access logs. If you sign out offline, revoke the session on your server as well.

This release supports one account at a time. Direct OIDC login and Android Auto are not included. Lyrics, artwork, recommendations and review actions depend on server data and permissions.

## Build from source

Install JDK 17 and Android SDK Platform 35. Configure the SDK through Android Studio or set `ANDROID_HOME`. The repository includes the Gradle wrapper.

```sh
git clone https://github.com/Azugot/Aurral-Android.git
cd Aurral-Android
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

On Windows use `gradlew.bat`. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. With USB debugging enabled, run `adb install -r app/build/outputs/apk/debug/app-debug.apk` to install a compatible update.

The app uses Kotlin, Jetpack Compose, Media3, OkHttp and Coil. Start with [MainActivity](app/src/main/java/dev/aurral/android/MainActivity.kt) for the UI, [LibraryModel](app/src/main/java/dev/aurral/android/LibraryModel.kt) for navigation and downloads, and [PlaybackService](app/src/main/java/dev/aurral/android/PlaybackService.kt) for audio playback. Tests use MockWebServer and Robolectric without real server credentials.

## Releases and contributions

[GitHub Actions](.github/workflows/android.yml) runs unit tests and lint on pull requests and pushes to main. These builds produce debug APK artifacts. A tagged `v*` release produces a release APK signed with the project keystore and a source archive. Tags containing a hyphen are published as pre-releases.

To enable signed releases, add these four repository secrets under **Settings → Secrets and variables → Actions**:

- `AURRAL_KEYSTORE_BASE64` — the release keystore file encoded as Base64.
- `AURRAL_KEYSTORE_PASSWORD` — the keystore password.
- `AURRAL_KEY_ALIAS` — the key alias.
- `AURRAL_KEY_PASSWORD` — the key password.

Keep the keystore and passwords private and make a secure backup. The same keystore must be used for future updates. If these secrets are missing, the tag publishes source only and the debug APK stays in the workflow artifacts; debug builds cannot update a release-signed install. To encode the keystore locally, use `base64 -w 0 aurral-release.jks` on Linux or `base64 < aurral-release.jks | tr -d '\n'` on macOS, then paste the output directly into the secret without committing it.

When reporting an issue, include the app, Android and Aurral versions, steps to reproduce, and whether you were listening locally, remotely or offline. Remove tokens, pairing codes and private server addresses from logs and screenshots.

## License and credits

The Android client is released under [The Unlicense](LICENSE). Thanks to the [Aurral project](https://github.com/lklynet/aurral) for the server and API.

The app uses jFLAC 1.5.2 under the LGPL. The [license and library source archive](app/src/main/assets/licenses) ship with the app. To rebuild with another compatible version, change the `org.jflac:jflac-codec` dependency in `app/build.gradle.kts` and run `./gradlew assembleDebug`.

The interface uses [Plus Jakarta Sans](app/src/main/assets/licenses/plusjakartasans.txt) and [Mona Sans](app/src/main/assets/licenses/monasans.txt), bundled under the SIL Open Font License for offline use.

The launcher icon comes from [Aurral v3.4.0](https://github.com/lklynet/aurral/blob/v3.4.0/frontend/public/icons/aurral-icon-512.png).
