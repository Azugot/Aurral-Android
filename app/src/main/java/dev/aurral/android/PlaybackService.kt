package dev.aurral.android

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.Call

fun Track.media(base: HttpUrl): MediaItem = MediaItem.Builder()
    .setMediaId(key)
    .setUri(stream(base).toString())
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
        .setExtras(android.os.Bundle().apply {
            putLong("albumId", albumId)
            putLong("trackId", id)
            putString("job", job)
            putString("artwork", artwork)
            putBoolean("history", recordHistory)
            putBoolean("automatic", automatic)
        }).build())
    .build()

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var journal: PlaybackJournal? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as Aurral
        val player = app.audioPlayer()
        app.radio = RadioEngine(app,player)
        journal = PlaybackJournal(app, player)
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession?.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    override fun onDestroy() {
        (application as Aurral).apply { radio?.close(); radio = null }
        journal?.close()
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        super.onDestroy()
    }
}

fun MediaItem.song(): Track = with(mediaMetadata) {
    Track(extras?.getLong("trackId") ?: 0, extras?.getLong("albumId") ?: 0,
        title?.toString().orEmpty(), artist?.toString().orEmpty(), albumTitle?.toString().orEmpty(),
        job = extras?.getString("job"), artwork = extras?.getString("artwork").orEmpty(),
        recordHistory = extras?.getBoolean("history", true) ?: true, automatic = extras?.getBoolean("automatic") == true)
}

@OptIn(UnstableApi::class)
fun Aurral.audioSources(): ResolvingDataSource.Factory {
    val app = this
    val http = Call.Factory { request ->
        val session = app.session ?: throw IOException()
        app.api.streamCall(session, request)
    }
    // Resolve on Media3's loader thread, including restored queues and seeks.
    return ResolvingDataSource.Factory(DefaultDataSource.Factory(app, OkHttpDataSource.Factory(http))) { spec ->
        val session = app.session ?: throw IOException()
        if (spec.uri.scheme !in listOf("http", "https")) throw IOException()
        val local = Offline(app.noBackupFilesDir, session).resolve(spec.uri.toString())
            ?: app.downloaded.value[app.playlistAliases[spec.uri.toString()] ?: spec.uri.toString()]?.takeIf { it.length()>0 }
        if (local == null) spec else {
            val uri = local.mediaUri()
            if (uri.scheme == "content" && !runCatching {
                    app.contentResolver.openFileDescriptor(uri,"r")?.use { it.statSize>0 } == true
                }.getOrDefault(false)) spec else spec.withUri(uri)
        }
    }
}

@OptIn(UnstableApi::class)
fun Aurral.audioPlayer(): ExoPlayer {
    return ExoPlayer.Builder(this,BeatRenderers(this,this))
        .setMediaSourceFactory(DefaultMediaSourceFactory(audioSources()))
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .build()
}
