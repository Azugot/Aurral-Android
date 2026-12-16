package dev.aurral.android

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun DownloadFolder(enabled:Boolean, scan:(Uri?)->Unit, move:()->Unit) {
    val context=LocalContext.current
    val prefs=remember { context.getSharedPreferences("storage",0) }
    var folder by remember { mutableStateOf(prefs.getString("tree",null)?.let(Uri::parse)) }
    var failure by remember { mutableStateOf(false) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri!=null) try {
            context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            prefs.edit().putString("tree",uri.toString()).apply()
            folder=uri
            failure=false
        } catch (_: SecurityException) { failure=true }
    }
    val importPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if(uri!=null) try {
            context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            scan(uri)
        } catch (_:SecurityException) { failure=true }
    }
    Text(tr("Pasta de downloads","Download folder"),fontWeight=FontWeight.Bold)
    Text(folder?.let { DocumentsContract.getTreeDocumentId(it).replace("primary:",tr("Armazenamento interno / ","Internal storage / ")) }
        ?: "Download/Aurral",color=MaterialTheme.colorScheme.primary)
    if (failure) Text(tr("Selecione uma pasta com permissão de escrita.","Choose a writable folder."),color=MaterialTheme.colorScheme.error)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        OutlinedButton({picker.launch(folder)},enabled=enabled) { Text(tr("Escolher pasta","Choose folder")) }
        if(folder!=null) TextButton({ prefs.edit().remove("tree").apply(); folder=null },enabled=enabled) {
            Text(tr("Padrão","Default"))
        }
    }
    Text(tr("A escolha vale para novos downloads. Para mover os arquivos já baixados, use o botão abaixo.",
        "New downloads use this folder. Move existing files here with the button below."),style=MaterialTheme.typography.bodySmall)
    TextButton(move,enabled=enabled) { Text(tr("Mover downloads atuais","Move existing downloads")) }
    Text(tr("Reconhecer músicas existentes","Recognize existing music"),fontWeight=FontWeight.Bold)
    Text(tr("Compara os arquivos das subpastas com a biblioteca do servidor. Remover o vínculo preserva o original. Para arquivos de outros apps, selecione a pasta no Android.",
        "Matches subfolders against the server library. Unlinking preserves the original. For files from other apps, select the folder in Android."),style=MaterialTheme.typography.bodySmall)
    OutlinedButton({ scan(folder) },enabled=enabled) { Text(tr("Examinar pasta atual","Scan current folder")) }
    TextButton({ importPicker.launch(folder) },enabled=enabled) { Text(tr("Examinar outra pasta","Scan another folder")) }
    HorizontalDivider()
}
