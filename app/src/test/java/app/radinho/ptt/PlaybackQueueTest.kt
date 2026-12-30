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
    fun queueIsBoundedTo400MillisAndDropsOldest() {
        val queue = PlaybackQueue()
        val max = PlaybackQueue.DEFAULT_MAX_FRAMES
        assertEquals(20, max)
        assertEquals(400, max * PlaybackQueue.FRAME_MS)
        for (i in 1..max) assertFalse(queue.offer(frame(i)))
        assertEquals(max, queue.size)
        // (max+1)º quadro: backlog passaria de 400 ms, então o mais antigo (1) é descartado.
        assertTrue(queue.offer(frame(max + 1)))
        assertEquals(max, queue.size)
        val drained = (1..max).map { queue.poll()!![4].toInt() }
        assertEquals((2..max + 1).toList(), drained)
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
