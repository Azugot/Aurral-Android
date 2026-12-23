package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.media3.common.Player
import kotlinx.coroutines.*
import kotlin.math.*

private fun Fade.label() = when(this) {
    Fade.SMOOTH -> tr("Suave","Smooth")
    Fade.LINEAR -> "Linear"
    Fade.RISE -> "Crescendo"
    Fade.DIP -> "Fade out / in"
    Fade.CUT -> tr("Corte","Cut")
    Fade.OVERLAP -> tr("Sobrepor","Overlap")
}

private fun Tone.label() = when(this) {
    Tone.THREE_BAND -> tr("Três bandas","Three bands")
    Tone.FLAT -> tr("Neutro","Flat")
    Tone.BASS -> tr("Troca de graves","Bass swap")
    Tone.HIGH_PASS -> tr("Passa-alta","High pass")
    Tone.LOW_PASS -> tr("Passa-baixa","Low pass")
}

@Composable private fun ToggleMix(label:String, checked:Boolean, change:(Boolean)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f))
        Switch(checked,change)
    }
}

@Composable internal fun MixingSwitch(app: Aurral) {
    val pref = app.mixing
    Row(Modifier.fillMaxWidth().toggleable(pref.enabled,role=Role.Switch,onValueChange=pref::enable)
        .padding(horizontal=16.dp).heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(tr("Mixagem local","Local mixing"),Modifier.weight(1f))
        Switch(pref.enabled,null)
    }
}

@Composable internal fun MixingSettings() {
    val app = LocalContext.current.applicationContext as Aurral
    val prefs = app.mixPrefs
    MixingSwitch(app)
    Text(tr("Só neste aparelho, fora do Lounge. Desativar mantém seus ajustes.",
        "On this device only, outside Lounge. Turning off keeps your settings."))
    if (!app.mixing.enabled) return
    var charging by remember { mutableStateOf(MixAnalysisService.enabled(app)) }
    val scope = rememberCoroutineScope()
    var cleared by remember { mutableStateOf(false) }
    var config by remember { mutableStateOf(Transition.read(prefs.getString("global", Transition(4).encode()))) }
    var auto by remember { mutableStateOf(prefs.getBoolean("auto",false)) }
    var albums by remember { mutableStateOf(prefs.getBoolean("albums",true)) }
    var manual by remember { mutableStateOf(prefs.getBoolean("manual",false)) }
    var silence by remember { mutableStateOf(prefs.getBoolean("silence",false)) }
    var beats by remember { mutableStateOf(prefs.getBoolean("beats",false)) }
    var normalize by remember { mutableStateOf(prefs.getBoolean("normalize",false)) }
    ToggleMix("Automix",auto) {
        auto = it
        prefs.edit { putBoolean("auto",it) }
    }
    if (auto) Text(tr("Usa o ritmo estimado de downloads e faixas em cache. Sem análise, usa 4 segundos.",
        "Uses estimated tempo for downloads and cached audio. Falls back to 4 seconds."))
    else MixControls(config,12) {
        config = it
        prefs.edit { putString("global",it.encode()) }
    }
    ToggleMix(tr("Preservar faixas do mesmo álbum","Preserve same-album transitions"),albums) {
        albums = it
        prefs.edit { putBoolean("albums",it) }
    }
    if (auto) ToggleMix(tr("Alinhar batidas (±5%)","Match beats (±5%)"),beats) {
        beats = it
        prefs.edit { putBoolean("beats",it) }
    }
    ToggleMix(tr("Fade ao avançar manualmente","Fade on manual skip"),manual) {
        manual = it
        prefs.edit { putBoolean("manual",it) }
    }
    ToggleMix(tr("Pular silêncios","Skip silence"),silence) {
        silence = it
        prefs.edit { putBoolean("silence",it) }
    }
    ToggleMix(tr("Nivelar volume (RMS)","Level volume (RMS)"),normalize) {
        normalize = it
        prefs.edit { putBoolean("normalize",it) }
    }
    ToggleMix(tr("Analisar downloads ao carregar","Analyze downloads while charging"),charging) {
        MixAnalysisService.configure(app,it)
        charging = MixAnalysisService.enabled(app)
    }
    TextButton({
        scope.launch {
            withContext(Dispatchers.IO) {
                java.io.File(app.cacheDir,"mix-peaks").listFiles().orEmpty().filter { !it.name.endsWith(".part") }.forEach { it.delete() }
            }
            cleared = true
        }
    }) { Text(if (cleared) tr("Cache limpo","Cache cleared") else tr("Limpar cache de análise","Clear analysis cache")) }
    Text(tr("Abra uma playlist e toque em Mixar para ouvir e salvar transições específicas.",
        "Open a playlist and tap Mix to preview and save individual transitions."))
}

@Composable private fun Options(content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement=Arrangement.spacedBy(8.dp),content=content)
}

private val bandColors = listOf(Color(0xFFFFBD56),Color(0xFF45D7CB),Color(0xFFF58CDE))

@Composable private fun MixControls(mix:Transition, maxSeconds:Int, change:(Transition)->Unit) {
    Text(if (mix.seconds == 0) tr("Sem transição","No transition") else "Crossfade · ${mix.seconds} s")
    Slider(mix.seconds.toFloat(), { change(mix.copy(seconds=it.roundToInt())) },
        valueRange=0f..maxSeconds.toFloat(),steps=maxSeconds-1)
    if (mix.seconds == 0) return
    Text("Volume",style=MaterialTheme.typography.titleMedium)
    Options {
        Fade.entries.forEach { fade ->
            FilterChip(mix.fade == fade,{change(mix.copy(fade=fade))},{Text(fade.label())})
        }
    }
    Text(tr("EQ e filtros","EQ and filters"),style=MaterialTheme.typography.titleMedium)
    Options {
        Tone.entries.forEach { tone ->
            FilterChip(mix.tone == tone,{change(mix.copy(tone=tone))},{Text(tone.label())})
        }
    }
    if (mix.tone == Tone.THREE_BAND) {
        listOf(tr("Graves","Bass"),tr("Médios","Mids"),tr("Agudos","Treble")).forEachIndexed { i,label ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(bandColors[i],RoundedCornerShape(5.dp)))
                Text("  $label · ${mix.bands[i]}%")
            }
            Slider(mix.bands[i].toFloat(), { v ->
                change(mix.copy(bands=mix.bands.toMutableList().also { it[i]=v.roundToInt() }))
            },valueRange=10f..90f,steps=15)
        }
    }
    Text(tr("Efeito de saída","Outgoing effect"),style=MaterialTheme.typography.titleMedium)
    Options {
        Tail.entries.forEach { effect ->
            FilterChip(mix.tail == effect,{change(mix.copy(tail=effect))},{
                Text(when(effect) {
                    Tail.NONE -> tr("Nenhum","None")
                    Tail.ECHO -> tr("Eco","Echo")
                    Tail.AFTERGLOW -> "Afterglow"
                })
            })
        }
    }
    Text(tr("Início e fim da curva","Curve start and end")+" · ${mix.start}% – ${mix.end}%")
    RangeSlider(mix.start.toFloat()..mix.end.toFloat(), {
        if (it.endInclusive - it.start >= 5) change(mix.copy(start=it.start.roundToInt(),end=it.endInclusive.roundToInt()))
    }, valueRange=0f..100f)
}

@Composable private fun TrackHeading(song:Track, data:Analysis?) {
    Row(Modifier.queueSwipe(song),verticalAlignment=Alignment.CenterVertically) {
        Cover(song.cover,Modifier.size(44.dp))
        Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
            Text(song.title, maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(song.artist,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if (data != null) Column {
            if (data.bpm > 0) Text("≈ ${data.bpm} BPM")
            if (data.cues.camelot.isNotBlank()) Text("≈ "+data.cues.camelot)
        }
    }
    if (data != null) {
        val cues = data.cues
        fun stamp(ms:Int) = "${ms/60000}:"+((ms/1000)%60).toString().padStart(2,'0')
        val labels = listOfNotNull(
            if (cues.voiceMs >= 0) tr("Possível vocal","Possible vocal")+" ≈ "+stamp(cues.voiceMs) else null,
            if (cues.dropMs >= 0) "Drop ≈ "+stamp(cues.dropMs) else null)
        if (labels.isNotEmpty()) Text(labels.joinToString(" · "),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun Waveform(data:Analysis?, incoming:Boolean, mix:Transition, cursor:Float?, zoom:Int, pan:Float, change:(Transition)->Unit) {
    val latest by rememberUpdatedState(mix)
    val update by rememberUpdatedState(change)
    val color = if (incoming) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val left = pan*(1f-1f/zoom)
    val drag = if (mix.seconds == 0) Modifier else Modifier.pointerInput(zoom,left) {
        var startHandle = false
        detectHorizontalDragGestures(onDragStart = { point ->
            startHandle = (left + point.x / size.width / zoom)*100 < (latest.start + latest.end) / 2f
        }) { event, _ ->
            event.consume()
            val percent = ((left + event.position.x / size.width / zoom)*100).roundToInt()
            update(if (startHandle) latest.copy(start=percent.coerceIn(0,latest.end - 5))
                else latest.copy(end=percent.coerceIn(latest.start + 5,100)))
        }
    }
    Canvas(Modifier.fillMaxWidth().height(88.dp).then(drag).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))) {
        val count = (size.width/4).toInt().coerceAtLeast(1)
        val length = min(data?.peaks?.size ?: 0, max(1,mix.seconds)*100)
        var last:Offset? = null
        for (i in 0..count) {
            val screen = i.toFloat()/count
            val x = (left + screen/zoom).coerceIn(0f,1f)
            if (data != null && length > 0) {
                val index = (if (incoming) 0 else data.peaks.size-length) + (x*(length-1)).toInt()
                val height = data.peaks[index] * size.height * .46f
                drawLine(color.copy(alpha=.36f),Offset(size.width*screen,center.y-height),Offset(size.width*screen,center.y+height),3f)
            }
            val point = Offset(size.width*screen, size.height*(.92f - mix.gain(x,incoming)*.84f))
            if (mix.seconds > 0) last?.let { drawLine(color,it,point,3f) }
            last = point
        }
        if (mix.seconds > 0) {
            if (mix.tone == Tone.THREE_BAND) mix.bands.forEachIndexed { i,center ->
                val x = (center/100f-left)*zoom*size.width
                if (x in 0f..size.width) drawLine(bandColors[i],Offset(x,0f),Offset(x,size.height),2.dp.toPx())
            }
            for (handle in listOf(mix.start,mix.end)) {
                val screen = (handle/100f-left)*zoom
                if (screen !in 0f..1f) continue
                drawCircle(color,5.dp.toPx(),Offset((size.width*screen).coerceIn(5.dp.toPx(),size.width-5.dp.toPx()),
                    size.height*(.92f-mix.gain(handle/100f,incoming)*.84f)))
            }
        }
        cursor?.let { (it-left)*zoom }?.takeIf { it in 0f..1f }?.let { drawLine(Color.White,Offset(size.width*it,0f),Offset(size.width*it,size.height),3f) }
    }
}

@Composable internal fun PlaylistMixer(session:Session,list:MusicList,songs:List<Track>,player:Player?,
    dismiss:()->Unit,play:(List<Track>)->Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val prefs = app.mixPrefs
    var index by remember(songs) { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    var progress by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun back() {
        if (index >= 0) index = -1 else { job?.cancel(); dismiss() }
    }
    Dialog(::back, DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal=16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(::back) { Text(tr("Voltar","Back")) }
                    Text(if (index < 0) list.name else tr("Mixar transição","Mix transition"),
                        Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if (index >= 0) {
                    PairEditor(app,session,list,songs[index],songs[index+1],player,::back)
                } else {
                    if (job != null) {
                        TextButton({ job?.cancel() }) { Text(tr("Cancelar análise","Cancel analysis")+" · $progress/${songs.size}") }
                    } else Options {
                        listOf("Automix","Smooth","Energy","Party","Journey").forEachIndexed { mode, title ->
                            OutlinedButton({
                                progress = 0
                                job = scope.launch {
                                    try {
                                        val data = songs.map { song -> app.analysis(session,song)?.copy(peaks=emptyList()).also { progress++ } }
                                        ensureActive()
                                        if (mode == 0) {
                                            val preserve = prefs.getBoolean("albums",true)
                                            val edit = prefs.edit()
                                            for (i in 0 until songs.lastIndex) {
                                                if (preserve && songs[i].albumId > 0 && songs[i].albumId == songs[i+1].albumId) continue
                                                val key = mixKey(session,list,songs[i],songs[i+1])
                                                if (!prefs.contains(key)) edit.putString(key,automaticMix(data[i],data[i+1]).encode())
                                            }
                                            edit.apply()
                                        } else {
                                            val order = smartOrder(data,mode)
                                            play(order.map { songs[it] })
                                        }
                                    } finally { job = null }
                                }
                            }) { Text(title) }
                        }
                    }
                    Text(tr("Automix preenche transições livres. Os outros modos tocam em uma nova ordem.",
                        "Automix fills unset transitions. Other modes play a new order."),style=MaterialTheme.typography.bodySmall)
                    key(job) {
                        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(vertical=14.dp)) {
                            itemsIndexed(songs) { i,song ->
                                TrackHeading(song,null)
                                if (i < songs.lastIndex) {
                                    val saved = prefs.getString(mixKey(session,list,song,songs[i+1]),null)
                                    val mix = Transition.read(saved)
                                    TextButton({index=i},Modifier.fillMaxWidth(),enabled=job==null) {
                                        Text(when {
                                            saved == null -> tr("Editar transição","Edit transition")
                                            mix.seconds == 0 -> tr("Sem transição","No transition")
                                            else -> mix.fade.label()+" · ${mix.seconds} s"
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun smartOrder(data:List<Analysis?>, mode:Int):List<Int> {
    val shuffled = data.indices.shuffled()
    val energy = shuffled.sortedBy { data[it]?.energy ?: 0f }
    return when(mode) {
        1 -> shuffled.sortedBy { data[it]?.bpm ?: 0 }
        2 -> energy
        3 -> energy.reversed()
        else -> energy.indices.map { if (it%2 == 0) energy[it/2] else energy[energy.lastIndex-it/2] }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable private fun PairEditor(app:Aurral, session:Session, list:MusicList, a:Track, b:Track, player:Player?, back:()->Unit) {
    val prefs = app.mixPrefs
    val key = remember(a,b) { mixKey(session,list,a,b) }
    val initial = remember(key) { Transition.read(prefs.getString(key,prefs.getString("global",Transition(4).encode()))) }
    var mix by remember { mutableStateOf(initial) }
    var presetName by remember { mutableStateOf("") }
    var presets by remember { mutableStateOf(prefs.all.keys.filter { it.startsWith("preset:") }.sorted()) }
    var audition by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf(false) }
    var cursor by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf(false) }
    val analysis by produceState<Pair<Analysis?,Analysis?>?>(null,key) {
        value = app.analysis(session,a) to app.analysis(session,b)
    }
    val first = analysis?.first
    val second = analysis?.second
    if (preview) {
        DisposableEffect(player) {
            val resume = player?.playWhenReady == true
            val original = player?.currentMediaItem
            player?.pause()
            onDispose {
                if (resume && app.session === session && player?.currentMediaItem == original) player?.play()
            }
        }
        LaunchedEffect(mix,audition) {
            delay(180)
            val processor = MixProcessor()
            val audio = app.audioPlayer(processor)
            val engine = Mixer(app,audio,processor,if (audition==0) mix else Transition())
            try {
                val tracks = when (audition) {
                    2 -> listOf(a)
                    3 -> listOf(b)
                    else -> listOf(a,b)
                }
                audio.setMediaItems(tracks.map { it.media(session.url) })
                audio.prepare()
                withTimeout(15000) {
                    while (audio.trackDuration() <= 0) { check(audio.playerError == null); delay(50) }
                }
                val start = (audio.trackDuration() - mix.seconds * 1000L - 2500).coerceAtLeast(0)
                val loopStart = if (audition == 3) 0L else start
                audio.seekTo(0,loopStart)
                audio.play()
                while (isActive && app.session === session && player?.isPlaying != true) {
                    check(audio.playerError == null)
                    val playingB = audition == 3 || audio.currentMediaItemIndex == 1
                    if (audio.playbackState == Player.STATE_ENDED || (playingB && audio.currentPosition > mix.seconds*1000L + 2400)) {
                        audio.seekTo(0,loopStart)
                    } else if (!playingB) {
                        cursor = (1f-(audio.trackDuration()-audio.currentPosition)/max(1,mix.seconds*1000).toFloat()).coerceIn(0f,1f)
                    } else {
                        cursor = (audio.currentPosition / max(1,mix.seconds*1000).toFloat()).coerceIn(0f,1f)
                    }
                    delay(40)
                }
                preview = false
            } catch (_: TimeoutCancellationException) { error = true; preview = false }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true; preview = false }
            finally {
                engine.close()
                audio.release()
                cursor = null
            }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        TrackHeading(a,first)
        var zoom by remember { mutableIntStateOf(1) }
        var pan by remember { mutableFloatStateOf(.5f) }
        Waveform(first,false,mix,cursor,zoom,pan) { mix=it }
        Waveform(second,true,mix,cursor,zoom,pan) { mix=it }
        Options {
            listOf(1,2,4,8).forEach { scale ->
                FilterChip(zoom==scale,{zoom=scale},{Text("×$scale")})
            }
        }
        if (zoom > 1) {
            Text(tr("Posição do zoom","Zoom position"))
            Slider(pan,{pan=it})
        }
        TrackHeading(b,second)
        if (analysis == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (first == null || second == null) Text(tr("Formas de onda disponíveis para downloads e áudio em cache compatível.",
            "Waveforms require compatible downloads or cached audio."),style=MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            OutlinedButton({ error=false; preview=!preview }) {
                Text(if (preview) tr("Parar","Stop") else tr("Prévia em loop","Loop preview"))
            }
            Button({prefs.edit { putString(key,mix.encode()) }; back()}) {Text(tr("Salvar","Save"))}
        }
        Options {
            listOf(tr("Mixagem","Mix"),"Original",tr("Só A","Solo A"),tr("Só B","Solo B")).forEachIndexed { i,title ->
                FilterChip(audition==i,{audition=i},{Text(title)})
            }
        }
        if (error) Text(tr("Prévia indisponível","Preview unavailable"),color=MaterialTheme.colorScheme.error)
        Options {
            TextButton({mix=automaticMix(first,second)}) {Text("Automix")}
            TextButton({mix=initial}) {Text(tr("Desfazer","Undo"))}
            TextButton({prefs.edit { remove(key) };back()}) {Text(tr("Usar padrão","Use default"))}
            TextButton({prefs.edit { putString("preset",mix.encode()) }}) {Text(tr("Copiar","Copy"))}
            TextButton({mix=Transition.read(prefs.getString("preset",null))},enabled=prefs.contains("preset")) {Text(tr("Colar","Paste"))}
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(presetName,{presetName=it.take(36)},Modifier.weight(1f),singleLine=true,
                label={Text(tr("Nome da predefinição","Preset name"))})
            TextButton({
                val name = "preset:" + presetName.trim()
                prefs.edit { putString(name,mix.encode()) }
                presets = (presets + name).distinct().sorted()
                presetName = ""
            },enabled=presetName.isNotBlank()) { Text(tr("Guardar","Store")) }
        }
        if (presets.isNotEmpty()) Options {
            presets.forEach { name ->
                InputChip(false, {mix=Transition.read(prefs.getString(name,null))}, {Text(name.removePrefix("preset:"))},
                    trailingIcon={Text(" × ",Modifier.clickable {
                        prefs.edit { remove(name) }
                        presets = presets - name
                    })})
            }
        }
        if (first != null && first.bpm > 0) {
            Text(tr("Compassos estimados em 4/4","Estimated bars in 4/4"))
            Options {
                for (bars in listOf(2,4,8)) {
                    OutlinedButton({mix=mix.copy(seconds=first.bars(bars),speed=1f,offset=0)},enabled=bars*240 <= first.bpm*30) {Text("$bars")}
                }
            }
        }
        val aligned = remember(analysis,mix) { beatAligned(first,second,mix.copy(speed=1f,offset=0)) }
        if (aligned.speed != 1f || aligned.offset != 0 || mix.speed != 1f || mix.offset != 0) {
            ToggleMix(tr("Alinhar batidas (±5%)","Match beats (±5%)"),mix.speed != 1f || mix.offset != 0) {
                mix = if (it) aligned else mix.copy(speed=1f,offset=0)
            }
        }
        MixControls(mix,30) {
            mix = if (it.seconds == mix.seconds) it else it.copy(speed=1f,offset=0)
        }
    }
}
