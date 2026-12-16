package dev.aurral.android

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract as Docs
import android.provider.MediaStore
import java.io.File
import java.io.IOException

internal fun Track.folderName() = album.map {
    if(it in "/\\:*?\"<>|" || it.isISOControl()) '_' else it
}.joinToString("").take(60).trim(' ','.').ifBlank { "Singles" }

internal data class Child(val uri:Uri,val name:String,val directory:Boolean,val size:Long)

private fun ContentResolver.children(tree:Uri,id:String):List<Child> {
    val path=Docs.buildChildDocumentsUriUsingTree(tree,id)
    val names=arrayOf(Docs.Document.COLUMN_DOCUMENT_ID,Docs.Document.COLUMN_DISPLAY_NAME,
        Docs.Document.COLUMN_MIME_TYPE,Docs.Document.COLUMN_SIZE)
    return query(path,names,null,null,null)?.use { cursor ->
        buildList {
            while(cursor.moveToNext()) add(Child(Docs.buildDocumentUriUsingTree(tree,cursor.getString(0)),
                cursor.getString(1).orEmpty(),cursor.getString(2)==Docs.Document.MIME_TYPE_DIR,cursor.getLong(3)))
        }
    } ?: throw IOException()
}

@Synchronized
internal fun albumFolder(resolver:ContentResolver,tree:Uri,name:String):Uri {
    val id=Docs.getTreeDocumentId(tree)
    return resolver.children(tree,id).firstOrNull { it.directory && it.name==name }?.uri
        ?: Docs.createDocument(resolver,Docs.buildDocumentUriUsingTree(tree,id),Docs.Document.MIME_TYPE_DIR,name)
        ?: throw IOException()
}

internal fun ContentResolver.inventory(tree:Uri?):List<Child> = buildList {
    if(tree!=null) {
        val folders=ArrayDeque<String>()
        val visited=mutableSetOf<String>()
        folders.add(Docs.getTreeDocumentId(tree))
        while(folders.isNotEmpty()) {
            val id=folders.removeFirst()
            if(!visited.add(id)) continue
            for(child in children(tree,id)) {
                if(child.directory) folders.add(Docs.getDocumentId(child.uri)) else add(child)
            }
        }
    } else {
        val base=if(Build.VERSION.SDK_INT>=29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val path=if(Build.VERSION.SDK_INT>=29) "relative_path LIKE 'Download/Aurral/%'" else "_data LIKE '%/Download/Aurral/%'"
        query(base,arrayOf("_id","_display_name","_size"),path,null,null)?.use {
            while(it.moveToNext()) add(Child(ContentUris.withAppendedId(base,it.getLong(0)),it.getString(1).orEmpty(),false,it.getLong(2)))
        }
    }
}

// A moved SAF document can acquire a new URI. Walk each affected tree only once.
internal fun ContentResolver.relink(missing:List<File>):Boolean {
    var changed=false
    missing.groupBy { pointer ->
        val uri=pointer.mediaUri()
        if(Docs.isTreeUri(uri)) Docs.buildTreeDocumentUri(uri.authority!!,Docs.getTreeDocumentId(uri)) else null
    }.forEach { (tree,files) ->
        val candidates=runCatching { inventory(tree) }.getOrNull() ?: return@forEach
        for(pointer in files) {
            val dir=pointer.parentFile!!
            val bytes=File(dir,"bytes").takeIf { it.exists() }?.readText()?.toLongOrNull() ?: continue
            val data=org.json.JSONObject(File(dir,"song").readText())
            val key=data.text("job").takeIf { it.isNotBlank() }?.let { "job:$it" } ?: data.text("id")
            val external=File(dir,"linked")
            val fingerprint=if(external.exists()) external.readText() else "("+digest(key).take(8)+")"
            val match=candidates.singleOrNull { it.size==bytes && (if(external.exists()) it.name==fingerprint else it.name.contains(fingerprint)) } ?: continue
            val temp=File.createTempFile("link",".tmp",dir)
            temp.writeText(match.uri.toString())
            if(temp.renameTo(pointer)) changed=true
        }
    }
    return changed
}
