package dev.aurral.android

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DownloadPipelineTest {
    private val songs = (1L..40L).map { Track(it,1,"Track $it","Artist") }

    @Test fun limitsConcurrentTransfersAndProcessesEveryTrackOnce() = runBlocking {
        for (limit in listOf(1,3,16,99)) {
            val pipeline = DownloadPipeline(limit,null)
            var active = 0
            var peak = 0
            val done = mutableListOf<Long>()
            pipeline.run(songs) { song ->
                pipeline.transfer {
                    peak = maxOf(peak,++active)
                    yield()
                    active--
                    done.add(song.id)
                }
            }
            assertEquals(limit.coerceAtMost(16),peak)
            assertEquals(songs.map { it.id },done.sorted())
        }
    }

    @Test fun compressionIsSerialWithBoundedOverlap() = runBlocking {
        for (waiting in listOf(0,1,3)) {
            val pipeline = DownloadPipeline(3,waiting)
            var converting = false
            var overlap = false
            var pending = 0
            var peak = 0
            pipeline.run(songs) {
                pipeline.transfer { convert ->
                    peak = maxOf(peak,++pending)
                    yield()
                    if (converting) overlap = true
                    convert()
                    assertFalse(converting)
                    converting = true
                    yield()
                    converting = false
                    pending--
                }
            }
            assertEquals(waiting > 0,overlap)
            assertTrue(peak <= waiting+1)
        }
    }

    @Test fun independentEncoderLimitEvenWithOneDownloadSlot() = runBlocking {
        for (requested in listOf(1,2,4,16)) {
            val pipeline = DownloadPipeline(1,1,requested)
            val expected = requested.coerceAtMost(4)
            var active = 0
            var peak = 0
            val release = CompletableDeferred<Unit>()
            withTimeout(5000) {
                pipeline.run(songs) {
                    pipeline.transfer { convert ->
                        convert()
                        peak = maxOf(peak,++active)
                        if (active == expected) release.complete(Unit)
                        release.await()
                        yield()
                        active--
                    }
                }
            }
            assertEquals(expected,peak)
        }
    }

    @Test fun cancellationReleasesSlotsAndEncoder() = runBlocking {
        val pipeline = DownloadPipeline(2,2,2)
        val started = CompletableDeferred<Unit>()
        val batch = launch {
            pipeline.run(songs) {
                pipeline.transfer { convert ->
                    convert()
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        started.await()
        batch.cancelAndJoin()
        withTimeout(3000) {
            pipeline.run(songs) { pipeline.transfer { convert -> convert() } }
        }
    }
}
