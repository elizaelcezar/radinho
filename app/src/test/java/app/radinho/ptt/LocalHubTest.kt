package app.radinho.ptt

import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.Framing
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.protocol.ServerMessage
import app.radinho.ptt.transport.ClientTransport
import app.radinho.ptt.transport.LocalHub
import app.radinho.ptt.transport.LoopbackPair
import app.radinho.ptt.transport.StreamHubLink
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHubTest {
    private class Client(val transport: ClientTransport) {
        suspend fun send(text: String) = transport.send(text.toByteArray(Charsets.UTF_8))
        suspend fun send(payload: ByteArray) = transport.send(payload)

        suspend fun next(timeoutMs: Long = 2000): ByteArray =
            withTimeout(timeoutMs) { transport.receive() } ?: error("conexão fechada")

        suspend fun nextMessage(): ServerMessage {
            val frame = next()
            return Messages.parseServerMessage(frame.toString(Charsets.UTF_8))
                ?: error("mensagem inválida: ${frame.toString(Charsets.UTF_8)}")
        }

        suspend fun awaitPresence(peerCount: Int): ServerMessage.Presence {
            while (true) {
                val msg = nextMessage()
                if (msg is ServerMessage.Presence && msg.peers.size == peerCount) return msg
            }
        }

        suspend fun nextAudio(): ByteArray {
            while (true) {
                val frame = next()
                if (AudioPacket.isAudio(frame)) return frame
            }
        }

        fun close() = transport.close()
    }

    private class Harness(helloTimeoutMs: Long = 5000, room: String? = null) {
        val now = AtomicLong(1000)
        val hub = LocalHub(clock = { now.get() }, helloTimeoutMs = helloTimeoutMs, room = room)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val jobs = ArrayList<Job>()

        fun connect(): Client {
            val pair = LoopbackPair.create()
            jobs.add(scope.launch { hub.handle(pair.hubLink) })
            return Client(pair.clientTransport)
        }

        fun close() {
            scope.cancel()
        }
    }

    private suspend fun join(harness: Harness, id: Int, name: String): Pair<Client, ServerMessage.Welcome> {
        val client = harness.connect()
        client.send(Messages.hello(id, name))
        val first = client.nextMessage()
        assertTrue("Esperava welcome, veio $first", first is ServerMessage.Welcome)
        return client to (first as ServerMessage.Welcome)
    }

    private suspend fun joinRoom(
        harness: Harness,
        id: Int,
        name: String,
        room: String,
    ): Pair<Client, ServerMessage.Welcome> {
        val client = harness.connect()
        client.send(Messages.hello(id, name, room))
        val first = client.nextMessage()
        assertTrue("Esperava welcome, veio $first", first is ServerMessage.Welcome)
        return client to (first as ServerMessage.Welcome)
    }

    private fun audio(senderId: Int, seq: Int, fill: Int = 0x21, direct: Boolean = false): ByteArray =
        AudioPacket.build(senderId, seq, ByteArray(320) { ((it + fill) and 0xFF).toByte() }, direct = direct)

    @Test
    fun handshakePresencePingAndLeave() = runBlocking {
        val h = Harness()
        try {
            val (a, welcomeA) = join(h, 10, "Ana")
            assertEquals(10, welcomeA.id)
            val p1 = a.nextMessage() as ServerMessage.Presence
            assertEquals(listOf(PeerInfo(10, "Ana")), p1.peers)

            val (b, welcomeB) = join(h, 20, "  Bia\u0007 ")
            assertEquals(20, welcomeB.id)
            // b recebe welcome e depois presence com todos (nome sanitizado)
            val presenceB = b.nextMessage() as ServerMessage.Presence
            assertEquals(setOf(PeerInfo(10, "Ana"), PeerInfo(20, "Bia")), presenceB.peers.toSet())
            // a recebe novo presence
            val presenceA = a.nextMessage() as ServerMessage.Presence
            assertEquals(2, presenceA.peers.size)

            // ping -> pong
            a.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), a.nextMessage())

            // saída de b gera presence só com a para a
            b.close()
            val afterLeave = a.nextMessage() as ServerMessage.Presence
            assertEquals(listOf(PeerInfo(10, "Ana")), afterLeave.peers)
            a.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun idCollisionGetsReassignedAndPreservesRequestedIdWhenFree() = runBlocking {
        val h = Harness()
        try {
            val (a, wa) = join(h, 5, "Ana")
            assertEquals(5, wa.id)
            a.awaitPresence(1)

            val (b, wb) = join(h, 5, "Bia")
            assertNotEquals("Id em colisão deve ser realocado", 5, wb.id)
            assertTrue(wb.id in 1..65535)
            val presence = b.nextMessage() as ServerMessage.Presence
            assertEquals(setOf(5, wb.id), presence.peers.map { it.id }.toSet())
            a.awaitPresence(2)
            a.close()
            b.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun relayOverwritesSenderIdAndNeverEchoesToSender() = runBlocking {
        val h = Harness()
        try {
            val (a, wa) = join(h, 1, "Ana")
            val (b, wb) = join(h, 2, "Bia")
            val (c, wc) = join(h, 3, "Caio")
            a.awaitPresence(3)
            b.awaitPresence(3)
            c.awaitPresence(3)

            val original = audio(senderId = 999, seq = 42, fill = 0x40)
            a.send(original)

            val gotB = b.nextAudio()
            val gotC = c.nextAudio()
            assertEquals(1, AudioPacket.senderIdOf(gotB))
            assertEquals(1, AudioPacket.senderIdOf(gotC))
            assertEquals(42, AudioPacket.seqOf(gotB))
            assertEquals(42, AudioPacket.seqOf(gotC))
            assertArrayEquals(AudioPacket.copyPayload(original), AudioPacket.copyPayload(gotB))
            assertArrayEquals(AudioPacket.copyPayload(original), AudioPacket.copyPayload(gotC))
            assertNull("Transmissor não pode receber eco", withTimeoutOrNull(150) { a.transport.receive() })
            a.close()
            b.close()
            c.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun floorBlocksOthersFor350MsWithBusyThrottledTo250Ms() = runBlocking {
        val h = Harness()
        try {
            val (a, _) = join(h, 1, "Ana")
            val (b, _) = join(h, 2, "Bia")
            val (c, _) = join(h, 3, "Caio")
            a.awaitPresence(3)
            b.awaitPresence(3)
            c.awaitPresence(3)

            // t=1000: Ana pega o floor
            h.now.set(1000)
            a.send(audio(1, 1))
            assertEquals(1, AudioPacket.seqOf(b.nextAudio()))
            assertEquals(1, AudioPacket.seqOf(c.nextAudio()))

            // t=1100: Bia tenta falar dentro dos 350 ms -> busy e quadro descartado
            h.now.set(1100)
            b.send(audio(2, 7))
            assertEquals(ServerMessage.Busy(1), b.nextMessage())
            assertNull(withTimeoutOrNull(120) { a.transport.receive() })
            assertNull(withTimeoutOrNull(120) { c.transport.receive() })

            // t=1200: ainda dentro da janela de 250 ms do busy -> nenhum novo busy
            h.now.set(1200)
            b.send(audio(2, 8))
            assertNull("Busy deve ser limitado a 1 aviso/250 ms", withTimeoutOrNull(200) { b.transport.receive() })

            // t=1350: exatamente 250 ms desde o busy anterior -> novo busy; floor ainda é de Ana (350 ms)
            h.now.set(1350)
            b.send(audio(2, 9))
            assertEquals(ServerMessage.Busy(1), b.nextMessage())

            // t=1400: 400 ms desde o último quadro de Ana -> floor livre, Bia assume
            h.now.set(1400)
            b.send(audio(2, 10))
            val relayedToA = a.nextAudio()
            assertEquals(2, AudioPacket.senderIdOf(relayedToA))
            assertEquals(10, AudioPacket.seqOf(relayedToA))
            assertEquals(10, AudioPacket.seqOf(c.nextAudio()))

            // t=1450: Ana tenta falar -> busy (250+ ms desde o busy de Bia? Bia nunca recebeu busy; Ana recebe)
            h.now.set(1450)
            a.send(audio(1, 2))
            assertEquals(ServerMessage.Busy(1), a.nextMessage())
            assertNull(withTimeoutOrNull(120) { c.transport.receive() })

            // t=1900: 500 ms sem áudio de Bia -> Ana pode falar
            h.now.set(1900)
            a.send(audio(1, 3))
            assertEquals(1, AudioPacket.senderIdOf(b.nextAudio()))
            assertEquals(1, AudioPacket.senderIdOf(c.nextAudio()))
            a.close()
            b.close()
            c.close()
        } finally {
            h.close()
        }
    }

    /**
     * Prova o requisito de streaming ao vivo: cada quadro é entregue ao receptor
     * imediatamente, enquanto o transmissor ainda está "segurando o botão" (sem nenhum
     * evento de fim de fala e antes de o próximo quadro ser capturado).
     */
    @Test
    fun audioFramesAreDeliveredToReceiverWhileSenderIsStillTalking() = runBlocking {
        val h = Harness()
        try {
            val (a, _) = join(h, 1, "Ana")
            val (b, _) = join(h, 2, "Bia")
            a.awaitPresence(2)
            b.awaitPresence(2)

            for (seq in 1..6) {
                val packet = audio(senderId = 1, seq = seq, fill = seq * 17)
                // Transmissor envia um único quadro de 20 ms e continua com o PTT pressionado.
                a.send(packet)
                // Receptor recebe o quadro imediatamente, antes de existir qualquer próximo quadro.
                val received = withTimeout(1000) { b.nextAudio() }
                assertEquals(seq, AudioPacket.seqOf(received))
                assertEquals(1, AudioPacket.senderIdOf(received))
                assertArrayEquals(AudioPacket.copyPayload(packet), AudioPacket.copyPayload(received))
                // E o transmissor não recebe eco.
                assertNull(withTimeoutOrNull(20) { a.transport.receive() })
            }
            // Nenhum "fim de fala" foi enviado; o canal continua utilizável.
            a.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), a.nextMessage())
            a.close()
            b.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun ninthParticipantReceivesRoomFull() = runBlocking {
        val h = Harness()
        try {
            val clients = ArrayList<Client>()
            for (i in 1..16) {
                val (client, welcome) = join(h, i, "P$i")
                assertEquals(i, welcome.id)
                clients.add(client)
            }
            val extra = h.connect()
            extra.send(Messages.hello(99, "Extra"))
            val msg = extra.nextMessage()
            assertTrue(msg is ServerMessage.ErrorMsg)
            assertEquals("room_full", (msg as ServerMessage.ErrorMsg).code)
            // conexão encerrada após o erro
            assertNull(withTimeoutOrNull(1000) { extra.transport.receive() })
            clients.forEach { it.close() }
        } finally {
            h.close()
        }
    }

    @Test
    fun invalidFirstFrameAndRepeatedHelloHandling() = runBlocking {
        val h = Harness()
        try {
            // primeiro quadro precisa ser hello
            val bad = h.connect()
            bad.send(Messages.ping())
            val err = bad.nextMessage()
            assertTrue(err is ServerMessage.ErrorMsg)
            assertEquals("bad_hello", (err as ServerMessage.ErrorMsg).code)
            assertNull(withTimeoutOrNull(1000) { bad.transport.receive() })

            // hello com versão ausente/divergente é rejeitado como bad_hello
            val oldVersion = h.connect()
            oldVersion.send("{\"t\":\"hello\",\"id\":9,\"name\":\"Velho\"}")
            val oldErr = oldVersion.nextMessage()
            assertTrue(oldErr is ServerMessage.ErrorMsg)
            assertEquals("bad_hello", (oldErr as ServerMessage.ErrorMsg).code)
            assertNull(withTimeoutOrNull(1000) { oldVersion.transport.receive() })

            val v2 = h.connect()
            v2.send("{\"t\":\"hello\",\"v\":2,\"id\":9,\"name\":\"Futuro\"}")
            val v2Err = v2.nextMessage()
            assertTrue(v2Err is ServerMessage.ErrorMsg)
            assertEquals("bad_hello", (v2Err as ServerMessage.ErrorMsg).code)
            assertNull(withTimeoutOrNull(1000) { v2.transport.receive() })

            // hello repetido e JSON desconhecido são ignorados sem derrubar
            val (a, _) = join(h, 1, "Ana")
            a.awaitPresence(1)
            a.send(Messages.hello(1, "Outro"))
            a.send("{\"t\":\"desconhecida\"}")
            a.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), a.nextMessage())
            a.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), a.nextMessage())
            a.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun helloTimeoutClosesSilentConnection() = runBlocking {
        val h = Harness(helloTimeoutMs = 100)
        try {
            val silent = h.connect()
            val result = withTimeoutOrNull(1500) { silent.transport.receive() }
            assertNull("Conexão sem hello deve ser fechada", result)
        } finally {
            h.close()
        }
    }

    @Test
    fun hubWorksOverPipedStreamsAndRejectsInvalidLength() = runBlocking {
        val hub = LocalHub()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val c2sOut = PipedOutputStream()
            val c2sIn = PipedInputStream(c2sOut, 8192)
            val s2cOut = PipedOutputStream()
            val s2cIn = PipedInputStream(s2cOut, 8192)
            val link = StreamHubLink(c2sIn, s2cOut) {
                runCatching { c2sIn.close() }
                runCatching { s2cOut.close() }
            }
            scope.launch { hub.handle(link) }

            val scratch = ByteArray(Framing.HEADER_SIZE + Framing.MAX_FRAME_SIZE)
            Framing.writeFrame(c2sOut, Messages.hello(31, "Pipa").toByteArray(), scratch)
            Framing.writeFrame(c2sOut, Messages.ping().toByteArray(), scratch)

            val welcome = Messages.parseServerMessage(
                Framing.readFrame(s2cIn)!!.toString(Charsets.UTF_8)
            )
            assertEquals(ServerMessage.Welcome(1, 31, null), welcome)
            val presence = Messages.parseServerMessage(
                Framing.readFrame(s2cIn)!!.toString(Charsets.UTF_8)
            )
            assertTrue(presence is ServerMessage.Presence)

            val pong = Messages.parseServerMessage(
                withTimeout(2000) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        Framing.readFrame(s2cIn)!!.toString(Charsets.UTF_8)
                    }
                }
            )
            assertEquals(ServerMessage.Pong(1), pong)

            // comprimento inválido (0) encerra a conexão no hub
            c2sOut.write(byteArrayOf(0, 0, 0, 0))
            c2sOut.flush()
            val closed = withTimeoutOrNull(2000) {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    try {
                        Framing.readFrame(s2cIn)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            assertNull("Conexão deve encerrar após comprimento inválido", closed)
            runCatching { c2sOut.close() }
            runCatching { s2cIn.close() }
            Unit
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun directAudioRoutesOnlyToTargetAndInvalidTargetNeverBroadcasts() = runBlocking {
        val h = Harness()
        try {
            val (a, _) = join(h, 1, "Ana")
            val (b, _) = join(h, 2, "Bia")
            val (c, _) = join(h, 3, "Caio")
            a.awaitPresence(3)
            b.awaitPresence(2)
            c.awaitPresence(3)

            // a escolhe b e envia 0x03: só b recebe, com senderId autenticado.
            a.send(Messages.directTarget(2))
            val direct = audio(senderId = 99, seq = 7, fill = 0x44, direct = true)
            a.send(direct)
            val gotB = b.nextAudio()
            assertTrue(AudioPacket.isDirect(gotB))
            assertEquals(1, AudioPacket.senderIdOf(gotB))
            assertEquals(7, AudioPacket.seqOf(gotB))
            assertArrayEquals(AudioPacket.copyPayload(direct), AudioPacket.copyPayload(gotB))
            assertNull(withTimeoutOrNull(150) { c.nextAudio() })
            assertNull(withTimeoutOrNull(30) { a.nextAudio() })

            // Destino inexistente limpa o alvo; 0x03 seguinte é descartado (nunca broadcast).
            a.send(Messages.directTarget(999))
            a.send(audio(senderId = 1, seq = 8, fill = 0x55, direct = true))
            assertNull(withTimeoutOrNull(150) { b.nextAudio() })
            assertNull(withTimeoutOrNull(30) { c.nextAudio() })

            // dm 0 + pacote 0x01 volta ao broadcast normal.
            a.send(Messages.directTarget(0))
            val broadcast = audio(senderId = 1, seq = 9, fill = 0x66)
            a.send(broadcast)
            val gotBBroadcast = b.nextAudio()
            val gotCBroadcast = c.nextAudio()
            assertFalse(AudioPacket.isDirect(gotBBroadcast))
            assertArrayEquals(AudioPacket.copyPayload(broadcast), AudioPacket.copyPayload(gotBBroadcast))
            assertArrayEquals(AudioPacket.copyPayload(broadcast), AudioPacket.copyPayload(gotCBroadcast))

            a.close()
            b.close()
            c.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun directTargetIsClearedWhenPeerLeavesAndCanBeReassigned() = runBlocking {
        val h = Harness()
        try {
            val (a, _) = join(h, 1, "Ana")
            val (b, _) = join(h, 2, "Bia")
            val (c, _) = join(h, 3, "Caio")
            a.awaitPresence(3)
            b.awaitPresence(2)
            c.awaitPresence(3)

            a.send(Messages.directTarget(2))
            a.send(audio(1, 1, 0x10, direct = true))
            assertTrue(AudioPacket.isDirect(b.nextAudio()))

            b.close()
            a.awaitPresence(2)
            c.awaitPresence(2)

            // Após b sair, o alvo privado foi limpo: 0x03 não cai em c.
            a.send(audio(1, 2, 0x20, direct = true))
            assertNull(withTimeoutOrNull(150) { c.nextAudio() })

            // Novo destino válido volta a funcionar.
            a.send(Messages.directTarget(3))
            a.send(audio(1, 3, 0x30, direct = true))
            val gotC = c.nextAudio()
            assertTrue(AudioPacket.isDirect(gotC))
            assertEquals(3, AudioPacket.seqOf(gotC))

            a.close()
            c.close()
        } finally {
            h.close()
        }
    }

    @Test
    fun roomCodeRejectsDifferentRoomAndIsolatesPresence() = runBlocking {
        val h = Harness(room = "123456")
        try {
            val (a, wa) = joinRoom(h, 1, "Ana", "123456")
            assertEquals("123456", wa.room)
            val (b, wb) = joinRoom(h, 2, "Bia", "123456")
            assertEquals("123456", wb.room)
            a.awaitPresence(2)
            b.awaitPresence(2)

            val wrong = h.connect()
            wrong.send(Messages.hello(3, "Caio", "654321"))
            val err = wrong.nextMessage()
            assertTrue(err is ServerMessage.ErrorMsg)
            assertEquals("bad_room", (err as ServerMessage.ErrorMsg).code)
            assertNull(withTimeoutOrNull(1000) { wrong.transport.receive() })

            val missing = h.connect()
            missing.send(Messages.hello(4, "Dora"))
            val errMissing = missing.nextMessage()
            assertTrue(errMissing is ServerMessage.ErrorMsg)
            assertEquals("bad_room", (errMissing as ServerMessage.ErrorMsg).code)
            assertNull(withTimeoutOrNull(1000) { missing.transport.receive() })

            // A sala correta continua funcionando e sem vazamento de presença:
            // conexões rejeitadas não geram presence, então o próximo quadro é o pong.
            a.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), a.nextMessage())
            b.send(Messages.ping())
            assertEquals(ServerMessage.Pong(1), b.nextMessage())

            a.close()
            b.close()
        } finally {
            h.close()
        }
    }
}
