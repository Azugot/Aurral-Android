package dev.aurral.android

import androidx.compose.ui.semantics.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import org.json.*

private val sources=listOf("discover","mix","trending","focus","newReleases")
internal fun flowCounts(data:JSONObject):List<Int> {
    val mix=data.optJSONObject("mix")
    val weights=sources.map { mix?.optDouble(it,0.0) ?: 0.0 }
    val total=weights.sum()
    if(total<=0) return listOf(10,10,10,0,0)
    val size=data.optInt("size",30).coerceIn(1,10000)
    val exact=weights.map { it*size/total }
    val counts=exact.map { it.toInt() }.toMutableList()
    exact.indices.sortedByDescending { exact[it]-counts[it] }.take((size-counts.sum()).coerceAtLeast(0)).forEach { counts[it]++ }
    return counts
}

private fun JSONObject.strings(key:String):List<String> {
    val a=optJSONArray(key) ?: return emptyList()
    return List(a.length()) { a.optString(it) }
}

@Composable
internal fun FlowManager(session:Session, model:LibraryModel, initial:String, close:()->Unit) {
    val api=(LocalContext.current.applicationContext as Aurral).api
    val scope=rememberCoroutineScope()
    val root=session.url.resolve("api/playlists/")!!
    var flows by remember { mutableStateOf<List<JSONObject>?>(null) }
    var selected by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String,()->Unit>?>(null) }
    var dirty by remember { mutableStateOf(false) }
    fun back() {
        if(busy) return
        val leave={ if(selected.isBlank() || initial.isNotBlank()) close() else { selected="";info="" }; dirty=false }
        if(dirty) confirm=tr("Descartar alterações?","Discard changes?") to leave else leave()
    }
    fun run(action:suspend ()->Unit) {
        if(busy) return
        busy=true
        info=""
        scope.launch {
            try { action() }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { info=message(e) }
            finally { busy=false }
        }
    }
    suspend fun reload() {
        flows=api.request(root.withId("status"),session.token,routeIp=session.routeIp).objects("flows")
    }
    fun submit(path:String,method:String="POST",body:JSONObject?=JSONObject(),removed:Boolean=false) = run {
        val url=path.split('/').fold(root) { u,s -> u.withId(s) }
        val result=api.request(url,session.token,body,session.routeIp,verb=method)
        if(!result.optBoolean("success",true)) throw HttpError(409)
        dirty=false
        val changed=selected
        val page=model.screen.value.mix
        val newName=result.optJSONObject("flow")?.text("name")
        if(page?.flow==true && page.id==changed) model.playlistChanged(page.copy(name=newName ?: page.name),removed)
        else model.playlistChanged()
        if(initial.isNotBlank()) close() else {
            selected=""
            info=if(result.optBoolean("queued")) tr("Na fila do servidor","Queued on server") else tr("Salvo","Saved")
            reload()
        }
    }
    Dialog(::back,DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        LaunchedEffect(session) { run { reload() } }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    IconButton(::back) { Icon(Icons.Default.KeyboardArrowLeft,tr("Voltar","Back")) }
                    Text(if(selected.isEmpty()) "Flows" else if(selected=="+") tr("Novo flow","New flow") else tr("Editar flow","Edit flow"),
                        Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                    if(selected.isEmpty()) IconButton({selected="+";info=""},enabled=!busy) { Icon(Icons.Default.Add,tr("Novo flow","New flow")) }
                }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(info.isNotBlank()) Text(info,Modifier.padding(8.dp),color=MaterialTheme.colorScheme.primary)
                val all=flows
                if(all==null) {
                    if(!busy) TextButton({run { reload() }}) { Text(tr("Recarregar","Reload")) }
                } else if(selected.isBlank()) LazyColumn {
                    if(all.isEmpty()) item { Text(tr("Crie um flow para renovar sua seleção de músicas.","Create a flow to refresh your music selection.")) }
                    items(all) { f ->
                        ListItem(modifier=Modifier.clickable(enabled=!busy) { selected=f.text("id");info="" },
                            leadingContent={ FlowCover(f) },headlineContent={ Text(f.text("name")) },
                            supportingContent={ Text("${f.optInt("size")} "+tr("faixas","tracks")+" · "+f.text("scheduleTime")) },
                            trailingContent={ Text(if(f.optBoolean("enabled")) tr("Ativo","Active") else tr("Pausado","Paused")) })
                    }
                } else if (selected != "+" && all.none { it.text("id")==selected }) {
                    Text(tr("Flow não encontrado","Flow not found"))
                } else key(selected) {
                    val creating=selected=="+"
                    val f=remember { all.firstOrNull { it.text("id")==selected } ?: JSONObject() }
                    val fields=remember { mutableStateMapOf<String,String>().apply {
                        for(k in listOf("name","yearFrom","yearTo")) put(k,f.text(k))
                        put("scheduleTime",f.text("scheduleTime").ifBlank { "08:00" })
                        for(k in listOf("tags","excludeTags","relatedArtists")) put(k,f.strings(k).joinToString(", "))
                    } }
                    val counts=remember { flowCounts(f).toMutableStateList() }
                    val flags=remember { mutableStateMapOf<String,Boolean>().apply {
                        for(k in listOf("recentListening","deepDive","recordHistory","showInLibrary","autoDownload"))
                            put(k,f.optBoolean(k,k=="recordHistory"))
                    } }
                    val days=remember { f.strings("scheduleDays").mapNotNull { it.toIntOrNull() }.ifEmpty { listOf(1) }.toMutableStateList() }
                    val path="flows/$selected"
                    val enabled=f.optBoolean("enabled")
                    fun save() {
                        val body=JSONObject().put("name",fields["name"]!!.trim()).put("size",counts.sum())
                            .put("mix",JSONObject(sources.zip(counts).toMap())).put("scheduleDays",JSONArray(days.sorted()))
                            .put("scheduleTime",fields["scheduleTime"])
                        flags.forEach { (k,v) -> if(!creating || k!="showInLibrary") body.put(k,v) }
                        for(k in listOf("tags","excludeTags","relatedArtists"))
                            body.put(k,JSONArray(fields[k]!!.split(',').map { it.trim() }.filter { it.isNotEmpty() }))
                        for(k in listOf("yearFrom","yearTo")) {
                            val value=fields[k]!!.trim()
                            if(value.isNotEmpty() && value.toIntOrNull() !in 1000..9999) {info=tr("Ano inválido","Invalid year");return}
                            body.put(k,value.toIntOrNull() ?: JSONObject.NULL)
                        }
                        if(body.optInt("yearFrom")>body.optInt("yearTo",9999) || !Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(fields["scheduleTime"]!!)) {
                            info=tr("Confira o período e o horário.","Check years and time.");return
                        }
                        if(counts[3]>0 && flags["recentListening"]!=true && fields["tags"].isNullOrBlank() && fields["relatedArtists"].isNullOrBlank()) {
                            info=tr("Inclua uma tag, um artista ou suas reproduções recentes.","Add a tag, artist or recent listening.");return
                        }
                        submit(if(creating) "flows" else path,if(creating) "POST" else "PUT",body)
                    }
                    @Composable fun field(k:String,label:String,modifier:Modifier=Modifier.fillMaxWidth()) {
                        OutlinedTextField(fields[k].orEmpty(),{fields[k]=it;dirty=true},modifier,singleLine=true,label={Text(label)},enabled=!busy)
                    }
                    @Composable fun toggle(k:String,label:String) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(label,Modifier.weight(1f))
                            Switch(flags[k]==true,{ flags[k]=it;dirty=true },enabled=!busy)
                        }
                    }
                    @Composable fun section(label:String) {
                        HorizontalDivider(Modifier.padding(top=10.dp))
                        Text(label,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            if(!creating) FlowCover(f)
                            field("name",tr("Nome do flow","Flow name"),Modifier.weight(1f))
                        }
                        val descriptions=listOf(tr("Suas recomendações","Your recommendations"),
                            tr("Músicas novas de artistas da sua biblioteca","New tracks by artists in your library"),
                            tr("Destaques da semana","Trending this week"),
                            tr("Artistas, tags ou histórico recente","Artists, tags or recent listening"),
                            tr("Álbuns recentes fora da biblioteca","Recent albums missing from your library"))
                        section("Mix · ${counts.sum()} "+tr("faixas","tracks"))
                        listOf(tr("Descobrir","Discover"),tr("Biblioteca","Library"),tr("Em alta","Trending"),
                            tr("Artistas e tags","Artists and tags"),tr("Lançamentos","New releases")).forEachIndexed { i,label ->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(top=6.dp,bottom=6.dp,end=8.dp)) {
                                    Text(label,color=if(counts[i]==0) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current)
                                    Text(descriptions[i],style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(12.dp)),
                                    verticalAlignment=Alignment.CenterVertically) {
                                IconButton({ counts[i]=(counts[i]-5).coerceAtLeast(0);dirty=true },enabled=!busy && counts[i]>0) { Text("−",style=MaterialTheme.typography.titleLarge,modifier=Modifier.semantics { contentDescription=tr("Menos faixas de ","Fewer tracks from ")+label }) }
                                Text(counts[i].toString())
                                IconButton({ counts[i]=(counts[i]+5).coerceAtMost(100);dirty=true },enabled=!busy && counts[i]<100) { Icon(Icons.Default.Add,tr("Mais faixas de ","More tracks from ")+label) }
                                }
                            }
                            if(i==3 && counts[i]>0) {
                                field("relatedArtists",tr("Artistas similares, separados por vírgula","Similar artists, comma separated"))
                                toggle("recentListening",tr("Usar reproduções recentes","Use recent listening"))
                            }
                        }
                        toggle("deepDive",tr("Faixas menos conhecidas","Deeper cuts"))
                        section(tr("Agendamento","Schedule"))
                        Row(Modifier.fillMaxWidth().border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(10.dp)).padding(3.dp)) {
                            tr("Dom Seg Ter Qua Qui Sex Sáb","Su M T W Th F S").split(' ').forEachIndexed { i,label ->
                                Box(Modifier.weight(1f).height(44.dp).background(if(i in days) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,RoundedCornerShape(8.dp))
                                    .clickable(enabled=!busy && (i !in days || days.size>1)) { if(i in days) days.remove(i) else days.add(i);dirty=true },contentAlignment=Alignment.Center) { Text(label,style=MaterialTheme.typography.labelSmall) }
                            }
                        }
                        var timeOpen by remember { mutableStateOf(false) }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(tr("Hora do servidor","Server time"),Modifier.weight(1f))
                            Box {
                                OutlinedButton({timeOpen=true},enabled=!busy) {
                                    Text(fields["scheduleTime"].orEmpty())
                                    Icon(Icons.Default.ArrowDropDown,null)
                                }
                                DropdownMenu(timeOpen,{timeOpen=false},Modifier.heightIn(max=288.dp)) {
                                    repeat(24) { hour ->
                                        val time=hour.toString().padStart(2,'0')+":00"
                                        DropdownMenuItem({Text(time)},{
                                            fields["scheduleTime"]=time
                                            dirty=true
                                            timeOpen=false
                                        })
                                    }
                                }
                            }
                        }
                        section(tr("Filtros","Filters"))
                        field("tags",tr("Incluir tags","Only these tags"))
                        field("excludeTags",tr("Excluir tags","Skip these tags"))
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            field("yearFrom",tr("De","From"),Modifier.weight(1f))
                            field("yearTo",tr("Até","To"),Modifier.weight(1f))
                        }
                        section("Playlist")
                        toggle("autoDownload",tr("Baixar automaticamente no servidor","Download automatically on server"))
                        toggle("recordHistory",tr("Registrar reproduções","Scrobble plays"))
                        if(!creating) {
                            toggle("showInLibrary",tr("Mostrar na biblioteca","Show in library"))
                            HorizontalDivider()
                            val available=!dirty && !busy
                            if(dirty) Text(tr("Salve antes de executar outras ações.","Save before other actions."))
                            TextButton({confirm=tr("Atualizar as faixas do flow agora?","Refresh flow tracks now?") to { submit("start/$selected") }},enabled=available) { Text(tr("Gerar agora","Run now")) }
                            TextButton({submit("$path/static-playlist",body=JSONObject().put("name",f.text("name")))},enabled=available) { Text(tr("Salvar como playlist fixa","Save as static playlist")) }
                            TextButton({confirm=tr("Baixar as faixas do flow no servidor?","Download flow tracks on the server?") to { submit("$path/download") }},enabled=available) { Text(tr("Baixar no servidor","Download on server")) }
                            TextButton({
                                confirm=(if(enabled) tr("Desativar cancela tarefas e remove as faixas do flow no servidor. Continuar?","Disabling cancels jobs and removes flow tracks on the server. Continue?") else tr("Ativar e atualizar este flow?","Enable and refresh this flow?")) to {
                                    submit("$path/enabled","PUT",JSONObject().put("enabled",!enabled))
                                }
                            },enabled=available) { Text(if(enabled) tr("Desativar flow","Disable flow") else tr("Ativar flow","Enable flow")) }
                            TextButton({confirm=tr("Excluir este flow e suas faixas no servidor?","Delete this flow and its tracks on the server?") to { submit(path,"DELETE",null,true) }},enabled=available) { Text(tr("Excluir flow","Delete flow"),color=MaterialTheme.colorScheme.error) }
                        }
                    }
                    Button(::save,Modifier.fillMaxWidth().padding(vertical=8.dp),enabled=dirty && !busy && days.isNotEmpty() && counts.sum()>0 && !fields["name"].isNullOrBlank()) {
                        Text(tr("Salvar","Save"))
                    }
                }
            }
        }
        confirm?.let { (question,action) -> AlertDialog({confirm=null},title={Text(question)},
            confirmButton={TextButton({confirm=null;action()}) { Text(tr("Confirmar","Confirm")) }},
            dismissButton={TextButton({confirm=null}) {Text(tr("Cancelar","Cancel"))}}) }
    }
}

@Composable private fun FlowCover(f:JSONObject) {
    PlaylistImage(MusicList(f.text("id"),f.text("name"),true,null,false,true,revision=f.optLong("artworkRevision")),Modifier.size(56.dp)) {
        Icon(Icons.Default.List,null)
    }
}
