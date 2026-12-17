package dev.aurral.android

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.graphics.*
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*

class RecentWidget : PlayerWidget()

open class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as Aurral
        WidgetState.render(app)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "dev.aurral.android.CONTROL") return super.onReceive(context,intent)
        val app = context.applicationContext as Aurral
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            if (app.session == null) {
                val stored = withContext(Dispatchers.IO) { runCatching { SessionStore(app).read() }.getOrNull() }
                if (app.session == null && stored?.ownerKey == intent.getStringExtra("owner")) app.session = stored
            }
            if (app.session == null) pending.finish() else dispatch(app,intent,pending)
        }
    }

    private fun dispatch(app: Aurral, intent: Intent, pending: BroadcastReceiver.PendingResult) {
        val future = MediaController.Builder(app,SessionToken(app,ComponentName(app,PlaybackService::class.java))).buildAsync()
        future.addListener({
            try {
                val player = runCatching { future.get() }.getOrNull() ?: return@addListener
                val session = app.session ?: return@addListener
                if (intent.getStringExtra("owner") != session.ownerKey) return@addListener
                if (player.mediaItemCount == 0) {
                    val raw = app.getSharedPreferences("access",0).getString("queue",null)
                    val cursor = app.getSharedPreferences("playback-position",0).getString("cursor",null)
                    val queue = raw?.let { SavedQueue.decode(it,session,cursor) }
                    if (queue != null) {
                        player.setMediaItems(queue.songs.map { it.media(session.url) },queue.index,queue.position)
                        player.shuffleModeEnabled = queue.shuffle
                        player.repeatMode = queue.repeat
                    }
                }
                when (val key = intent.getStringExtra("song")) {
                    null -> if (intent.getBooleanExtra("next",false)) player.seekToNextMediaItem()
                        else if (player.playWhenReady) player.pause() else {
                            if (player.playbackState == Player.STATE_IDLE) player.prepare()
                            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                            player.play()
                        }
                    else -> {
                        val song = WidgetState.history(app,session).firstOrNull { it.key == key } ?: return@addListener
                        val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == key }
                        if (index != null) player.seekToDefaultPosition(index)
                        else {
                            val next = (player.currentMediaItemIndex+1).coerceIn(0,player.mediaItemCount)
                            player.addMediaItem(next,song.media(session.url))
                            player.seekToDefaultPosition(next)
                        }
                        player.prepare()
                        player.play()
                    }
                }
            } finally {
                MediaController.releaseFuture(future)
                pending.finish()
            }
        },ContextCompat.getMainExecutor(app))
    }
}

internal object WidgetState {
    private val ids = intArrayOf(R.id.recent0,R.id.recent1,R.id.recent2,R.id.recent3,R.id.recent4,R.id.recent5,R.id.recent6,R.id.recent7)
    private val labels = intArrayOf(R.id.name0,R.id.name1,R.id.name2,R.id.name3,R.id.name4,R.id.name5,R.id.name6,R.id.name7)
    private val images = intArrayOf(R.id.cover0,R.id.cover1,R.id.cover2,R.id.cover3,R.id.cover4,R.id.cover5,R.id.cover6,R.id.cover7)
    private val covers = android.util.LruCache<String,Bitmap>(10)
    private var current: Track? = null
    private var playing = false

    fun history(app:Aurral, session:Session):List<Track> {
        val raw = app.getSharedPreferences("access",0).getString("recent",null) ?: return emptyList()
        return SavedQueue.decode(raw,session)?.songs.orEmpty()
    }

    fun update(app:Aurral, player:Player?, bitmap:Bitmap? = null) {
        val session = app.session
        val song = player?.currentMediaItem?.song()
        if (song != null && session != null) {
            if (current?.key != song.key) {
                val recent = (listOf(song)+history(app,session)).distinctBy { it.key }.take(9)
                val state = SavedQueue(recent,0,0,0,false,0,false)
                app.getSharedPreferences("access",0).edit().putString("recent",state.encode(session)).apply()
            }
            if (bitmap != null) covers.put(session.ownerKey+song.key, Bitmap.createScaledBitmap(bitmap,112,112,true))
        }
        current = song
        playing = player?.playWhenReady == true && player.playbackState != Player.STATE_ENDED
        if (session == null) covers.evictAll()
        render(app)
    }

    fun render(app:Aurral) {
        val manager = AppWidgetManager.getInstance(app) ?: return
        val session = app.session
        val recent = session?.let { history(app,it) }.orEmpty()
        val song = current ?: recent.firstOrNull()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(app,0,Intent(app,MainActivity::class.java),flags)
        fun control(code:Int,track:Track?=null):PendingIntent {
            if (session == null || song == null) return open
            val intent = Intent(app,PlayerWidget::class.java).setAction("dev.aurral.android.CONTROL")
                .putExtra("next",code==1).putExtra("song",track?.key).putExtra("owner",session.ownerKey)
            return PendingIntent.getBroadcast(app,code,intent,flags)
        }
        for (large in listOf(false,true)) {
            val type = if (large) RecentWidget::class.java else PlayerWidget::class.java
            val widgets = manager.getAppWidgetIds(ComponentName(app,type))
            if (widgets.isEmpty()) continue
            val views = RemoteViews(app.packageName,if (large) R.layout.widget_recent else R.layout.widget_player)
            fun art(id:Int,track:Track?) {
                val cover = track?.let { covers.get(session?.ownerKey+it.key) }
                if (cover != null) views.setImageViewBitmap(id,cover) else views.setImageViewResource(id,R.drawable.aurral)
            }
            views.setOnClickPendingIntent(R.id.widget_root,open)
            views.setTextViewText(R.id.widget_title,song?.title ?: "Aurral")
            views.setTextViewText(R.id.widget_artist,song?.artist ?: tr("Abrir biblioteca","Open library"))
            art(R.id.widget_art,song)
            views.setImageViewResource(R.id.widget_toggle,if (playing) R.drawable.ic_pause else android.R.drawable.ic_media_play)
            views.setContentDescription(R.id.widget_toggle,if (playing) tr("Pausar","Pause") else tr("Reproduzir","Play"))
            views.setContentDescription(R.id.widget_next,tr("Próxima","Next"))
            views.setOnClickPendingIntent(R.id.widget_toggle,control(0))
            views.setOnClickPendingIntent(R.id.widget_next,control(1))
            if (large) {
                val others = recent.filter { it.key != song?.key }
                ids.forEachIndexed { i,id ->
                    val track = others.getOrNull(i)
                    views.setViewVisibility(id,if(track == null) View.INVISIBLE else View.VISIBLE)
                    if (track != null) {
                        views.setTextViewText(labels[i],track.title)
                        art(images[i],track)
                        views.setOnClickPendingIntent(id,control(i+2,track))
                    }
                }
            }
            manager.updateAppWidget(widgets,views)
        }
    }
}

internal class SessionArt(private val app:Aurral,private val player:Player) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var loading: Job? = null
    override fun onEvents(player:Player,events:Player.Events) {
        if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION)) WidgetState.update(app,player)
    }
    override fun onMediaItemTransition(item:MediaItem?,reason:Int) {
        loading?.cancel()
        val track = item?.song() ?: return
        if (item.mediaMetadata.artworkData != null) return
        val owner = app.session ?: return
        val assets = app.api.assets ?: return
        loading = scope.launch {
            val (cover, jpeg) = try {
                withContext(Dispatchers.IO) {
                    val bytes = assets.tagCover(track) ?: return@withContext null
                    val image = decodeSessionCover(bytes) ?: return@withContext null
                    java.io.ByteArrayOutputStream().use { out ->
                        if (!image.compress(Bitmap.CompressFormat.JPEG,84,out)) return@withContext null
                        image to out.toByteArray()
                    }
                } ?: return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Artwork is optional. A decoder or cache failure must not stop playback.
                return@launch
            }
            if (app.session !== owner || player.currentMediaItem != item) return@launch
            val metadata = item.mediaMetadata.buildUpon().setArtworkData(jpeg,MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            player.replaceMediaItem(player.currentMediaItemIndex,item.buildUpon().setMediaMetadata(metadata).build())
            WidgetState.update(app,player,cover)
        }
    }
    fun close() {
        scope.cancel()
        WidgetState.update(app,null)
    }
}

internal fun decodeSessionCover(bytes: ByteArray): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    opts.inSampleSize = 1
    opts.inJustDecodeBounds = false
    while (maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize > 640) opts.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
}
