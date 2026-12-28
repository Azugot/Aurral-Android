package dev.aurral.android

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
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
            putString("favoriteKey",favoriteKey)
            putBoolean("favorite",favorite)
            putLong("albumId", albumId)
            putLong("trackId", id)
            putLong("durationMs",durationMs)
            putString("job", job)
            putStringArray("credits", credits.toTypedArray())
            putString("artwork", artwork)
            putBoolean("history", recordHistory)
            putBoolean("automatic", automatic)
        }).build())
    .build()

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var artwork: SessionArt? = null
    private var journal: PlaybackJournal? = null
    private var mixer: Mixer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as Aurral
        val processor = MixProcessor()
        val player = app.audioPlayer(processor)
        mixer = Mixer(app, player, processor)
        app.sleep.attach(player)
        app.playbackSource.attach(player)
        app.radio = RadioEngine(app,player)
        app.filters.attach(player)
        artwork = SessionArt(app, player).also { player.addListener(it) }
        journal = PlaybackJournal(app, player)
        mediaSession = MediaSession.Builder(this, app.jumpy.attach(player) { mixer?.manualNext() == true }).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession?.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    override fun onDestroy() {
        (application as Aurral).apply { radio?.close(); radio = null }
        (application as Aurral).playbackSource.attach(null)
        (application as Aurral).filters.attach(null)
        (application as Aurral).jumpy.detach()
        (application as Aurral).sleep.attach(null)
        mixer?.close()
        journal?.close()
        artwork?.close()
        mediaSession?.run { player.release(); release() }
        mediaSession = null
        super.onDestroy()
    }
}

fun MediaItem.song(): Track = with(mediaMetadata) {
    Track(extras?.getLong("trackId") ?: 0, extras?.getLong("albumId") ?: 0,
        title?.toString().orEmpty(), artist?.toString().orEmpty(), albumTitle?.toString().orEmpty(),
        durationMs = extras?.getLong("durationMs") ?: 0L,
        favoriteKey = extras?.getString("favoriteKey"), favorite = extras?.getBoolean("favorite") == true,
        credits = extras?.getStringArray("credits")?.toList().orEmpty(),
        job = extras?.getString("job"), artwork = extras?.getString("artwork").orEmpty(),
        recordHistory = extras?.getBoolean("history", true) ?: true, automatic = extras?.getBoolean("automatic") == true)
}

internal fun Aurral.indexedAudio(uri: String): java.io.File? {
    val saved = downloaded.value
    return saved[uri] ?: playlistAliases[uri]?.let { saved[it] }
}

@OptIn(UnstableApi::class)
fun Aurral.audioSources(): DataSource.Factory = DataSource.Factory {
    val app = this
    // A progressive source may reopen at a byte offset. Keep the same encoding
    // for all requests belonging to this item, even if the network changes.
    var selectedLocal: Boolean? = null
    var cached: java.io.File? = null
    var rate: Int? = null
    var owner: Session? = null
    var files: Offline? = null
    val http = Call.Factory { request ->
        val session = owner?.takeIf { it === app.session } ?: throw IOException()
        val limit = rate ?: app.streamRate(app.streamNetwork()).also { rate = it }
        val url = request.url.forPlayback(limit)
        app.api.streamCall(session, request.newBuilder().url(url).build())
    }
    val source = DefaultDataSource.Factory(app, OkHttpDataSource.Factory(http)).createDataSource()
    ResolvingDataSource(source) { spec ->
        val session = app.session ?: throw IOException()
        if (owner != null && owner !== session) throw IOException()
        owner = session
        if (spec.uri.scheme != "http" && spec.uri.scheme != "https") throw IOException()
        val uri = spec.uri.toString()
        val offline = files ?: Offline(app.noBackupFilesDir, session).also { files = it }
        val local = offline.resolve(uri)
            ?: app.indexedAudio(uri)?.takeIf { it.length() > 0 }
        if (selectedLocal == null && local == null) cached = app.ahead.lookup(session,uri)
        if (cached != null) {
            app.playbackSource.record(uri,true,true,preloaded=true)
            return@ResolvingDataSource spec.withUri(android.net.Uri.fromFile(cached!!))
        }
        val path = runCatching { local?.mediaUri() }.getOrNull()
        val preferred = selectedLocal ?: (spec.key == RADIO_LOCAL || app.playbackSource.useLocal(uri))
        val useLocal = preferred && path != null && (path.scheme != "content" || runCatching {
            app.contentResolver.openFileDescriptor(path,"r")?.use { it.statSize != 0L } == true
        }.getOrDefault(false))
        if (selectedLocal == true && !useLocal) throw IOException("Local copy unavailable")
        selectedLocal = useLocal
        app.playbackSource.record(uri,useLocal,path != null)
        if (useLocal) spec.withUri(path!!) else {
            if (app.api.blocked) throw IOException("Offline")
            spec
        }
    }
}

@OptIn(UnstableApi::class)
internal fun Aurral.audioPlayer(processor: MixProcessor? = null): ExoPlayer {
    return ExoPlayer.Builder(this,BeatRenderers(this,this,processor))
        .setMediaSourceFactory(songSources())
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .build().apply {
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                    if (enabled && mediaItemCount > 1) {
                        val current = currentMediaItemIndex
                        val order = (0 until mediaItemCount).filter { it != current }.shuffled().toMutableList()
                        if (current in 0 until mediaItemCount) order.add(0,current)
                        setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
                            spacedShuffle((0 until mediaItemCount).map { getMediaItemAt(it).song() },order,
                                streaming.getInt("artistGap",0),streaming.getInt("songGap",0)).toIntArray(), kotlin.random.Random.nextLong()
                        ))
                    }
                }
            })
        }
}
