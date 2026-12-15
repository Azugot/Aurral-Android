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
internal fun PlaylistEditor(session: Session, list: MusicList?, rows: List<PlaylistEntry>, section: EditSection, close: () -> Unit,
    done: (MusicList?, Boolean) -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val api = app.api
    val scope = rememberCoroutineScope()
    val base = session.url.resolve("api/playlists/static-playlists")!!
    val url = list?.let { base.withId(it.id) } ?: base
    var name by remember { mutableStateOf(list?.name.orEmpty()) }
    var tab by remember { mutableIntStateOf(if (section == EditSection.TRACKS) 0 else 2) }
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
    val dismiss = { if (!busy) close() }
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
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(dismiss) { Icon(Icons.Default.Close, tr("Fechar", "Close")) }
                    Text(list?.name ?: tr("Nova playlist", "New playlist"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (list != null) SectionTabs(listOf(tr("Faixas", "Tracks"), tr("Adicionar", "Add"), tr("Ajustes", "Settings")), tab) { tab = it }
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
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(tr("Pesquisar na biblioteca", "Search library")) })
                    if (query.isBlank()) TextButton({ execute {
                        val recs = url.withId("recommendations").newBuilder().addQueryParameter("refresh","1").build()
                        recommendations = api.request(recs, session.token, routeIp = session.routeIp).objects("tracks")
                    } }) { Text(tr("Sugestões do Aurral", "Aurral suggestions")) }
                    if (results?.isEmpty() == true || (query.isBlank() && recommendations?.isEmpty() == true)) Text(tr("Nenhuma faixa encontrada.", "No tracks found."))
                    LazyColumn {
                        if (query.isBlank()) items(recommendations.orEmpty()) { rec ->
                            ListItem(headlineContent = { Text(rec.text("trackName")) },
                                supportingContent = { Text(rec.text("artistName")) },
                                trailingContent = { IconButton({
                                    prompt = EditPrompt(tr("Adicionar à playlist", "Add to playlist")) {
                                        edit("POST", "tracks", JSONObject().put("tracks", JSONArray().put(rec)))
                                    }
                                }, enabled = !busy) { Icon(Icons.Default.Add, tr("Adicionar", "Add")) } })
                        }
                        items(results.orEmpty()) { track ->
                            ListItem(headlineContent = { Text(track.title) }, supportingContent = { Text(track.artist) },
                                trailingContent = { IconButton({ execute {
                                    api.addTrack(session, track, list)
                                    delay(600)
                                    done(list, false)
                                } }, enabled = !busy) { Icon(Icons.Default.Add, tr("Adicionar", "Add")) } })
                        }
                    }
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
                    LazyColumn {
                        itemsIndexed(rows) { index, row ->
                            val id = row.id
                            val checked = id in selected
                            fun move(to: Int) {
                                val order = rows.map { it.id }.toMutableList()
                                order.add(to, order.removeAt(index))
                                edit("PUT", "track-order", JSONObject().put("jobIds", JSONArray(order)))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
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
        prompt?.let { action ->
            AlertDialog({ prompt = null }, title = { Text(action.label) },
                confirmButton = { Button({ prompt = null; action.run() }) { Text(tr("Confirmar", "Confirm")) } },
                dismissButton = { TextButton({ prompt = null }) { Text(tr("Cancelar", "Cancel")) } })
        }
    }
}
