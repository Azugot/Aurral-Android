package dev.aurral.android

import androidx.compose.animation.core.*
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.alpha

@Composable
internal fun Deck(song: Track, playing: Boolean, position: Long, duration: Long, seekable: Boolean,
    shuffle: Boolean, repeat: Int, enabled: Boolean, device: String?, auto: Boolean, autoChange: (Boolean)->Unit,
    close: ()->Unit, devices: ()->Unit, seek: (Long)->Unit, action: (String)->Unit, radio: ()->Unit,
    status: String = "", buffering: Boolean = false, volume: @Composable ()->Unit = {}, queue: @Composable (Modifier)->Unit) {
    val jumpy = device == null && (LocalContext.current.applicationContext as Aurral).jumpy.active
    val model = LocalTrackOptions.current?.model
    val artists = remember(song.artist, song.credits) { song.artistNames() }
    var picking by remember(song) { mutableStateOf(false) }
    val prefs = LocalContext.current.getSharedPreferences("appearance",0)
    var ambient by remember { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(false) }
    var minimal by remember { mutableStateOf(prefs.getBoolean("minimal",false)) }
    var mode by remember { mutableIntStateOf(prefs.getInt("visualizer",0)) }
    var options by remember { mutableStateOf(false) }
    var trackMenu by remember(song.key) { mutableStateOf(false) }
    var addTrack by remember(song.key) { mutableStateOf(false) }
    val queueAction = LocalQueue.current
    val context = LocalContext.current
    val app = context.applicationContext as Aurral
    val session = app.session
    val localPlayback = device == null && app.mixing.local
    if (trackMenu && model != null) {
        val pending by model.pending.collectAsState()
        val saved = song.key in LocalDownloads.current || song.id > 0 && song.id.toString() in LocalDownloads.current
        TrackActions(song,saved,"save:"+song.key in pending,{trackMenu=false},
            { queueAction(listOf(song),it) },{ addTrack=true },{ model.offline(song,saved) },showMixing=localPlayback)
    }
    if (addTrack && session != null) PlaylistPicker(session,song.copy(job=null),{addTrack=false}) {
        addTrack=false
        model?.playlistChanged()
    }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var flipped by rememberSaveable(song.key) { mutableStateOf(false) }
    var lyricsOnly by rememberSaveable { mutableStateOf(false) }
    var retry by remember(song.key) { mutableIntStateOf(0) }
    val lines = verses(song,duration,retry)
    val lyricShift = app.streaming.getInt("lyricShift",0)
    val index = lines?.lineAt(position+lyricShift) ?: -1
    val current = lines?.getOrNull(index)?.value.orEmpty()
    val cover = if (song.albumId > 0) albumImage(song.albumId,720) else song.cover
    var lastTouch by remember { mutableLongStateOf(0L) }
    var visible by remember { mutableStateOf(true) }
    SlidingPanel { panel, exit ->
    val accent = MaterialTheme.colorScheme.primary
    fun back() {
        when {
            ambient -> ambient = false
            options -> options = false
            full -> { full = false; showQueue = false }
            showQueue -> showQueue = false
            flipped -> flipped = false
            else -> exit(close)
        }
    }
    fun navigate(artist: String? = null) {
        picking = false
        exit { close(); model?.openCredit(song, artist) }
    }
    Dialog(::back, DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        if (ambient) {
            AmbientClock(song) { ambient = false }
            return@Dialog
        }
        if (picking) Actions({ picking = false }) {
            Text(tr("Escolha o artista", "Choose an artist"), Modifier.padding(20.dp), style = MaterialTheme.typography.titleLarge)
            artists.forEach { name ->
                Row(Modifier.fillMaxWidth().clickable { navigate(name) }.padding(horizontal = 20.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Cover("", Modifier.size(48.dp), round = true, artistName = name)
                    Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val focused=LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(full,options,focused,lastTouch,lyricsOnly) {
            visible=true
            if(full && focused && !options && !lyricsOnly) {
                kotlinx.coroutines.delay(5000)
                visible=false
            }
        }
        val opacity by animateFloatAsState(if(visible) 1f else 0f,tween(300),label="Toolbar")
        if (lyricsOnly) {
            Dialog({ lyricsOnly=false },DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
                Immersive()
                val tones=coverColors(song.cover)
                var entered by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { entered=true }
                val reveal by animateFloatAsState(if(entered) 1f else 0f,tween(360),label="Lyrics")
                Surface(Modifier.fillMaxSize().graphicsLayer { alpha=reveal;translationY=size.height*.12f*(1-reveal) }
                    .background(Brush.verticalGradient(listOf(lerp(tones.first,Color.Black,.53f),lerp(tones.second,Color.Black,.78f),Color.Black))),
                    color=Color.Transparent,contentColor=Color.White) {
                    Column(Modifier.safeDrawingPadding().padding(horizontal=20.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(song.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                            IconButton({lyricsOnly=false}) { Icon(Icons.Default.Close,tr("Fechar","Close")) }
                        }
                        Box(Modifier.weight(1f)) { LiveLyrics(lines,index,false,seekable,{retry++}) { seek((it-lyricShift).coerceAtLeast(0L)) } }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
                            IconButton({action("toggle_play_pause")},enabled=enabled) { PlaybackIcon(playing,Modifier.size(30.dp),buffering=buffering) }
                        }
                    }
                }
            }
        }
        if (full) Immersive()
        AnimatedContent(full to showQueue,modifier=panel.fillMaxSize().pointerInput(full) {
            if(full) awaitPointerEventScope {
                while(true) {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if(!visible && event.changes.any { it.position.y < 100.dp.toPx() }) {
                        event.changes.forEach { it.consume() }
                    }
                    lastTouch=android.os.SystemClock.elapsedRealtime()
                    visible=true
                }
            }
        },transitionSpec={
            when {
                targetState.first != initialState.first -> fadeIn(tween(290)) togetherWith fadeOut(tween(220))
                targetState.second -> slideInVertically(tween(290)) { it } togetherWith fadeOut(tween(220))
                else -> (fadeIn(tween(230)) togetherWith slideOutVertically(tween(280)) { it }).apply {
                    targetContentZIndex = -1f
                }
            }
        },label=tr("Modo do player", "Player mode")) { page ->
        val immersive = page.first
        val queueVisible = page.second
        val compact = immersive && minimal
        val colors = if (immersive) night.copy(surface=Color.Black,onSurface=Color.White,primary=Color.White) else MaterialTheme.colorScheme
        MaterialTheme(colorScheme = colors) {
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    if (immersive) {
                        Lava(song.cover,mode,playing,device == null)
                    } else PlayerBackdrop(song.cover)
                    val title = @Composable {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                            DownloadMark(song)
                            Text(song.title, Modifier.weight(1f).clickable(enabled = model != null, onClickLabel = tr("Abrir lançamento","Open release")) { navigate() }.basicMarquee(iterations=Int.MAX_VALUE),
                                fontSize = if (immersive) 17.sp else 20.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.height(5.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val tint = LocalContentColor.current.copy(.76f)
                                if (artists.isNotEmpty()) Text(song.artist.ifBlank { artists.joinToString() },
                                    Modifier.weight(1f).clickable(enabled = model != null, onClickLabel = tr("Abrir artista","Open artist")) {
                                        if (artists.size == 1) navigate(artists.first()) else picking = true
                                    }.basicMarquee(iterations=Int.MAX_VALUE), maxLines=1,softWrap=false,color=tint,fontSize=15.sp)

                            }
                            if (device==null && streamSwitch("badges")) {
                                val badge by produceState("",song.key) {
                                    while(true) { value=app.playbackSource.details(); kotlinx.coroutines.delay(1500) }
                                }
                                if(badge.isNotEmpty()) Text(badge,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if (device != null) Text(tr("Controlando ", "Controlling ")+device,Modifier.clickable(onClick=devices),
                                color=if (colors.surface.luminance()<.45f) Color(0xFFB6EC94) else Color(0xFF205D22),
                                fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    val lyrics = @Composable {
                        key(song.key) { LiveLyrics(lines,index,compact,seekable,{ retry++ }) { seek((it-lyricShift).coerceAtLeast(0L)) } }
                    }
                    val controls = @Composable {
                        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.SpaceBetween) {
                            if (compact) {
                                PlayingArt(song.cover,Modifier.size(46.dp).clickable { minimal=false; prefs.edit().putBoolean("minimal",false).apply() })
                                Box(Modifier.weight(1f).padding(start=8.dp)) { title() }
                            } else IconButton({action("toggle_shuffle")},enabled=enabled) {
                                if (jumpy) Text("Jumpy",fontSize=12.sp,fontWeight=FontWeight.Bold,color=accent,maxLines=1)
                                else Icon(painterResource(R.drawable.ic_shuffle),tr("Aleatório", "Shuffle"),tint=if(shuffle) accent else LocalContentColor.current.copy(.74f))
                            }
                            IconButton({action("previous")},enabled=enabled) { Icon(painterResource(R.drawable.ic_previous),tr("Anterior", "Previous"),Modifier.size(29.dp)) }
                            FilledIconButton({action("toggle_play_pause")},Modifier.size(if(compact) 48.dp else 62.dp),enabled=enabled,
                                colors=if (immersive) IconButtonDefaults.filledIconButtonColors(containerColor=Color.White.copy(.24f), contentColor=Color.White) else IconButtonDefaults.filledIconButtonColors()) {
                                PlaybackIcon(playing,Modifier.size(31.dp),buffering=buffering)
                            }
                            IconButton({action("next")},enabled=enabled) { Icon(painterResource(R.drawable.ic_next),tr("Próxima", "Next"),Modifier.size(29.dp)) }
                            if (!compact) IconButton({action("toggle_repeat")},enabled=enabled) {
                                if(repeat==1) Text("↻ 1") else Icon(painterResource(R.drawable.ic_repeat),tr("Repetir", "Repeat"),tint=if(repeat==2) accent else LocalContentColor.current.copy(.74f))
                            }
                        }
                    }
                    val progress = @Composable {
                        var drag by remember(song.key) { mutableStateOf<Float?>(null) }
                        var zoom by remember(song.key,duration) { mutableStateOf<Long?>(null) }
                        val start = zoom ?: 0L
                        val span = if (zoom==null) duration else 20_000L
                        val ratio = if (span>0) ((position-start).toFloat()/span).coerceIn(0f,1f) else 0f
                        val target = drag?.let { start+(it*span).toLong() } ?: position
                        PlaybackSlider(drag ?: ratio,{drag=it},Modifier.semantics { contentDescription=tr("Posição da música", "Track position") },
                            enabled=seekable && duration>0 && enabled,onValueChangeFinished={drag?.let { seek(start+(it*span).toLong()) }; drag=null; zoom=null})
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            SmallText(timeLabel(target))
                            if (duration>20_000 && seekable && enabled) Box(Modifier.clickable {
                                zoom = if(zoom==null) (position-10_000).coerceIn(0L,duration-20_000) else null
                            }.padding(horizontal=14.dp)) {
                                SmallText(if(zoom==null) tr("Precisão","Fine seek") else "±10 s · ×")
                            }
                            var remaining by remember { mutableStateOf(app.streaming.getBoolean("remaining",false)) }
                            Box(Modifier.clickable {
                                remaining=!remaining
                                app.streaming.edit().putBoolean("remaining",remaining).apply()
                            }) {
                                SmallText(if(duration<=0) "—" else if(remaining) "−"+timeLabel((duration-(target)).coerceAtLeast(0)) else timeLabel(duration))
                            }
                        }
                    }
                    Column(Modifier.safeDrawingPadding().padding(horizontal=18.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Row(Modifier.alpha(if(immersive) opacity else 1f).playerSwipe(up={showQueue=true},down=::back),verticalAlignment=Alignment.CenterVertically) {
                            if(!immersive) IconButton(::back) { Icon(Icons.Default.KeyboardArrowDown,tr("Voltar", "Back")) }
                            if(!immersive) Text(if(queueVisible) tr("A seguir", "Up next") else tr("Tocando agora", "Now playing"),Modifier.weight(1f),textAlign=TextAlign.Center,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                            else Spacer(Modifier.weight(1f))
                            if (!immersive && device == null) PlaybackInfo(song)
                            if(!immersive) IconButton({trackMenu=true},enabled=model!=null) { Icon(Icons.Default.MoreVert,tr("Opções da música atual", "Current track options")) }
                            else {
                                IconButton(devices) { Icon(painterResource(R.drawable.ic_devices),tr("Dispositivos", "Devices")) }
                                IconButton({options=true}) { Icon(Icons.Default.Settings,tr("Estilo e visualizador", "Layout and visualizer")) }
                            }
                            IconButton({full=!immersive; showQueue=false}) {
                                Icon(painterResource(if(immersive) R.drawable.ic_shrink else R.drawable.ic_expand),if(immersive) tr("Sair da tela cheia", "Exit full screen") else tr("Tela cheia", "Full screen"))
                            }
                        }
                        if (!compact && (immersive || queueVisible)) {
                            Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                PlayingArt(song.cover,Modifier.size(54.dp))
                                Box(Modifier.weight(1f).padding(start=12.dp)) { title() }
                            }
                            if (immersive) Row(Modifier.fillMaxWidth()) {
                                listOf(tr("Letras", "Lyrics"),tr("Fila", "Queue")).forEachIndexed { i,name ->
                                    TextButton({showQueue=i==1}) { Text(name,color=Color.White.copy(if(queueVisible==(i==1)) 1f else .52f),fontWeight=FontWeight.Bold) }
                                }
                            }
                        }
                        if (!immersive && !queueVisible) {
                            Column(Modifier.weight(1f).widthIn(max=480.dp).verticalScroll(rememberScrollState()),
                                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                                val angle by animateFloatAsState(if(flipped) 180f else 0f,tween(490),label=tr("Capa", "Cover"))
                                val swipe = if(enabled && !flipped && angle==0f)
                                    Modifier.skipSwipe({ action(if(device==null) "previous_item" else "previous") },{ action("next") })
                                else Modifier.ignoreHorizontalDrag()
                                Box(swipe.widthIn(max=365.dp).fillMaxWidth().aspectRatio(1f).graphicsLayer {
                                    rotationY=if(angle<=90) angle else angle-180f
                                    cameraDistance=13*density
                                }.background(colors.surface.copy(.45f),RoundedCornerShape(12.dp))
                                    .border(1.dp,LocalContentColor.current.copy(alpha=if(angle>90f) .20f else 0f),RoundedCornerShape(12.dp))
                                    .clickable(onClickLabel=if(flipped) tr("Mostrar capa", "Show cover") else tr("Mostrar letra", "Show lyrics")) { flipped=!flipped }
                                    .semantics { contentDescription=if(flipped) tr("Mostrar capa", "Show cover") else tr("Mostrar letra", "Show lyrics") }) {
                                    if(angle <= 90) PlayingArt(cover,Modifier.fillMaxSize(),alternate=song.artwork)
                                    else {
                                        Box(Modifier.padding(horizontal=14.dp)) { lyrics() }
                                        IconButton({ flipped=false },Modifier.align(Alignment.TopEnd)) {
                                            Icon(Icons.Default.Close,tr("Voltar à capa", "Back to cover"))
                                        }
                                    }
                                }
                                Text(if(flipped) "" else current.ifBlank { if (lines.isNullOrEmpty()) "" else tr("Toque na capa para ver a letra","Tap the cover for lyrics") },
                                    Modifier.fillMaxWidth().semantics { contentDescription=tr("Área da letra","Lyrics area") }.clickable(onClickLabel=if(flipped) tr("Mostrar capa","Show cover") else tr("Mostrar letra","Show lyrics")) { flipped=!flipped }.padding(vertical=9.dp),
                                    textAlign=TextAlign.Center,minLines=2,maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) { title() }
                                    if (model != null) SongActions(song,model)
                                }
                                progress()
                                controls()
                                volume()
                                Row(Modifier.fillMaxWidth().playerSwipe(up={showQueue=true},down=::back),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                                    if(streamSwitch("radioShortcut")) TextButton({ radio(); showQueue=true },enabled=enabled) {
                                        Icon(painterResource(R.drawable.ic_radio),null); Text(tr(" Rádio", " Radio"),maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                    if(streamSwitch("lyricsShortcut")) IconButton({ lyricsOnly=true }) { Icon(painterResource(R.drawable.ic_microphone),tr("Letra em tela cheia","Full-screen lyrics")) }
                                    if(streamSwitch("devicesShortcut")) IconButton(devices) { Icon(painterResource(R.drawable.ic_devices),tr("Dispositivos", "Devices"),tint=accent) }
                                    IconButton({showQueue=true}) { Icon(painterResource(R.drawable.ic_queue),tr("Fila", "Queue"),tint=accent) }
                                }
                            }
                        } else {
                            if (queueVisible && !compact) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Text("Autoplay",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=19.sp)
                                    Switch(auto,autoChange,enabled=enabled)
                                }
                                if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall)
                                queue(Modifier.weight(1f))
                            } else Box(Modifier.weight(1f)) { lyrics() }
                            if(!compact) progress()
                            controls()
                        }
                    }
                    if (options) {
                        Spacer(Modifier.fillMaxSize().background(Color.Black.copy(.56f)).clickable { options=false })
                        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xFF201B22),RoundedCornerShape(topStart=18.dp,topEnd=18.dp))
                            .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(10.dp)) {
                            if (localPlayback) { MixingSwitch(app); SleepPicker(app) }
                            TextButton({ options=false; ambient=true },Modifier.fillMaxWidth()) {
                                Text(tr("Tela sempre ativa","Always-on display"))
                            }
                            listOf("Minimal","Tabbed","Chill","Beat",tr("Sem visualizador", "No visualizer")).forEachIndexed { i,label ->
                                if(i==2) HorizontalDivider(Modifier.padding(vertical=8.dp))
                                val checked = if(i<2) minimal == (i==0) else mode==i-2
                                Row(Modifier.fillMaxWidth().background(if(checked) Color.White.copy(.15f) else Color.Transparent,RoundedCornerShape(8.dp))
                                    .clickable {
                                        if(i<2) { minimal=i==0; prefs.edit().putBoolean("minimal",minimal).apply() }
                                        else { mode=i-2; prefs.edit().putInt("visualizer",mode).apply() }
                                    }.semantics { selected=checked }.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Text(label,Modifier.weight(1f),fontSize=17.sp)
                                    if(checked) Icon(Icons.Default.Check,null)
                                }
                            }
                            if (device!=null && mode==1) Text(tr("Beat requer áudio local. Usando Chill neste dispositivo.", "Beat requires local audio. Using Chill on this device."),Modifier.padding(10.dp))
                        }
                    }
                }
            }
        }
    }
}
    }
}

@Composable
private fun PlaybackInfo(song: Track) {
    val app = LocalContext.current.applicationContext as Aurral
    var show by remember(song.key) { mutableStateOf(false) }
    IconButton({ show = true }) { Icon(Icons.Default.Info,tr("Detalhes da faixa","Track details")) }
    if (show) {
        val info by produceState("", song.key) {
            while (true) {
                value = app.playbackSource.details()
                kotlinx.coroutines.delay(600)
            }
        }
        AlertDialog({ show = false }, title = { Text(song.title) },
            text = { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(song.artist)
                if (song.album.isNotBlank()) Text(song.album)
                Text(info.ifEmpty { tr("Aguardando áudio","Waiting for audio") })
            } }, confirmButton = { TextButton({ show = false }) { Text(tr("Fechar","Close")) } })
    }
}

@Composable
private fun SongActions(song: Track, model: LibraryModel) {
    val app = LocalContext.current.applicationContext as Aurral
    val session = app.session ?: return
    val offline by model.disconnected.collectAsState()
    val changes by model.favoriteChanges.collectAsState()
    val pending by model.pending.collectAsState()
    var picker by remember(song.key) { mutableStateOf(false) }
    val track by produceState(song,song,offline) {
        value = song
        if (!offline && song.favoriteKey == null) {
            try {
                val results = app.api.library(session,song.title).tracks
                value = results.firstOrNull { it.id == song.id && song.id > 0 }
                    ?: results.singleOrNull { musicKey(it.title)==musicKey(song.title) && musicKey(it.artist)==musicKey(song.artist) }
                    ?: song
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { /* The server may only have a playlist entry. */ }
        }
    }
    val target = if (offline) app.listening.display(session,track) else track
    val id = target.favoriteKey
    val liked = changes[id] ?: target.favorite
    IconButton({ model.favorite(target.copy(favorite=liked)) },enabled=id!=null && id !in pending) {
        Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            if (liked) tr("Remover das favoritas","Remove from favorites") else tr("Curtir","Like"))
    }
    IconButton({ picker=true },enabled=!offline && track.id>0 && track.albumId>0) {
        Icon(Icons.Default.Add,tr("Adicionar à playlist","Add to playlist"))
    }
    if (picker) PlaylistPicker(session,track.copy(job=null),{picker=false}) {
        picker=false
        model.playlistChanged()
    }
}
