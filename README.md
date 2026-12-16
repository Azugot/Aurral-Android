# Aurral Android

> I wanted to use Aurral on my phone, but I didn’t want it to be a web app. I also wanted it to be an offline player, so here we are.

A native Android music player for [Aurral](https://github.com/lklynet/aurral). Stream your own library, take albums and playlists offline, and control playback on another device signed into the same account.

[Download a build](https://github.com/Azugot/Aurral-Android/releases) · [Build status](https://github.com/Azugot/Aurral-Android/actions/workflows/android.yml) · [Report a bug](https://github.com/Azugot/Aurral-Android/issues)

This independent project is in development. It targets **Android 8.0 or later** and the [Aurral 3.4.0 API v2 contract](https://github.com/lklynet/aurral/blob/v3.4.0/docs/src/content/docs/api/app-contract.mdx). You need an Aurral server and an account for the initial connection.

## Getting started

1. Open [Releases](https://github.com/Azugot/Aurral-Android/releases) and download the APK from the newest pre-release. Open it on your phone and allow installation from that source if Android asks.
2. Choose **English** or **Português** on the connection screen. You can switch later under **More → Settings → Language** or **Mais → Configurações → Idioma**.
3. Enter your server’s base URL, including any port or reverse proxy path. For example, use `https://music.example.com/`.
4. Sign in with your server credentials or enter a one-time, 10-character pairing code from a signed-in Aurral session. Available methods depend on your server.
5. Open **Library**, choose a track, and start listening. Tap the mini player to open Now Playing.

**Updating an installation** — The automated builds use debug signing. Android requires the same signing certificate for an in-place update. If Android reports a package conflict, check the build source before uninstalling. Signing out clears Aurral’s private download index. Shared files stay in the selected download folder. Keep the app installed to migrate older private downloads.

## Listening and managing music

| Area | What you can do |
| --- | --- |
| Discover and Search | Browse Made for You mixes and editorial playlists. Tap the sliders in Discover to reorder or hide sections on this device. Search the library and catalog, then request missing albums. |
| Library | Start in Overview for genre shortcuts, album shelves and library playback. Switch between list and grid views, sort collections, favorite tracks and browse downloaded items. |
| More → Flows | Create or edit a flow. Set track counts by source, choose weekdays and an hourly server time, filter by year or tags, run it or save a fixed playlist. Review the warning before disabling or deleting a flow because Aurral can remove its tracks on the server. |
| More → Profile | Compare your top artists, albums, tracks and listening patterns over 30 days, six months or all time. Charts depend on the data available from your server. |
| Playlists | Create a playlist, add tracks from a song menu, or tap the pencil to search, reorder, remove or move selections. Open the playlist menu to queue or share a link that requires access to your server. Owners can rename lists, manage collaborators, adjust sync and history, and change artwork. |
| Now Playing | Manage the queue, start radio, toggle autoplay and tap the cover to see lyrics. Tap the title in the expanded player to open its album, EP or single. Tap the artist to open their page or pick a collaborator. Artist lists depend on the credits supplied by the server. Tap the music notes button for full-screen lyrics. Use full screen for Minimal or Tabbed layouts with Chill, Beat or a black background. Beat uses local audio. |
| Devices | Select a remote player to control it. You can also move a remote queue to a second remote device. Use **Move playback** to replace the destination queue and transfer playback. Enable incoming control under **Settings → Server** while the app is open. |
| Activity | Follow server downloads and review pending files when your account has permission. |
| Appearance | Choose light, dark or OLED, change accent colors, or match the current artwork. |

Synced imports follow their source. An owner can stop syncing before editing tracks manually. Deleting a playlist in the app keeps the server’s audio files. The server may take a moment to apply queued changes. Refresh the list if necessary.

Pull down from the top of a list and release when the spinner appears to refresh. Reverse the gesture before releasing to cancel. Long-press and drag a track to change its position in the upcoming queue or while editing a playlist. Reordering a shuffled queue keeps the displayed order and turns off shuffle.

Select **Blurred cover** in personalization to use the current artwork behind the regular player. Full-screen settings are independent. The app caches small and large artwork separately for each account. Android can reclaim cached files when space is low.

## Settings and streaming

Open **More → Settings** to manage appearance, streaming quality, offline listening, the server, your account and language.

- **Streaming quality** lets you set separate Wi-Fi and mobile data limits. Both default to Original. Choose 64, 96, 128, 192, 256 or 320 kbps. At 128 kbps, one hour uses roughly 58 MB of audio. The app requests Aurral’s `maxBitRate` on the next track loaded. It keeps that rate when seeking in the same stream. A metered connection with no identifiable transport uses the mobile limit.
- Aurral needs server-side transcoding to reduce the bitrate. Older servers may ignore the limit. Seeking can be limited on live transcoded streams. Select Original if playback fails. Offline files, downloads and playback on another device use their own settings.
- **About** links to both projects and checks GitHub releases. Automatic checks run in the foreground at most once a day. You can turn them off or check manually. Development builds include pre-releases. The app uses a separate HTTPS client for public GitHub requests and opens the release page for manual installation.

## Offline listening

### Find music already on your phone

Choose **Settings → Offline listening → Scan current folder** or **Scan another folder**. Grant Android read access to the music folder and its subfolders. On newer Android versions you may need to select a subfolder inside Downloads. Connect to your Aurral server for the initial scan.

The app compares the track title, artist, album, duration and file size with your library. It uses the filename when tags are missing and skips ambiguous versions. A match links the file in place. Removing a link leaves the original file intact. Changing its quality creates a new copy.

### Download location

Music is saved to **Download/Aurral/<album>** by default. Tracks without an album go in **Singles**. The same layout applies in a custom folder. When a file goes missing, Aurral checks subfolders for a unique match by filename suffix and file size. Keep the suffix if you move a song. Under **Settings → Offline listening → Choose folder**, select or create a folder such as **Internal storage → Aurral**. Tap **Move existing downloads** to move existing files too. Use a local folder visible to your other music players. On Android 8 and 9, allow storage access. Existing supported downloads migrate on startup. Each track needs temporary free space while it moves. Unrecognized formats stay private. Removing a file downloaded by Aurral also deletes its shared copy. Files linked by a scan are preserved.

Use **Save offline** on a track or the download button on an album or playlist. A circled arrow marks music available on the phone. Select **Offline** in Library and narrow the results to albums, playlists or tracks. Clear the Downloads filter while disconnected to see previously opened collections, including those without local audio. Dimmed songs are skipped in playback. Long-press a cover or tap its three dots for queue, download and sharing options. Owners can rename editable playlists. Downloaded playlists are snapshots. To pick up later edits, remove the local collection and download it again while connected.

While online, open an album, EP, single or playlist and choose **Request missing tracks** to send the missing songs to your Aurral server. Review the count before confirming. Tap **+** next to a dimmed song to request it individually. Your account needs the server’s `addAlbum` permission. The app can only identify tracks returned by the server or its release catalog. Server requests are separate from saving files to your phone.

Under **Settings → Offline listening**, enable **Save space** to convert new downloads to AAC on the phone. Choose 64, 96, 128 or 192 kbps. At 96 kbps, four minutes of audio use roughly 2.9 MB before container overhead. Conversion is lossy and savings depend on the original file.

**Compress existing downloads** uses the selected bitrate. The app verifies each replacement and keeps the original local file when conversion fails or saves no space. For one song, open **⋮ → Download quality**. Compress the local file to save space, re-encode from a fresh server original to increase the bitrate, or restore the original. New AAC files include common tags and available cover art. To recover tags lost in an earlier conversion, re-encode from the server original. Server files are unchanged.

## Private networks and troubleshooting

- **Connection refused** — Check the port and confirm your phone can reach the server over Wi-Fi or VPN. Use the final server URL without redirects.
- **Private DNS** — Keep the HTTPS hostname and enter the proxy’s private IPv4 address under Manual DNS. The certificate must match the hostname. Debug builds also trust user-installed certificate authorities.
- **HTTP** — Cleartext connections are limited to private IPv4, shared VPN addresses and loopback. For example, `http://192.168.1.50:3001/` can work on a trusted LAN. HTTP exposes credentials, tokens and audio to network observers. Prefer HTTPS.
- **Remote player missing** — Check that both devices use the same account and that your reverse proxy supports WebSockets.
- **Session security** — Session credentials are encrypted using Android Keystore. Aurral 3.4.0 requires the session token in the WebSocket handshake URL for remote playback. Configure reverse proxies to omit query strings from access logs. If you sign out offline, revoke the session on your server as well.

This release supports one account at a time. Direct OIDC login, Flow editing and Android Auto are not included. Lyrics, artwork, recommendations and review actions depend on server data and permissions.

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

[GitHub Actions](.github/workflows/android.yml) runs unit tests, lint and APK assembly on pull requests and pushes to main. Maintainers update the version in `app/build.gradle.kts` and push a matching `v*` tag to publish the APK and source archive. Tags containing a hyphen are published as pre-releases.

When reporting an issue, include the app, Android and Aurral versions, steps to reproduce, and whether you were listening locally, remotely or offline. Remove tokens, pairing codes and private server addresses from logs and screenshots.

## License and credits

The Android client is released under [The Unlicense](LICENSE). Thanks to the [Aurral project](https://github.com/lklynet/aurral) for the server and API.

The app uses jFLAC 1.5.2 under the LGPL. The [license and library source archive](app/src/main/assets/licenses) ship with the app. To rebuild with another compatible version, change the `org.jflac:jflac-codec` dependency in `app/build.gradle.kts` and run `./gradlew assembleDebug`.

The interface uses [Plus Jakarta Sans](app/src/main/assets/licenses/plusjakartasans.txt) and [Mona Sans](app/src/main/assets/licenses/monasans.txt), bundled under the SIL Open Font License for offline use.

The launcher icon comes from [Aurral v3.4.0](https://github.com/lklynet/aurral/blob/v3.4.0/frontend/public/icons/aurral-icon-512.png).
