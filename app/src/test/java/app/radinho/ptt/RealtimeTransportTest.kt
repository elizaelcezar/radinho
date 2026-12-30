package app.radinho.ptt

import app.radinho.ptt.protocol.AudioPacket
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.ServerMessage
import app.radinho.ptt.transport.HostStartGate
import app.radinho.ptt.transport.HubLink
import app.radinho.ptt.transport.JoinHandshake
import app.radinho.ptt.transport.LocalHub
import app.radinho.ptt.transport.LoopbackPair
import app.radinho.ptt.transport.ServerTester
import app.radinho.ptt.transport.StreamHubLink
import app.radinho.ptt.transport.TcpClientTransport
import app.radinho.ptt.transport.WebSocketFrames
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeTransportTest {

    @Test
    fun hubClosesSilentTcpConnectionAtHelloTimeout() = runBlocking {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val hub = LocalHub(helloTimeoutMs = 200)
        val hubJob = launch(Dispatchers.IO) {
            val socket = server.accept()
            val link = StreamHubLink(socket.getInputStream(), socket.getOutputStream()) {
                runCatching { socket.close() }
            }
            hub.handle(link)
        }
        val client = Socket("127.0.0.1", server.localPort)
        try {
            val started = System.nanoTime()
            val read = withTimeout(3000) {
                withContext(Dispatchers.IO) { client.getInputStream().read() }
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertEquals("O hub deve fechar a conexão silenciosa (EOF)", -1, read)
            assertTrue("Fechou cedo demais: $elapsedMs ms", elapsedMs >= 150)
            assertTrue("Não fechou em ~200 ms: $elapsedMs ms", elapsedMs < 2000)
            withTimeout(2000) { hubJob.join() }
        } finally {
            runCatching { client.close() }
            runCatching { server.close() }
        }
    }

    @Test
    fun clientHandshakeFailsAtTimeoutWhenServerAcceptsAndStaysSilent() = runBlocking {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val serverEof = CompletableDeferred<Int>()
        val serverJob = launch(Dispatchers.IO) {
            val socket = server.accept()
            val input = socket.getInputStream()
            val buffer = ByteArray(1024)
            runCatching { input.read(buffer) } // consome o hello
            // Fica em silêncio e observa o EOF quando o cliente fechar no timeout.
            serverEof.complete(runCatching { input.read() }.getOrDefault(-2))
        }
        val transport = TcpClientTransport("127.0.0.1", server.localPort)
        try {
            transport.connect()
            transport.send(Messages.hello(1, "Ana").toByteArray())
            val started = System.nanoTime()
            val result = JoinHandshake.awaitWelcome(
                transport = transport,
                timeoutMs = 250,
                timeoutMessage = "sem welcome",
                disconnectMessage = "desconectou",
            )
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            val failed = result as JoinHandshake.Result.Failed
            assertTrue(failed.timedOut)
            assertEquals("sem welcome", failed.message)
            assertTrue("Falhou cedo demais: $elapsedMs ms", elapsedMs >= 200)
            assertTrue("Demorou para falhar: $elapsedMs ms", elapsedMs < 2000)
            assertEquals("Servidor deve ver EOF quando o cliente fecha no timeout", -1, withTimeout(2000) { serverEof.await() })
            withTimeout(2000) { serverJob.join() }
        } finally {
            transport.close()
            runCatching { server.close() }
        }
    }

    @Test
    fun slowPeerDoesNotDelayOthersAndExcessAudioIsDropped() = runBlocking {
        val hub = LocalHub()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gate = CompletableDeferred<Unit>()
        val linkA = TestHubLink()
        val linkB = TestHubLink()
        val linkC = TestHubLink(blockAudio = gate)
        try {
            scope.launch { hub.handle(linkA) }
            scope.launch { hub.handle(linkB) }
            scope.launch { hub.handle(linkC) }

            join(linkA, 1, "Ana")
            join(linkB, 2, "Bia")
            join(linkC, 3, "Caio")
            drainPresence(linkA, 3)
            drainPresence(linkB, 3)
            drainPresence(linkC, 3)

            val total = 40
            for (seq in 1..total) {
                linkA.send(AudioPacket.build(1, seq, ByteArray(320) { 0x11 }))
                // O peer lento C está bloqueado no writer; B precisa receber sem atraso.
                val got = withTimeout(1000) { linkB.nextAudio(900) }
                assertNotNull("B não recebeu o quadro $seq", got)
                assertEquals(seq, AudioPacket.seqOf(got!!))
            }

            // Libera C: fila de áudio tem capacidade 6 (~120 ms) e descarta os mais antigos.
            gate.complete(Unit)
            val seqsByC = ArrayList<Int>()
            while (true) {
                val frame = linkC.nextAudio(400) ?: break
                seqsByC.add(AudioPacket.seqOf(frame))
            }
            val newestSix = ((total - 5)..total).toList()
            assertTrue("C deveria conter os 6 quadros mais recentes $newestSix, veio $seqsByC", seqsByC.containsAll(newestSix))
            assertTrue(
                "Quadros antigos deveriam ter sido descartados (capacidade 6), veio $seqsByC",
                seqsByC.none { it in 2..(total - 6) },
            )
            assertTrue("C deveria ter recebido menos que $total quadros, veio ${seqsByC.size}", seqsByC.size < total)
            assertTrue(
                "Fila de áudio do hub deve ter ~120 ms (6 quadros)",
                LocalHub.AUDIO_QUEUE_CAPACITY == 6,
            )

            // O hub continua saudável para os demais.
            linkA.send(Messages.ping().toByteArray())
            var pong = false
            for (i in 0 until 5) {
                val msg = withTimeoutOrNull(1000) { linkA.nextMessage() } ?: break
                if (msg == ServerMessage.Pong(1)) {
                    pong = true
                    break
                }
            }
            assertTrue("Hub deveria seguir respondendo ping de A", pong)
        } finally {
            linkA.close()
            linkB.close()
            linkC.close()
            scope.cancel()
        }
    }

    @Test
    fun hostStartGateClosesLateResourceWhenStoppedDuringStart() {
        val gate = HostStartGate()
        val events = ArrayList<String>()
        val accepted = gate.ifActive(
            onActive = { events.add("registrado"); true },
            onStopped = { events.add("fechado"); false },
        )
        assertTrue(accepted)
        gate.stop { events.add("stop-close") }
        assertTrue(gate.isStopped)
        val late = gate.ifActive(
            onActive = { events.add("novo"); true },
            onStopped = { events.add("fechado-novo"); false },
        )
        assertFalse(late)
        assertEquals(listOf("registrado", "stop-close", "fechado-novo"), events)
    }

    @Test
    fun webSocketFramesValidateBinaryAndTextLimits() {
        assertTrue(WebSocketFrames.isValidBinary(325, 0x01))
        assertFalse(WebSocketFrames.isValidBinary(324, 0x01))
        assertFalse(WebSocketFrames.isValidBinary(326, 0x01))
        assertFalse(WebSocketFrames.isValidBinary(325, 0x02))
        assertFalse(WebSocketFrames.isValidBinary(0, -1))

        assertTrue(WebSocketFrames.isWithinTextLimit(1))
        assertTrue(WebSocketFrames.isWithinTextLimit(4096))
        assertFalse(WebSocketFrames.isWithinTextLimit(0))
        assertFalse(WebSocketFrames.isWithinTextLimit(4097))
        // Limite em bytes UTF-8, não em caracteres
        assertTrue(WebSocketFrames.isWithinTextLimit("é".repeat(2048).toByteArray(Charsets.UTF_8).size))
        assertFalse(WebSocketFrames.isWithinTextLimit("é".repeat(2049).toByteArray(Charsets.UTF_8).size))
    }

    @Test
    fun rosterOnlyCountsAuthenticatedPeersWithTag() = runBlocking {
        val rosters = java.util.Collections.synchronizedList(ArrayList<List<app.radinho.ptt.transport.RosterPeer>>())
        val versions = java.util.Collections.synchronizedList(ArrayList<Long>())
        val hub = LocalHub(onRosterChanged = { version, roster ->
            versions.add(version)
            rosters.add(roster)
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val wifiPair = LoopbackPair.create()
            val btPair = LoopbackPair.create()
            scope.launch { hub.handle(wifiPair.hubLink, tag = "wifi") }
            scope.launch { hub.handle(btPair.hubLink, tag = "bt") }
            // Conexão aceita mas silenciosa (sem hello) NÃO entra no roster autenticado.
            delay(150)
            assertTrue("Conexão sem hello não pode aparecer no roster: $rosters", rosters.isEmpty())

            wifiPair.clientTransport.send(Messages.hello(10, "Ana").toByteArray())
            withTimeout(2000) { while (rosters.none { r -> r.size == 1 }) delay(20) }
            val onlyWifi = rosters.last { it.size == 1 }
            assertEquals("wifi", onlyWifi.single().tag)
            assertEquals("Ana", onlyWifi.single().name)

            btPair.clientTransport.send(Messages.hello(20, "Bia").toByteArray())
            withTimeout(2000) { while (rosters.none { r -> r.size == 2 }) delay(20) }
            val both = rosters.last { it.size == 2 }
            assertEquals(setOf("wifi", "bt"), both.map { it.tag }.toSet())
            assertEquals(setOf("Ana", "Bia"), both.map { it.name }.toSet())

            // Cliente desconecta → roster volta a ter só o autenticado restante.
            btPair.clientTransport.close()
            withTimeout(2000) { while (rosters.none { r -> r.size == 1 && r.single().tag == "wifi" }) delay(20) }
            wifiPair.clientTransport.close()
            withTimeout(2000) { while (rosters.none { it.isEmpty() }) delay(20) }

            // Versões atribuídas dentro do lock são únicas e estritamente crescentes.
            val sorted = versions.toList().sorted()
            assertEquals(sorted.size, sorted.toSet().size)
            assertTrue("Versões devem ser positivas: $sorted", sorted.all { it >= 1L })
            assertTrue("Primeira versão deve ser 1: $sorted", sorted.first() == 1L)
            // O snapshot de maior versão (último estado autenticado) é o roster vazio.
            val maxVersion = sorted.last()
            val finalRoster = rosters[versions.indexOf(maxVersion)]
            assertTrue("Roster final deveria estar vazio: $finalRoster", finalRoster.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun serverTesterMapsErrorsToFriendlyMessages() = runBlocking {
        assertTrue(ServerTester.friendlyError(UnknownHostException("x")).contains("não encontrado"))
        assertTrue(ServerTester.friendlyError(IOException("HTTP 404")).contains("404"))
        assertTrue(ServerTester.friendlyError(IOException("qualquer")).contains("Não foi possível conectar"))
        val result = ServerTester.test("not a url", timeoutMs = 100)
        assertNotNull(result)
        assertTrue(result!!.contains("inválido"))
    }

    // ---------- Helpers ----------

    private class TestHubLink(private val blockAudio: CompletableDeferred<Unit>? = null) : HubLink {
        private val inbound = Channel<ByteArray>(64)
        private val outbound = Channel<ByteArray>(256)

        override suspend fun read(): ByteArray? = inbound.receiveCatching().getOrNull()

        override suspend fun write(payload: ByteArray) {
            if (blockAudio != null && AudioPacket.isAudio(payload)) {
                blockAudio.await()
            }
            outbound.send(payload)
        }

        override fun close() {
            inbound.close()
            outbound.close()
        }

        suspend fun send(payload: ByteArray) = inbound.send(payload)

        suspend fun nextMessage(): ServerMessage {
            while (true) {
                val frame = outbound.receiveCatching().getOrNull() ?: error("link fechado")
                if (!AudioPacket.isAudio(frame)) {
                    return Messages.parseServerMessage(frame.toString(Charsets.UTF_8)) ?: error("mensagem inválida")
                }
            }
        }

        suspend fun nextAudio(timeoutMs: Long = 500): ByteArray? = withTimeoutOrNull(timeoutMs) {
            var result: ByteArray? = null
            while (result == null) {
                val frame = outbound.receiveCatching().getOrNull() ?: break
                if (AudioPacket.isAudio(frame)) result = frame
            }
            result
        }
    }

    private suspend fun join(link: TestHubLink, id: Int, name: String) {
        link.send(Messages.hello(id, name).toByteArray())
        val welcome = link.nextMessage()
        assertTrue("Esperava welcome, veio $welcome", welcome is ServerMessage.Welcome)
    }

    private suspend fun drainPresence(link: TestHubLink, count: Int) {
        while (true) {
            val msg = link.nextMessage()
            if (msg is ServerMessage.Presence && msg.peers.size == count) return
        }
    }
}
