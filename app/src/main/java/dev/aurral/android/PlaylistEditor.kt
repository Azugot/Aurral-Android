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
internal fun PlaylistEditor(session: Session, list: MusicList?, close: () -> Unit,
    done: (MusicList?, Boolean) -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val api = app.api
    val scope = rememberCoroutineScope()
    val base = session.url.resolve("api/playlists/static-playlists")!!
    val url = list?.let { base.withId(it.id) } ?: base
    var name by remember { mutableStateOf(list?.name.orEmpty()) }
    var tab by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<EditPrompt?>(null) }
    var jobs by remember { mutableStateOf<List<JSONObject>?>(null) }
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
        try { jobs = api.playlistJobs(session, list) }
        catch (e: CancellationException) { throw e }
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
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(dismiss) { Icon(Icons.Default.Close, "Fechar") }
                    Text(list?.name ?: "Nova playlist", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (list != null) SectionTabs(listOf("Faixas", "Adicionar", "Ajustes"), tab) { tab = it }
                if (list == null || tab == 2) Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (owner) {
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Nome da playlist") })
                        Button({
                            val body = JSONObject().put("name", name.trim())
                            if (list == null) edit("POST", data = body.put("tracks", JSONArray()).put("downloadMissing", false))
                            else edit("PUT", data = body)
                        }, enabled = !busy && name.isNotBlank() && name.trim() != list?.name) {
                            Text(if (list == null) "Criar playlist" else "Renomear")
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
                            setting("Histórico de reprodução", "record-history", list.history)
                            setting("Mostrar disponibilidade", "track-availability", list.availability)
                            if (list.synced) {
                                TextButton({ edit("POST", "sync", JSONObject()) }) { Text("Sincronizar agora") }
                                Row {
                                    for (hours in listOf(6,12,24)) TextButton({
                                        edit("PUT", data = JSONObject().put("importSource", JSONObject()
                                            .put("syncIntervalHours", hours).put("syncEnabled", true)))
                                    }) { Text("$hours h") }
                                }
                                TextButton({ prompt = EditPrompt("Parar sincronização?") {
                                    edit("PUT", data = JSONObject().put("importSource", JSONObject.NULL))
                                } }) { Text("Parar sincronização") }
                            }
                            HorizontalDivider()
                            Text("Capa da playlist", style = MaterialTheme.typography.titleMedium)
                            TextButton({ upload.launch("image/*") }, enabled = !busy) { Text("Escolher imagem · 8 MB") }
                            Row {
                                TextButton({ edit("POST", "artwork/generate", JSONObject().put("style","artist")) }) { Text("Gerar capa") }
                                TextButton({ edit("POST", "artwork/restore", JSONObject()) }) { Text("Restaurar") }
                                TextButton({ prompt = EditPrompt("Remover capa?") { edit("DELETE", "artwork") } }) { Text("Remover") }
                            }
                            HorizontalDivider()
                            OutlinedTextField(username, { username = it }, label = { Text("Nome de usuário") }, singleLine = true)
                            TextButton({ edit("POST", "members", JSONObject().put("username", username.trim())) },
                                enabled = !busy && username.isNotBlank() && !list.synced) { Text("Adicionar colaborador") }
                        }
                        list.members.forEach { (id, user) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(user, Modifier.weight(1f))
                                if (owner || id == userId) TextButton({
                                    prompt = EditPrompt("Remover $user?") { edit("DELETE", "members/$id", removed = id == userId) }
                                }) { Text(if (id == userId) "Sair da playlist" else "Remover") }
                            }
                        }
                        if (owner) TextButton({ prompt = EditPrompt("Excluir playlist? Os arquivos serão mantidos.") {
                            edit("DELETE", removed = true)
                        } }) { Text("Excluir playlist", color = MaterialTheme.colorScheme.error) }
                    }
                } else if (list.synced) {
                    Text("Playlist sincronizada. Pare a sincronização nos ajustes para editar.")
                } else if (tab == 1) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Pesquisar na biblioteca") })
                    if (query.isBlank()) TextButton({ execute {
                        val recs = url.withId("recommendations").newBuilder().addQueryParameter("refresh","1").build()
                        recommendations = api.request(recs, session.token, routeIp = session.routeIp).objects("tracks")
                    } }) { Text("Sugestões do Aurral") }
                    if (results?.isEmpty() == true || (query.isBlank() && recommendations?.isEmpty() == true)) Text("Nenhuma faixa encontrada.")
                    LazyColumn {
                        if (query.isBlank()) items(recommendations.orEmpty()) { rec ->
                            ListItem(headlineContent = { Text(rec.text("trackName")) },
                                supportingContent = { Text(rec.text("artistName")) },
                                trailingContent = { IconButton({
                                    prompt = EditPrompt("Adicionar à playlist") {
                                        edit("POST", "tracks", JSONObject().put("tracks", JSONArray().put(rec)))
                                    }
                                }, enabled = !busy) { Icon(Icons.Default.Add, "Adicionar") } })
                        }
                        items(results.orEmpty()) { track ->
                            ListItem(headlineContent = { Text(track.title) }, supportingContent = { Text(track.artist) },
                                trailingContent = { IconButton({ execute {
                                    api.addTrack(session, track, list)
                                    delay(600)
                                    done(list, false)
                                } }, enabled = !busy) { Icon(Icons.Default.Add, "Adicionar") } })
                        }
                    }
                } else {
                    val rows = jobs.orEmpty()
                    if (jobs == null && error == null) LinearProgressIndicator()
                    if (jobs?.isEmpty() == true) Text("Adicione faixas da biblioteca.")
                    if (selected.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selected.size.toString(), Modifier.weight(1f))
                        val body = JSONObject().put("jobIds", JSONArray(selected.toList()))
                        TextButton({ execute { targets = api.lists(session).filter { !it.flow && !it.synced && it.id != list.id } } }) { Text("Mover") }
                        TextButton({ prompt = EditPrompt("Remover da playlist?") {
                            if (selected.size == 1) edit("DELETE", "tracks/" + selected.first())
                            else edit("POST", "track-removals", body)
                        } }) { Text("Remover") }
                    }
                    LazyColumn {
                        itemsIndexed(rows) { index, row ->
                            val id = row.text("id")
                            val checked = id in selected
                            fun move(to: Int) {
                                val order = rows.map { it.getString("id") }.toMutableList()
                                order.add(to, order.removeAt(index))
                                edit("PUT", "track-order", JSONObject().put("jobIds", JSONArray(order)))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, { selected = if (it) selected + id else selected - id }, enabled = !busy && id.isNotBlank())
                                Column(Modifier.weight(1f)) {
                                    ItemTitle(row.text("trackName").ifBlank { row.text("title") },
                                        row.text("artistName").ifBlank { row.text("artist") })
                                    if (row.text("status") != "done") TextButton({
                                        edit("POST", "tracks/$id/research", JSONObject())
                                    }) { Text("Buscar novamente") }
                                }
                                IconButton({ move(index - 1) }, enabled = !busy && index > 0) { Icon(Icons.Default.KeyboardArrowUp, "Subir") }
                                IconButton({ move(index + 1) }, enabled = !busy && index < rows.lastIndex) { Icon(Icons.Default.KeyboardArrowDown, "Descer") }
                            }
                        }
                    }
                }
            }
        }
        targets?.let { options ->
            AlertDialog({ targets = null }, title = { Text("Mover para") }, text = {
                LazyColumn {
                    if (options.isEmpty()) item { Text("Nenhuma outra playlist disponível.") }
                    items(options) { target ->
                        TextButton({
                            targets = null
                            prompt = EditPrompt("Mover para ${target.name}?") {
                                edit("POST", "track-moves", JSONObject().put("jobIds", JSONArray(selected.toList()))
                                    .put("target", JSONObject().put("playlistId", target.id)))
                            }
                        }) { Text(target.name) }
                    }
                }
            }, confirmButton = { TextButton({ targets = null }) { Text("Voltar") } })
        }
        prompt?.let { action ->
            AlertDialog({ prompt = null }, title = { Text(action.label) },
                confirmButton = { Button({ prompt = null; action.run() }) { Text("Confirmar") } },
                dismissButton = { TextButton({ prompt = null }) { Text("Cancelar") } })
        }
    }
}
