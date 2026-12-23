package dev.aurral.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private data class EditPrompt(val label: String, val run: () -> Unit)

@Composable
internal fun PlaylistEditor(session: Session, list: MusicList?, rows: List<PlaylistEntry>, tracks: List<Track>, section: EditSection, close: () -> Unit,
    done: (MusicList?, Boolean) -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val api = app.api
    val byJob = remember(tracks) { tracks.associateBy { it.job } }
    val scope = rememberCoroutineScope()
    val base = session.url.resolve("api/playlists/static-playlists")!!
    val url = list?.let { base.withId(it.id) } ?: base
    var name by remember { mutableStateOf(list?.name.orEmpty()) }
    var tab by remember { mutableIntStateOf(when(section) { EditSection.TRACKS -> 0; EditSection.ADD -> 1; else -> 2 }) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<EditPrompt?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var targets by remember { mutableStateOf<List<MusicList>?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>?>(null) }
    var recommendations by remember { mutableStateOf<List<JSONObject>?>(null) }
    var username by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf(list == null) }
    var userId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(list) {
        if (list == null) return@LaunchedEffect
        try {
            val user = api.request(session.url.resolve("api/auth/me")!!, session.token,
                routeIp = session.routeIp).getJSONObject("user")
            userId = user.optLong("id", -1L)
            owner = user.text("role") == "admin" || userId == list.owner
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = message(e) }
    }
    LaunchedEffect(query) {
        results = null
        if (query.trim().length < 2) return@LaunchedEffect
        delay(320)
        try { results = api.searchResults(session, query.trim(), true).tracks.filter { it.id > 0 && it.albumId > 0 } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = message(e) }
    }
    fun execute(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { busy = false }
        }
    }
    fun edit(method: String, path: String = "", data: JSONObject? = null,
             removed: Boolean = false, image: android.net.Uri? = null) = execute {
        val root = if (path.startsWith("artwork")) session.url.resolve("api/playlists/artwork")!!
            .withId(requireNotNull(list).id) else url
        val endpoint = path.removePrefix("artwork").split('/').filter { it.isNotEmpty() }
            .fold(root) { u, part -> u.withId(part) }
        val upload = image?.let { uri ->
            withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                val mime = requireNotNull(resolver.getType(uri)).also { require(it.startsWith("image/")) }
                val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > 8388608) throw HttpError(413)
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                bytes.toRequestBody(mime.toMediaType())
            }
        }
        val response = api.request(endpoint, session.token, data, session.routeIp, verb = method, upload = upload)
        if (!response.optBoolean("success", true) || response.objects("rejected").isNotEmpty()) throw HttpError(409)
        if (path == "track-moves" || path == "track-removals") {
            val statusUrl = url.withId("operations").withId(response.getString("operationId"))
            var complete = false
            for (attempt in 1..24) {
                delay(500)
                val status = api.request(statusUrl, session.token, routeIp = session.routeIp)
                if (status.text("state") == "failed" || status.objects("outcomes").any { it.text("status") == "failed" })
                    throw HttpError(409)
                if (status.text("state") == "completed") { complete = true; break }
            }
            if (!complete) throw java.net.SocketTimeoutException()
        } else if (response.optBoolean("queued")) delay(650)
        val updated = if (removed || list == null) null else try {
            api.lists(session).firstOrNull { it.id == list.id && !it.flow }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { list }
        done(updated, removed)
    }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) edit("PUT", "artwork", image = it)
    }
    var added by remember { mutableStateOf(emptySet<Pair<String,String>>()) }
    var edited by remember(rows) { mutableStateOf(rows) }
    val dismiss = { if (!busy) { if (added.isEmpty() && edited == rows) close() else done(list,false) } }
    var advanced by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<JSONObject>?>(null) }
    LaunchedEffect(tab,recent) {
        if(tab!=1 || list==null || list.synced) return@LaunchedEffect
        error=null
        try {
            if(recent && history==null) history=api.plays(session,0).map {
                JSONObject().put("trackName",it.title).put("artistName",it.artist)
            }
            if(!recent && recommendations==null) recommendations=api.request(url.withId("recommendations"),
                session.token,routeIp=session.routeIp).objects("tracks")
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error=message(e) }
    }
    if (section == EditSection.DELETE) {
        AlertDialog(dismiss, title = { Text(tr("Excluir playlist?", "Delete playlist?")) },
            text = { Text(error ?: (name + "\n" + tr("Os arquivos serão mantidos.", "Audio files will be kept."))) },
            confirmButton = {
                TextButton({ edit("DELETE", removed = true) }, enabled = !busy && owner) {
                    Text(tr("Excluir playlist", "Delete playlist"), color = MaterialTheme.colorScheme.error)
                }
            }, dismissButton = { TextButton(dismiss) { Text(tr("Cancelar", "Cancel")) } })
        return
    }
        prompt?.let { action ->
            AlertDialog({ prompt = null }, title = { Text(action.label) },
                confirmButton = { Button({ prompt = null; action.run() }) { Text(tr("Confirmar", "Confirm")) } },
                dismissButton = { TextButton({ prompt = null }) { Text(tr("Cancelar", "Cancel")) } })
        }
    if (list!=null && !advanced && section in setOf(EditSection.DETAILS,EditSection.SYNC,EditSection.MANAGE)) {
        Actions(dismiss) {
            Row(Modifier.padding(start=20.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(when(section) {
                    EditSection.SYNC -> tr("Sincronização automática","Auto-sync")
                    EditSection.DETAILS -> tr("Editar playlist","Edit playlist")
                    else -> tr("Gerenciar","Manage")
                },Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                IconButton(dismiss) { Icon(Icons.Default.Close,tr("Fechar","Close")) }
            }
            error?.let { Text(it,Modifier.padding(16.dp),color=MaterialTheme.colorScheme.error) }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            @Composable fun choice(label:String,selected:Boolean,fn:()->Unit) {
                Row(Modifier.fillMaxWidth().clickable(enabled=!busy,onClick=fn).padding(horizontal=20.dp,vertical=16.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f))
                    if(selected) Icon(Icons.Default.Check,null,Modifier.size(18.dp))
                }
            }
            if(owner && section==EditSection.DETAILS) {
                PlaylistImage(list,Modifier.align(Alignment.CenterHorizontally).size(180.dp)) {
                    Icon(Icons.Default.List,null,Modifier.size(72.dp))
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=12.dp)) {
                    for(style in listOf("artist","simple")) TextButton({
                        edit("POST","artwork/generate",JSONObject().put("style",style))
                    }) { Text(if(style=="simple") tr("Simples","Simple") else tr("Aleatória","Shuffle")) }
                    TextButton({ upload.launch("image/*") }) { Text(tr("Enviar","Upload")) }
                    TextButton({ edit("POST","artwork/restore",JSONObject()) }) { Text("Original") }
                    IconButton({ prompt=EditPrompt(tr("Remover capa?","Remove cover?")) { edit("DELETE","artwork") } }) {
                        Icon(Icons.Default.Delete,tr("Remover","Remove"))
                    }
                }
                OutlinedTextField(name,{name=it},Modifier.padding(horizontal=16.dp).fillMaxWidth(),singleLine=true,
                    label={ Text(tr("Nome da playlist","Playlist name")) })
                Row(Modifier.align(Alignment.End).padding(16.dp)) {
                    TextButton(dismiss) { Text(tr("Cancelar","Cancel")) }
                    Button({ edit("PUT",data=JSONObject().put("name",name.trim())) },enabled=!busy && name.isNotBlank() && name.trim()!=list.name) {
                        Text(tr("Salvar","Save"))
                    }
                }
            } else if(owner && section==EditSection.SYNC) {
                for(hours in listOf(6,12,24,72)) {
                    choice(if(hours==72) tr("A cada 3 dias","Every 3 days") else tr("A cada $hours horas","Every $hours hours"),list.syncHours==hours) {
                        edit("PUT",data=JSONObject().put("importSource",JSONObject().put("syncIntervalHours",hours).put("syncEnabled",true)))
                    }
                }
                choice(tr("Sincronizar agora","Sync now"),false) { edit("POST","sync",JSONObject()) }
            } else {
                if(owner) {
                    if(list.synced) choice(tr("Manter faixas removidas na sincronização","Keep tracks removed on sync"),list.keepRemoved) {
                        edit("PUT",data=JSONObject().put("importSource",JSONObject().put("keepRemovedTracks",!list.keepRemoved)))
                    }
                    choice(tr("Histórico de reprodução","Scrobble tracks"),list.history) {
                        edit("PUT","record-history",JSONObject().put("enabled",!list.history))
                    }
                    choice(tr("Mostrar disponibilidade","Show track availability"),list.availability) {
                        edit("PUT","track-availability",JSONObject().put("enabled",!list.availability))
                    }
                    if(list.synced) choice(tr("Parar sincronização","Stop syncing"),false) {
                        prompt=EditPrompt(tr("Parar sincronização?","Stop syncing?")) {
                            edit("PUT",data=JSONObject().put("importSource",JSONObject.NULL))
                        }
                    }
                }
                Action(R.drawable.ic_tune,tr("Mais ajustes e colaboradores","More settings and collaborators"),true) { advanced=true }
            }
        }
        return
    }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(dismiss) { Icon(Icons.Default.Close, tr("Fechar", "Close")) }
                    Text(if(tab==1) tr("Adicionar a esta playlist","Add to this playlist") else list?.name ?: tr("Nova playlist", "New playlist"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (list != null && section!=EditSection.ADD) SectionTabs(listOf(tr("Faixas", "Tracks"), tr("Adicionar", "Add"), tr("Ajustes", "Settings")), tab) { tab = it }
                if (list == null || tab == 2) Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (owner && section !in setOf(EditSection.SYNC, EditSection.MANAGE)) {
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(tr("Nome da playlist", "Playlist name")) })
                        Button({
                            val body = JSONObject().put("name", name.trim())
                            if (list == null) edit("POST", data = body.put("tracks", JSONArray()).put("downloadMissing", false))
                            else edit("PUT", data = body)
                        }, enabled = !busy && name.isNotBlank() && name.trim() != list?.name) {
                            Text(if (list == null) tr("Criar playlist", "Create playlist") else tr("Renomear", "Rename"))
                        }
                    }
                    if (list != null) {
                        if (owner) {
                            @Composable fun setting(label: String, key: String, checked: Boolean) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(label, Modifier.weight(1f))
                                    Switch(checked, { edit("PUT", key, JSONObject().put("enabled", it)) }, enabled = !busy)
                                }
                            }
                            if (section != EditSection.SYNC) setting(tr("Histórico de reprodução", "Listening history"), "record-history", list.history)
                            if (section != EditSection.SYNC) setting(tr("Mostrar disponibilidade", "Show availability"), "track-availability", list.availability)
                            if (list.synced) {
                                Text(tr("Sincronização automática", "Auto-sync"), style = MaterialTheme.typography.titleMedium)
                                TextButton({ edit("POST", "sync", JSONObject()) }) { Text(tr("Sincronizar agora", "Sync now")) }
                                Row {
                                    for (hours in listOf(6,12,24)) TextButton({
                                        edit("PUT", data = JSONObject().put("importSource", JSONObject()
                                            .put("syncIntervalHours", hours).put("syncEnabled", true)))
                                    }) { Text("$hours h") }
                                }
                                TextButton({ prompt = EditPrompt(tr("Parar sincronização?", "Stop syncing?")) {
                                    edit("PUT", data = JSONObject().put("importSource", JSONObject.NULL))
                                } }) { Text(tr("Parar sincronização", "Stop syncing")) }
                            }
                            HorizontalDivider()
                            Text(tr("Capa da playlist", "Playlist cover"), style = MaterialTheme.typography.titleMedium)
                            TextButton({ upload.launch("image/*") }, enabled = !busy) { Text(tr("Escolher imagem · 8 MB", "Choose image · 8 MB")) }
                            Row {
                                TextButton({ edit("POST", "artwork/generate", JSONObject().put("style","artist")) }) { Text(tr("Gerar capa", "Generate cover")) }
                                TextButton({ edit("POST", "artwork/restore", JSONObject()) }) { Text(tr("Restaurar", "Restore")) }
                                TextButton({ prompt = EditPrompt(tr("Remover capa?", "Remove cover?")) { edit("DELETE", "artwork") } }) { Text(tr("Remover", "Remove")) }
                            }
                            HorizontalDivider()
                            OutlinedTextField(username, { username = it }, label = { Text(tr("Nome de usuário", "Username")) }, singleLine = true)
                            TextButton({ edit("POST", "members", JSONObject().put("username", username.trim())) },
                                enabled = !busy && username.isNotBlank() && !list.synced) { Text(tr("Adicionar colaborador", "Add collaborator")) }
                        }
                        list.members.forEach { (id, user) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(user, Modifier.weight(1f))
                                if (owner || id == userId) TextButton({
                                    prompt = EditPrompt(tr("Remover $user?", "Remove $user?")) { edit("DELETE", "members/$id", removed = id == userId) }
                                }) { Text(if (id == userId) tr("Sair da playlist", "Leave playlist") else tr("Remover", "Remove")) }
                            }
                        }
                        if (owner) TextButton({ prompt = EditPrompt(tr("Excluir playlist? Os arquivos serão mantidos.", "Delete playlist? Files will be kept.")) {
                            edit("DELETE", removed = true)
                        } }) { Text(tr("Excluir playlist", "Delete playlist"), color = MaterialTheme.colorScheme.error) }
                    }
                } else if (list.synced) {
                    Text(tr("Playlist sincronizada. Pare a sincronização nos ajustes para editar.", "Synced playlist. Stop syncing in settings to edit tracks."))
                } else if (tab == 1) {
                    if(query.isBlank()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        FilterChip(!recent,{ recent=false },{ Text(tr("Sugestões","Recommended")) })
                        FilterChip(recent,{ recent=true },{ Text(tr("Recentes","Recently played")) })
                    }
                    val choices=if(query.isNotBlank()) results?.map {
                        JSONObject().put("trackName",it.title).put("artistName",it.artist).put("albumName",it.album)
                            .put("libraryTrackId",it.id).put("libraryAlbumId",it.albumId).put("artworkUrl",it.cover)
                    } else if(recent) history else recommendations
                    val existing=remember(rows) { rows.map { it.title.lowercase() to it.artist.lowercase() }.toSet() }
                    fun key(rec:JSONObject)=rec.text("trackName").lowercase() to rec.text("artistName").lowercase()
                    val suggestions=choices.orEmpty().distinctBy(::key).filter { key(it) !in existing && it.text("trackName").isNotBlank() }
                    LazyColumn(Modifier.weight(1f)) {
                        if(suggestions.isEmpty() && error==null) item {
                            if(choices==null && query.trim().length!=1) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else Text(tr("Nenhuma faixa encontrada.","No tracks found."),Modifier.padding(16.dp))
                        }
                        items(suggestions) { rec ->
                            val songKey=key(rec)
                            val album=rec.optLong("libraryAlbumId")
                            val art=if(album>0) albumImage(album) else rec.text("artworkUrl")
                            val trackId=rec.optLong("libraryTrackId")
                            val track=if(album>0 && trackId>0) Track(trackId,album,rec.text("trackName"),rec.text("artistName"),rec.text("albumName")) else null
                            ListItem(modifier=Modifier.queueSwipe(track,!busy),headlineContent={ Text(rec.text("trackName"),maxLines=1) },
                                supportingContent={ Text(rec.text("artistName"),maxLines=1) },
                                leadingContent={ Cover(art,Modifier.size(48.dp)) },
                                trailingContent={ IconButton({ execute {
                                    val response=api.request(url.withId("tracks"),session.token,
                                        JSONObject().put("tracks",JSONArray().put(rec)),session.routeIp)
                                    if(!response.optBoolean("success",true) || response.objects("rejected").isNotEmpty()) throw HttpError(409)
                                    added=added+songKey
                                } },enabled=!busy && songKey !in added) {
                                    if(songKey in added) Icon(Icons.Default.Check,tr("Adicionada","Added"))
                                    else Icon(Icons.Default.AddCircle,tr("Adicionar","Add"))
                                } })
                        }
                    }
                    OutlinedTextField(query,{ query=it; error=null },Modifier.fillMaxWidth().padding(vertical=10.dp),
                        shape=androidx.compose.foundation.shape.CircleShape,singleLine=true,
                        leadingIcon={ Icon(Icons.Default.Search,null) },
                        placeholder={ Text(tr("O que gostaria de adicionar?","What would you like to add?")) })
                } else {
                    if (rows.isEmpty()) Text(tr("Adicione faixas da biblioteca.", "Add tracks from your library."))
                    if (selected.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selected.size.toString(), Modifier.weight(1f))
                        val body = JSONObject().put("jobIds", JSONArray(selected.toList()))
                        TextButton({ execute { targets = api.lists(session).filter { !it.flow && !it.synced && it.id != list.id } } }) { Text(tr("Mover", "Move")) }
                        TextButton({ prompt = EditPrompt(tr("Remover da playlist?", "Remove from playlist?")) {
                            if (selected.size == 1) edit("DELETE", "tracks/" + selected.first())
                            else edit("POST", "track-removals", body)
                        } }) { Text(tr("Remover", "Remove")) }
                    }
                    fun reorder(from:Int,to:Int) = execute {
                        val updated = edited.toMutableList()
                        updated.add(to,updated.removeAt(from))
                        val data = JSONObject().put("jobIds",JSONArray(updated.map { it.id }))
                        val result = api.request(url.withId("track-order"),session.token,data,session.routeIp,verb="PUT")
                        if (!result.optBoolean("success",true)) throw HttpError(409)
                        edited = updated
                    }
                    DragRows(edited,!busy,::reorder) { index ->
                            val row = edited[index]
                            val id = row.id
                            val checked = id in selected
                            fun move(to: Int) = reorder(index,to)
                            val track = if (row.ready) byJob[id] else null
                            Row(Modifier.queueSwipe(track,!busy),verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, { selected = if (it) selected + id else selected - id }, enabled = !busy && id.isNotBlank())
                                Column(Modifier.weight(1f)) {
                                    ItemTitle(row.title, row.artist)
                                    if (!row.ready) TextButton({
                                        edit("POST", "tracks/$id/research", JSONObject())
                                    }) { Text(tr("Buscar novamente", "Search again")) }
                                }
                                IconButton({ move(index - 1) }, enabled = !busy && index > 0) { Icon(Icons.Default.KeyboardArrowUp, tr("Subir", "Move up")) }
                                IconButton({ move(index + 1) }, enabled = !busy && index < rows.lastIndex) { Icon(Icons.Default.KeyboardArrowDown, tr("Descer", "Move down")) }
                            }
                    }
                }
            }
        }
        targets?.let { options ->
            AlertDialog({ targets = null }, title = { Text(tr("Mover para", "Move to")) }, text = {
                LazyColumn {
                    if (options.isEmpty()) item { Text(tr("Nenhuma outra playlist disponível.", "No other playlists available.")) }
                    items(options) { target ->
                        TextButton({
                            targets = null
                            prompt = EditPrompt(tr("Mover para ${target.name}?", "Move to ${target.name}?")) {
                                edit("POST", "track-moves", JSONObject().put("jobIds", JSONArray(selected.toList()))
                                    .put("target", JSONObject().put("playlistId", target.id)))
                            }
                        }) { Text(target.name) }
                    }
                }
            }, confirmButton = { TextButton({ targets = null }) { Text(tr("Voltar", "Back")) } })
        }
    }
}
