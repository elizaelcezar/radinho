package app.radinho.ptt

import app.radinho.ptt.audio.PlaybackQueue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueTest {
    private fun frame(id: Int) = byteArrayOf(0x01, 0, 0, 0, id.toByte())

    @Test
    fun firstFrameIsAvailableImmediatelyWithoutPrebuffering() {
        val queue = PlaybackQueue()
        assertTrue(queue.isEmpty)
        val first = frame(1)
        assertFalse(queue.offer(first))
        assertEquals(1, queue.size)
        // O primeiro quadro já pode ser consumido no mesmo instante em que chega.
        assertArrayEquals(first, queue.poll())
        assertNull(queue.poll())
    }

    @Test
    fun queueIsBoundedTo120MillisAndDropsOldest() {
        val queue = PlaybackQueue()
        assertEquals(6, PlaybackQueue.DEFAULT_MAX_FRAMES)
        assertEquals(120, PlaybackQueue.DEFAULT_MAX_FRAMES * PlaybackQueue.FRAME_MS)
        for (i in 1..6) assertFalse(queue.offer(frame(i)))
        assertEquals(6, queue.size)
        // 7º quadro: backlog passaria de 120 ms, então o mais antigo (1) é descartado.
        assertTrue(queue.offer(frame(7)))
        assertEquals(6, queue.size)
        val drained = (1..6).map { queue.poll()!![4].toInt() }
        assertEquals(listOf(2, 3, 4, 5, 6, 7), drained)
        assertTrue(queue.isEmpty)
    }

    @Test
    fun clearDiscardsStaleAudioOnSilenceOrSpeakerChange() {
        val queue = PlaybackQueue()
        queue.offer(frame(1))
        queue.offer(frame(2))
        queue.clear()
        assertEquals(0, queue.size)
        assertNull(queue.poll())
        queue.offer(frame(3))
        assertEquals(3, queue.poll()!![4].toInt())
    }
}
