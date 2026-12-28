package dev.aurral.android

import androidx.media3.common.Player
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList

// One second of stereo PCM that goes through the production Media3 sink.
internal fun testWave() = Buffer().apply {
    writeUtf8("RIFF").writeIntLe(36 + 192000).writeUtf8("WAVEfmt ")
    writeIntLe(16).writeShortLe(1).writeShortLe(2).writeIntLe(48000)
    writeIntLe(192000).writeShortLe(4).writeShortLe(16).writeUtf8("data").writeIntLe(192000)
    repeat(48000) { writeShortLe(if (it % 100 < 50) 4000 else -4000).writeShortLe(0) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Aurral::class)
class PlaybackStartTest {
    @Test fun streamWithoutMixing() = play(offline = false, mixing = false)
    @Test fun streamWithMixing() = play(offline = false, mixing = true)
    @Test fun downloadWithoutMixing() = play(offline = true, mixing = false)
    @Test fun downloadWithMixing() = play(offline = true, mixing = true)

    @Test fun seekInChunkedMp3WithoutLengthOrIndex() {
        // MPEG-1 Layer III, 128 kbps / 44.1 kHz. No Xing header or HTTP content length.
        val body = Buffer()
        val payload = ByteArray(413)
        repeat(9500) { body.writeInt(0xfffb9000.toInt()).write(payload) }
        seekInStream("audio/mpeg","audio/mpeg","OMX.google.mp3.decoder",body)
    }

    @Test fun seekInChunkedAdtsWithoutLengthOrIndex() {
        // One silent stereo AAC-LC frame with its ADTS header.
        val frame = "fff1508001bffc211004608c1c".decodeHex()
        val body = Buffer()
        repeat(10680) { body.write(frame) }
        seekInStream("audio/aac","audio/mp4a-latm","OMX.google.aac.decoder",body)
    }

    private fun seekInStream(contentType: String, mime: String, decoder: String, body: Buffer) {
        val format = android.media.MediaFormat.createAudioFormat(mime,44100,2)
        val capability = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format).build()
        ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName(decoder)
            .setIsSoftwareOnly(true).setCapabilities(capability).build())
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { server ->
            val session = Session(server.url("/"), "tester", "token")
            app.session = session
            val track = Track(8,2,"Song","Artist",durationMs=248000L)
            repeat(4) {
                server.enqueue(MockResponse().setHeader("Content-Type",contentType)
                    .setChunkedBody(body.clone(),16384))
            }
            val audio = app.audioPlayer()
            fun awaitReady() {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                while (System.nanoTime() < deadline && audio.playerError == null &&
                    audio.playbackState != Player.STATE_READY) {
                    ShadowLooper.idleMainLooper(20,TimeUnit.MILLISECONDS)
                    Thread.sleep(5)
                }
                audio.playerError?.let { throw it }
                assertEquals(Player.STATE_READY,audio.playbackState)
            }
            try {
                audio.setMediaItem(track.media(session.url))
                audio.prepare()
                awaitReady()
                // Media3 can finish indexing before READY and report the frame duration instead of the rounded tag.
                assertEquals(248000.0,audio.trackDuration().toDouble(),50.0)
                assertTrue("The player disabled seeking",audio.isCurrentMediaItemSeekable)
                for (target in listOf(124000L,15000L)) {
                    audio.seekTo(target)
                    awaitReady()
                    assertEquals(target,audio.currentPosition)
                    assertTrue(audio.bufferedPosition >= target)
                    assertFalse(audio.playWhenReady)
                }
            } finally {
                audio.release()
                app.session = null
            }
        }
    }

    @Test fun radioFallbackPlaysSavedAudioAndUsesServerAgainOnRefill() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { server ->
            val owner = Session(server.url("/"),"radio","token")
            app.session = owner
            app.api.blocked = false
            val files = Offline(app.noBackupFilesDir,owner)
            val seed = Track(1,2,"First","Band")
            val song = Track(2,2,"Second","Band")
            val audio = app.audioPlayer()
            try {
                server.enqueue(MockResponse().setHeader("Content-Type","audio/wav").setBody(testWave()))
                server.enqueue(MockResponse().setResponseCode(503))
                val batch = kotlinx.coroutines.runBlocking {
                    files.download(app.api,owner,song)
                    app.recommend(owner,seed,seed,listOf(seed))
                }
                assertTrue(batch.local)
                assertFalse(batch.seedAvailable)
                assertEquals(song.key,batch.tracks.single().key)
                server.enqueue(MockResponse().setBody("""{"tracks":[{"libraryTrackId":3,"libraryAlbumId":2,"title":"Third","artist":"Band"}]}"""))
                audio.setMediaItem(batch.item(owner,batch.tracks.single(),true))
                audio.prepare()
                val deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(10)
                while (audio.playbackState != Player.STATE_READY && audio.playerError == null && System.nanoTime()<deadline) {
                    ShadowLooper.idleMainLooper(20,TimeUnit.MILLISECONDS)
                    Thread.sleep(5)
                }
                assertEquals(Player.STATE_READY,audio.playbackState)
                assertEquals(2,server.requestCount)
                val refill = kotlinx.coroutines.runBlocking { app.recommend(owner,seed,song,listOf(seed,song)) }
                assertFalse(refill.local)
                assertEquals("Third",refill.tracks.single().title)
            } finally {
                audio.release()
                files.clear()
                app.session=null
            }
        }
    }

    private fun play(offline: Boolean, mixing: Boolean) {
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { server ->
            val session = Session(server.url("/"), "tester", "token")
            val track = Track(8, 2, "Song", "Artist")
            val file = File(app.cacheDir, "test-start.wav")
            app.session = session
            app.api.blocked = offline
            app.mixing.enable(mixing)
            if (offline) {
                file.writeBytes(testWave().readByteArray())
                app.downloaded.value = mapOf(track.stream(session.url).toString() to file)
            } else {
                server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(testWave()))
            }

            val output = AtomicBoolean()
            val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ ->
                if (bytes.any { it.toInt() != 0 }) output.set(true)
            }
            val processor = MixProcessor()
            val audio = app.audioPlayer(processor)
            val mixer = Mixer(app, audio, processor)
            ShadowAudioTrack.addAudioDataListener(listener)
            try {
                audio.setMediaItem(track.media(session.url))
                audio.prepare()
                audio.play()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                while (System.nanoTime() < deadline && audio.playerError == null &&
                    audio.playbackState != Player.STATE_ENDED) {
                    ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
                    Thread.sleep(5)
                }
                audio.playerError?.let { throw it }
                assertTrue("No audio reached AudioTrack", output.get())
                assertEquals(Player.STATE_ENDED, audio.playbackState)
                assertEquals(offline, server.requestCount == 0)
            } finally {
                ShadowAudioTrack.removeAudioDataListener(listener)
                mixer.close()
                audio.release()
                app.api.blocked = false
                app.session = null
                file.delete()
            }
        }
    }
}
