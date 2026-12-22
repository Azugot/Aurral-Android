package dev.aurral.android

import androidx.media3.common.Player
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Aurral::class)
class PlaybackStartTest {
    @Test fun streamWithoutMixing() = play(offline = false, mixing = false)
    @Test fun streamWithMixing() = play(offline = false, mixing = true)
    @Test fun downloadWithoutMixing() = play(offline = true, mixing = false)
    @Test fun downloadWithMixing() = play(offline = true, mixing = true)

    // One second of stereo PCM that goes through the production Media3 sink.
    private fun wave() = Buffer().apply {
        writeUtf8("RIFF").writeIntLe(36 + 192000).writeUtf8("WAVEfmt ")
        writeIntLe(16).writeShortLe(1).writeShortLe(2).writeIntLe(48000)
        writeIntLe(192000).writeShortLe(4).writeShortLe(16).writeUtf8("data").writeIntLe(192000)
        repeat(48000) { writeShortLe(if (it % 100 < 50) 4000 else -4000).writeShortLe(0) }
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
                file.writeBytes(wave().readByteArray())
                app.downloaded.value = mapOf(track.stream(session.url).toString() to file)
            } else {
                server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(wave()))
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
