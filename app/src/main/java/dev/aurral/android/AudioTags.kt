package dev.aurral.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever as Tags
import java.io.ByteArrayOutputStream
import java.io.File

internal fun copyTags(original:File, output:File, song:Track, fallback:()->ByteArray?) {
    val fields=mutableMapOf("©nam" to song.title,"©ART" to song.artist,"©alb" to song.album)
    val reader=Tags()
    val embedded=try {
        reader.setDataSource(original.absolutePath)
        mapOf("©nam" to Tags.METADATA_KEY_TITLE,"©ART" to Tags.METADATA_KEY_ARTIST,
            "©alb" to Tags.METADATA_KEY_ALBUM,"aART" to Tags.METADATA_KEY_ALBUMARTIST,
            "©gen" to Tags.METADATA_KEY_GENRE,"©day" to Tags.METADATA_KEY_YEAR,
            "©wrt" to Tags.METADATA_KEY_COMPOSER,"trkn" to Tags.METADATA_KEY_CD_TRACK_NUMBER,
            "disk" to Tags.METADATA_KEY_DISC_NUMBER).forEach { (key,code) ->
            reader.extractMetadata(code)?.takeIf { it.isNotBlank() }?.let { fields[key]=it }
        }
        reader.embeddedPicture
    } catch (_:RuntimeException) { null } finally { reader.release() }
    val picture=(embedded ?: fallback())?.let { bytes ->
        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        if(options.outMimeType in listOf("image/png","image/jpeg") && bytes.size<512000) bytes
        else {
            options.inJustDecodeBounds=false
            while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize.coerceAtLeast(1)>900)
                options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)?.let { bitmap ->
                val out=ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG,87,out)
                bitmap.recycle()
                out.toByteArray()
            }
        }
    }
    M4aTags.write(output,fields,picture)
}
