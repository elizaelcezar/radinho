package app.radinho.ptt

import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.service.AutoAttemptGuard
import app.radinho.ptt.service.AutoPolicy
import app.radinho.ptt.service.AutoTransport
import app.radinho.ptt.service.ChannelUiPolicy
import app.radinho.ptt.service.NotificationTexts
import app.radinho.ptt.service.RosterOrder
import app.radinho.ptt.ui.ChannelPhase
import app.radinho.ptt.ui.ChannelUiState
import app.radinho.ptt.ui.Mode
import app.radinho.ptt.ui.SessionState
import app.radinho.ptt.ui.UiState
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPolicyTest {
    private fun host(name: String, node: String?, auto: Boolean = true, room: String? = null) =
        Discovery.HostInfo(name, "192.168.0.10", 8989, auto = auto, node = node, room = room)

    private fun autoChannel(
        transport: Mode? = null,
        autoStatus: String? = null,
        session: SessionState = SessionState(phase = ChannelPhase.WAITING),
    ) = ChannelUiState(
        mode = Mode.AUTO,
        room = "123456",
        autoManaged = true,
        transport = transport,
        autoStatus = autoStatus,
        session = session.copy(myId = 1, myName = "Ana"),
    )

    @Test
    fun priorityIsWifiThenBluetoothThenInternet() {
        assertEquals(AutoTransport.WIFI, AutoPolicy.bestTransport(setOf(AutoTransport.WIFI, AutoTransport.BLUETOOTH, AutoTransport.INTERNET)))
        assertEquals(AutoTransport.WIFI, AutoPolicy.bestTransport(setOf(AutoTransport.WIFI, AutoTransport.INTERNET)))
        assertEquals(AutoTransport.BLUETOOTH, AutoPolicy.bestTransport(setOf(AutoTransport.BLUETOOTH, AutoTransport.INTERNET)))
        assertEquals(AutoTransport.INTERNET, AutoPolicy.bestTransport(setOf(AutoTransport.INTERNET)))
        assertNull(AutoPolicy.bestTransport(emptySet()))

        assertTrue(AutoPolicy.canSwitch(null, AutoTransport.INTERNET))
        assertTrue(AutoPolicy.canSwitch(AutoTransport.INTERNET, AutoTransport.BLUETOOTH))
        assertTrue(AutoPolicy.canSwitch(AutoTransport.BLUETOOTH, AutoTransport.WIFI))
        assertFalse(AutoPolicy.canSwitch(AutoTransport.WIFI, AutoTransport.BLUETOOTH))
        assertFalse(AutoPolicy.canSwitch(AutoTransport.WIFI, AutoTransport.WIFI))
        assertEquals("Trocando para Wi-Fi local…", AutoPolicy.switchNotice(AutoTransport.WIFI))
        assertEquals("Trocando para Bluetooth…", AutoPolicy.switchNotice(AutoTransport.BLUETOOTH))
        assertEquals("Trocando para Internet…", AutoPolicy.switchNotice(AutoTransport.INTERNET))
    }

    @Test
    fun wifiHostIsTheSmallestNodeAndOnlyLargerNodeConnects() {
        val hosts = listOf(
            host("Maior", "ffffffff"),
            host("Meio", "80000000"),
            host("Menor", "10000000"),
            host("Manual", "00000001", auto = false),
            host("SemNode", null),
        )
        // node 90000000: conecta ao menor node entre os menores que o meu
        val target = AutoPolicy.shouldActAsWifiClient("90000000", hosts)
        assertNotNull(target)
        assertEquals("10000000", target!!.node)
        // o menor node apenas aceita (não inicia conexão)
        assertNull(AutoPolicy.shouldActAsWifiClient("10000000", hosts))
        // node empatado consigo mesmo é ignorado
        assertNull(AutoPolicy.shouldActAsWifiClient("80000000", listOf(host("Eu", "80000000"))))
        // anúncios manuais não entram no Automático
        assertNull(AutoPolicy.shouldActAsWifiClient("90000000", listOf(host("Manual", "00000001", auto = false))))
        // node inválido nunca conecta
        assertNull(AutoPolicy.shouldActAsWifiClient("xyz", hosts))
    }

    @Test
    fun wifiAutoDiscoveryRespectsRoomIsolation() {
        val sameRoom = host("Mesma sala", "10000000", room = "123456")
        val otherRoom = host("Outra sala", "05000000", room = "654321")
        val openRoom = host("Sem sala", "01000000", room = null)
        val hosts = listOf(otherRoom, openRoom, sameRoom)

        // Com código, só considera hosts anunciando o mesmo código (ignora node menor de outras salas).
        assertEquals(sameRoom, AutoPolicy.shouldActAsWifiClient("90000000", hosts, room = "123456"))
        // Sem código, só considera hosts também sem código (sala aberta).
        assertEquals(openRoom, AutoPolicy.shouldActAsWifiClient("90000000", hosts, room = null))
        // Código sem host correspondente não conecta a ninguém.
        assertNull(AutoPolicy.shouldActAsWifiClient("90000000", hosts, room = "999999"))
    }

    @Test
    fun bluetoothAdapterNameOrdering() {
        assertTrue(AutoPolicy.shouldActAsBluetoothClient("Bia", "Ana"))
        assertFalse(AutoPolicy.shouldActAsBluetoothClient("Ana", "Bia"))
        assertFalse(AutoPolicy.shouldActAsBluetoothClient("Bia", "bia")) // nomes iguais: não tenta
        assertFalse(AutoPolicy.shouldActAsBluetoothClient("Bia", null))
        assertFalse(AutoPolicy.shouldActAsBluetoothClient("Bia", "  "))
        assertFalse(AutoPolicy.shouldActAsBluetoothClient("", "Ana"))
        assertEquals(listOf("ana", "Beto"), AutoPolicy.bluetoothCandidates("Caio", listOf("Caio", "Beto", "ana", "Duda")))
    }

    @Test
    fun internetBackoffIs3s5s10s() {
        assertEquals(3000L, AutoPolicy.internetBackoffMs(0))
        assertEquals(5000L, AutoPolicy.internetBackoffMs(1))
        assertEquals(10_000L, AutoPolicy.internetBackoffMs(2))
        assertEquals(10_000L, AutoPolicy.internetBackoffMs(3))
    }

    @Test
    fun nodeIsEightLowercaseHexAndPersistable() {
        val node = AutoPolicy.generateNode(Random(7))
        assertTrue(node, Regex("^[0-9a-f]{8}$").matches(node))
        assertEquals(node, AutoPolicy.parseNode("  ${node.uppercase()} "))
        assertNull(AutoPolicy.parseNode("1234"))
        assertNull(AutoPolicy.parseNode("zzzzzzzz"))
        assertNull(AutoPolicy.parseNode(null))
    }

    @Test
    fun autoNotificationTextsAndBanner() {
        assertEquals("Radinho · Automático", NotificationTexts.title(autoChannel()))
        assertEquals(AutoPolicy.SEARCHING_TEXT, NotificationTexts.text(autoChannel()))
        assertEquals("Trocando para Wi-Fi local…", NotificationTexts.text(autoChannel(autoStatus = "Trocando para Wi-Fi local…")))

        val waitingInternet = autoChannel(transport = Mode.INTERNET, session = SessionState(phase = ChannelPhase.WAITING))
        assertEquals("Aguardando alguém entrar…", NotificationTexts.text(waitingInternet))

        val active = autoChannel(
            transport = Mode.WIFI,
            session = SessionState(phase = ChannelPhase.ACTIVE, peers = listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia"))),
        )
        assertEquals("Ouvindo · 2 participantes", NotificationTexts.text(active))
        assertEquals("Automático · Wi-Fi local", active.shortLabel)
        assertEquals("Automático · Wi-Fi local · 2 participantes", ChannelUiPolicy.bannerDetail(active))
        assertEquals("Automático · ${AutoPolicy.SEARCHING_TEXT}", ChannelUiPolicy.bannerDetail(autoChannel()))
        assertEquals(
            "Automático · Wi-Fi local · Trocando para Wi-Fi local…",
            ChannelUiPolicy.bannerDetail(autoChannel(transport = Mode.WIFI, autoStatus = "Trocando para Wi-Fi local…")),
        )
    }

    @Test
    fun discoveryAutoAnnounceRoundTrip() {
        val text = Discovery.buildAnnounce(8989, "Celular da Ana", auto = true, node = "A1B2C3D4")
        val parsed = Discovery.parseAnnounce(text, "192.168.0.5")
        assertNotNull(parsed)
        assertTrue(parsed!!.auto)
        assertEquals("a1b2c3d4", parsed.node)
        assertEquals(8989, parsed.port)
        assertTrue(text.contains("\"auto\":1"))
        assertTrue(text.contains("\"node\":\"a1b2c3d4\""))

        // Manual continua sem auto/node
        val manual = Discovery.parseAnnounce(Discovery.buildAnnounce(8989, "Manual"), "192.168.0.6")
        assertNotNull(manual)
        assertFalse(manual!!.auto)
        assertNull(manual.node)

        // node inválido: auto continua true, node fica null (ignorado pelo pareamento)
        val badNode = Discovery.parseAnnounce(
            "{\"app\":\"radinho\",\"v\":1,\"port\":8989,\"name\":\"X\",\"auto\":1,\"node\":\"xyz\"}",
            "192.168.0.7",
        )
        assertNotNull(badNode)
        assertTrue(badNode!!.auto)
        assertNull(badNode.node)

        // auto ausente/0 → manual
        assertFalse(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"port\":8989,\"name\":\"X\",\"auto\":0}", "1.2.3.4")!!.auto)
    }

    @Test
    fun modeLegendsShowExactRange() {
        assertEquals("Melhor sinal", Mode.AUTO.legend)
        assertEquals("Sinal bom · ~50 m", Mode.WIFI.legend)
        assertEquals("Sinal bom · ~10 m", Mode.BLUETOOTH.legend)
        assertEquals("Qualquer distância", Mode.INTERNET.legend)
        assertEquals(Mode.AUTO, Mode.entries.first())
        // Modo inicial padrão é Automático
        assertEquals(Mode.AUTO, UiState().mode)
    }

    @Test
    fun hostHasPriorityOnTieAndClientWifiPausesHostBluetooth() {
        // Com Internet utilizável, Internet sempre vence (ninguém isolado em grupo local).
        val internetWithLocals = AutoPolicy.select(AutoTransport.WIFI, AutoTransport.BLUETOOTH, true)
        assertEquals(AutoTransport.INTERNET, internetWithLocals.transport)
        assertFalse(internetWithLocals.useHost)
        assertFalse(internetWithLocals.closeClientSessions)
        assertFalse(internetWithLocals.closeInternet)
        assertEquals(AutoTransport.INTERNET, AutoPolicy.select(AutoTransport.WIFI, AutoTransport.WIFI, true).transport)
        assertEquals(AutoTransport.INTERNET, AutoPolicy.select(null, AutoTransport.BLUETOOTH, true).transport)
        assertEquals(AutoTransport.INTERNET, AutoPolicy.select(null, null, true).transport)
        assertNull(AutoPolicy.select(null, null, false).transport)

        // Offline: host Wi‑Fi vence qualquer cliente e manda fechar clientes
        val hostWifiVsBt = AutoPolicy.select(AutoTransport.WIFI, AutoTransport.BLUETOOTH, false)
        assertEquals(AutoTransport.WIFI, hostWifiVsBt.transport)
        assertTrue(hostWifiVsBt.useHost)
        assertTrue(hostWifiVsBt.closeClientSessions)
        assertTrue(hostWifiVsBt.closeInternet)

        // Offline empate (Wi‑Fi host × Wi‑Fi cliente ou BT host × BT cliente): vence o host
        val tieWifi = AutoPolicy.select(AutoTransport.WIFI, AutoTransport.WIFI, false)
        assertTrue(tieWifi.useHost)
        assertTrue(tieWifi.closeClientSessions)
        val tieBt = AutoPolicy.select(AutoTransport.BLUETOOTH, AutoTransport.BLUETOOTH, false)
        assertTrue(tieBt.useHost)
        assertFalse(tieBt.pauseHostBluetooth)

        // Offline cliente Wi‑Fi é estritamente melhor que host Bluetooth: mantém cliente e pausa BT do host
        val clientWifiVsHostBt = AutoPolicy.select(AutoTransport.BLUETOOTH, AutoTransport.WIFI, false)
        assertEquals(AutoTransport.WIFI, clientWifiVsHostBt.transport)
        assertFalse(clientWifiVsHostBt.useHost)
        assertFalse(clientWifiVsHostBt.closeClientSessions)
        assertTrue(clientWifiVsHostBt.pauseHostBluetooth)

        // Offline cliente Bluetooth sem host
        val clientBt = AutoPolicy.select(null, AutoTransport.BLUETOOTH, false)
        assertEquals(AutoTransport.BLUETOOTH, clientBt.transport)
        assertFalse(clientBt.useHost)
        assertFalse(clientBt.pauseHostBluetooth)
        assertTrue(clientBt.closeInternet)
    }

    @Test
    fun attemptGuardBlocksLatePromotionAfterAbort() {
        val guard = AutoAttemptGuard()
        assertTrue(guard.canPromote())
        assertTrue(guard.markEstablished())
        // Segunda promoção (ex.: WAITING → ACTIVE) não deve retornar true de novo
        assertFalse(guard.markEstablished())
        assertTrue(guard.canPromote())
        // Timeout depois de estabelecida: abort sinaliza que precisa recalcular
        assertTrue(guard.abort())
        assertFalse(guard.canPromote())
        assertFalse(guard.markEstablished())
        assertTrue(guard.isAborted)

        // Timeout antes de estabelecer: promoção tardia é bloqueada
        val abortedFirst = AutoAttemptGuard()
        assertFalse(abortedFirst.abort())
        assertFalse(abortedFirst.canPromote())
        assertFalse(abortedFirst.markEstablished())
    }

    @Test
    fun rosterOrderIgnoresOldOutOfOrderSnapshots() {
        val order = RosterOrder()
        assertTrue(order.accept(1))
        assertEquals(1L, order.lastVersion())
        assertTrue(order.accept(2))
        assertFalse("Versão repetida deve ser ignorada", order.accept(2))
        assertFalse("Versão antiga chegando atrasada deve ser ignorada", order.accept(1))
        assertTrue(order.accept(5))
        assertFalse(order.accept(3))
        assertFalse(order.accept(4))
        assertTrue(order.accept(6))
        assertEquals(6L, order.lastVersion())
    }

    @Test
    fun hostRetryBackoffIs2s5s10s() {
        assertEquals(2000L, AutoPolicy.hostRetryBackoffMs(0))
        assertEquals(5000L, AutoPolicy.hostRetryBackoffMs(1))
        assertEquals(10_000L, AutoPolicy.hostRetryBackoffMs(2))
        assertEquals(10_000L, AutoPolicy.hostRetryBackoffMs(5))
    }
}
