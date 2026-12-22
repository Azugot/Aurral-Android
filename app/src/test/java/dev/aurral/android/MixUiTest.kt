package dev.aurral.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import okhttp3.mockwebserver.MockWebServer
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Aurral::class, qualifiers = "w390dp-h840dp")
class MixUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun localSwitchPersistsWithoutClearingPairOverrides() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val saved = Transition(7).encode()
        app.mixPrefs.edit().putString("pair",saved).apply()
        assertFalse(app.mixing.enabled)
        ui.setContent { MaterialTheme { MixingSwitch(app) } }
        val toggle = ui.onNodeWithText(tr("Mixagem local","Local mixing"))
        toggle.assertIsOff().performClick()
        toggle.assertIsOn()
        assertTrue(app.mixing.active)
        assertTrue(MixingPreference(app).enabled)
        toggle.performClick()
        toggle.assertIsOff()
        assertFalse(MixingPreference(app).enabled)
        assertEquals(saved,app.mixPrefs.getString("pair",null))
    }

    @Test fun editorSavesOnlyTheSelectedDirection() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { server ->
            val session = Session(server.url("/"),"tester",null)
            val list = MusicList("p","Set",false,2,false,true)
            val a = Track(1,1,"One","Artist")
            val b = Track(2,2,"Two","Artist")
            ui.setContent {
                MaterialTheme { ArtworkProvider(session) { PlaylistMixer(session,list,listOf(a,b),null,{},{}) } }
            }
            ui.onNodeWithText(tr("Editar transição","Edit transition")).performClick()
            ui.onNodeWithText(tr("Salvar","Save")).performClick()
            ui.waitForIdle()
            assertTrue(app.mixPrefs.contains(mixKey(session,list,a,b)))
            assertFalse(app.mixPrefs.contains(mixKey(session,list,b,a)))
        }
    }

    @Test fun processorPassesUnmodifiedAudioAndAttenuatesBass() {
        val filter = MixProcessor()
        filter.configure(AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_16BIT))
        filter.flush()
        val buffer = ByteBuffer.allocateDirect(16384).order(ByteOrder.nativeOrder())
        repeat(4096) { buffer.putShort(16000).putShort(0) }
        buffer.flip()
        filter.queueInput(buffer)
        assertEquals(16000,filter.output.short.toInt())
        filter.tone = Tone.HIGH_PASS
        filter.amount = 1f
        buffer.rewind()
        filter.queueInput(buffer)
        val output = filter.output
        assertTrue(kotlin.math.abs(output.getShort(output.limit()-4).toInt()) < 5)
        assertEquals(0,output.getShort(output.limit()-2).toInt())
    }
}
