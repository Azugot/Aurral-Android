package dev.aurral.android

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*

internal fun File.mediaUri(): Uri = if (name == "shared") Uri.parse(readText()) else Uri.fromFile(this)

internal class SharedMusic(private val context: Context) {
    private val resolver = context.contentResolver
    private val tree get() = context.getSharedPreferences("storage",0).getString("tree",null)?.let(Uri::parse)
    private fun remove(uri: Uri) {
        if (DocumentsContract.isTreeUri(uri)) check(DocumentsContract.deleteDocument(resolver,uri))
        else resolver.delete(uri,null,null)
    }

    suspend fun move(dir:File,song:Track,organizeOnly:Boolean=false): Boolean {
        val pointer=File(dir,"shared")
        val source=File(dir,"audio")
        if (!pointer.exists()) {
            if (source.exists()) publish(dir,song,source)
            return pointer.exists()
        }
        val old=pointer.mediaUri()
        val target=if(!organizeOnly) tree else if(DocumentsContract.isTreeUri(old))
            DocumentsContract.buildTreeDocumentUri(old.authority!!,DocumentsContract.getTreeDocumentId(old)) else null
        val organized=File(dir,"organized").exists()
        if (organized && target==null && old.authority==MediaStore.AUTHORITY) return false
        if (organized && target!=null && DocumentsContract.isTreeUri(old) && old.authority==target.authority &&
            DocumentsContract.getTreeDocumentId(old)==DocumentsContract.getTreeDocumentId(target)) return false
        val tmp=File.createTempFile("move",".audio",context.cacheDir)
        try {
            resolver.openInputStream(old)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: throw IOException()
            check(tmp.length()==File(dir,"bytes").readText().toLong())
            publish(dir,song,tmp,target)
            check(pointer.mediaUri()!=old)
            return true
        } finally { tmp.delete() }
    }

    fun repair(folder:File):Boolean {
        val missing=folder.listFiles().orEmpty().filterNot { it.name.startsWith(".") }
            .map { File(it,"shared") }.filter { it.isFile && !exists(it) }
        return missing.isNotEmpty() && resolver.relink(missing)
    }

    fun exists(pointer: File) = runCatching {
        resolver.openFileDescriptor(pointer.mediaUri(), "r")?.use { it.statSize > 0 } == true
    }.getOrDefault(false)

    fun delete(pointer: File) {
        if (pointer.isFile) remove(pointer.mediaUri())
    }

    @Suppress("DEPRECATION")
    suspend fun publish(dir: File, song: Track, source: File, target:Uri?=tree) {
        val head = ByteArray(16)
        source.inputStream().use { it.read(head) }
        val magic = String(head, Charsets.ISO_8859_1)
        val (ext,mime) = when {
            magic.startsWith("fLaC") -> "flac" to "audio/flac"
            magic.startsWith("OggS") -> "ogg" to "audio/ogg"
            magic.startsWith("RIFF") -> "wav" to "audio/wav"
            magic.startsWith("ftyp",4) -> "m4a" to "audio/mp4"
            magic.startsWith("ID3") -> "mp3" to "audio/mpeg"
            head[0].toInt() == -1 && head[1].toInt() and 246 == 240 -> "aac" to "audio/aac"
            head[0].toInt() == -1 -> "mp3" to "audio/mpeg"
            magic.startsWith("\u001aE") -> "webm" to "audio/webm"
            magic.startsWith("FORM") -> "aiff" to "audio/x-aiff"
            magic.startsWith("MAC ") -> "ape" to "audio/ape"
            magic.startsWith("wvpk") -> "wv" to "audio/x-wavpack"
            magic.startsWith("0&") -> "wma" to "audio/x-ms-wma"
            else -> return
        }
        val name = (song.artist + " - " + song.title).map { if (it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it }
            .joinToString("").take(65).trim('.',' ') + " (" + digest(song.key).take(8) + ").$ext"
        val row = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME,name)
            put(MediaStore.Audio.Media.MIME_TYPE,mime)
            if (Build.VERSION.SDK_INT < 29) {
            put(MediaStore.Audio.Media.TITLE,song.title)
            put(MediaStore.Audio.Media.ARTIST,song.artist)
            put(MediaStore.Audio.Media.ALBUM,song.album)
            put(MediaStore.Audio.Media.IS_MUSIC,1)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH,"Download/Aurral/${song.folderName()}/")
                put(MediaStore.Audio.Media.IS_PENDING,1)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"Aurral/${song.folderName()}")
                folder.mkdirs()
                val path = File(folder,name)
                put(MediaStore.Audio.Media.DATA,if (path.exists()) File(folder,"${System.nanoTime()}-$name").path else path.path)
            }
        }
        val uri = if (target!=null) {
            val root=albumFolder(resolver,target,song.folderName())
            DocumentsContract.createDocument(resolver,root,mime,name) ?: throw IOException()
        } else {
            val collection = if (Build.VERSION.SDK_INT>=29) MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            resolver.insert(collection,row) ?: throw IOException()
        }
        val pointer = File(dir,"shared")
        val previous = if (pointer.exists()) pointer.mediaUri() else null
        try {
            resolver.openOutputStream(uri,"w")?.use { out ->
                source.inputStream().use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf,0,n)
                    }
                }
            } ?: throw IOException()
            check(resolver.openFileDescriptor(uri,"r")?.use { it.statSize } == source.length())
            if (target==null && Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING,0)
            },null,null) == 1)
            val tmp = File(dir,"pending")
            tmp.writeText(uri.toString())
            check(tmp.renameTo(pointer))
        } catch (e: Exception) {
            runCatching { remove(uri) }
            throw e
        }
        File(dir,"organized").createNewFile()
        source.delete()
        val linked=File(dir,"linked")
        if (linked.exists()) linked.delete()
        else if (previous != null && previous!=uri) runCatching { remove(previous) }
    }

    suspend fun compress(pointer: File, song: Track, rate: Int, skip: (Skip)->Unit): Long {
        val temp = File.createTempFile("compact", ".audio",context.cacheDir)
        try {
            resolver.openInputStream(pointer.mediaUri())?.use { input -> temp.outputStream().use { input.copyTo(it) } } ?: throw IOException()
            val delta = compactAudio(temp,rate,song,{(context as? Aurral)?.api?.assets?.tagCover(song)},skip)
            if (delta > 0) publish(pointer.parentFile!!,song,temp)
            return delta
        } finally { temp.delete() }
    }
}
