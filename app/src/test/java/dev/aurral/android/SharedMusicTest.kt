package dev.aurral.android

import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SharedMusicTest {
    @Test fun publishesThenReadsAndDeletesThroughMediaStore() = runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val dir=java.nio.file.Files.createTempDirectory("publish").toFile()
        val publicFile=File(dir,"outside.mp3")
        val provider=object:ContentProvider() {
            override fun onCreate()=true
            override fun insert(uri:Uri,values:ContentValues?):Uri {
                assertEquals("Download/Aurral/Singles/",values?.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
                assertEquals("audio/mpeg",values?.getAsString(MediaStore.MediaColumns.MIME_TYPE))
                return ContentUris.withAppendedId(uri,22)
            }
            override fun openFile(uri:Uri,mode:String)=ParcelFileDescriptor.open(publicFile,ParcelFileDescriptor.parseMode(mode))
            override fun delete(uri:Uri,where:String?,args:Array<out String>?)=if(publicFile.delete()) 1 else 0
            override fun update(uri:Uri,values:ContentValues?,where:String?,args:Array<out String>?)=1
            override fun query(uri:Uri,projection:Array<out String>?,selection:String?,args:Array<out String>?,sort:String?):Cursor?=null
            override fun getType(uri:Uri)="audio/mpeg"
        }
        provider.attachInfo(app,android.content.pm.ProviderInfo().apply { authority="media" })
        ShadowContentResolver.registerProviderInternal("media",provider)
        try {
            val source=File(dir,"audio").apply { writeText("ID3 sample") }
            val music=SharedMusic(app)
            music.publish(dir,Track(1,2,"Rain","Sol"),source)
            val pointer=File(dir,"shared")
            assertTrue(music.exists(pointer))
            assertEquals("ID3 sample",publicFile.readText())
            assertFalse(source.exists())
            music.delete(pointer)
            assertFalse(publicFile.exists())
        } finally { dir.deleteRecursively() }
    }
}
