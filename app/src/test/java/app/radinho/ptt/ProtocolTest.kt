package app.radinho.ptt

import app.radinho.ptt.protocol.ClientMessage
import app.radinho.ptt.protocol.Discovery
import app.radinho.ptt.protocol.Json
import app.radinho.ptt.protocol.Messages
import app.radinho.ptt.protocol.PeerInfo
import app.radinho.ptt.protocol.ServerMessage
import app.radinho.ptt.protocol.ServerUrl
import app.radinho.ptt.protocol.Validation
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun helloSerializationAndParsing() {
        val text = Messages.hello(1234, "Ana")
        assertEquals("{\"t\":\"hello\",\"v\":1,\"id\":1234,\"name\":\"Ana\"}", text)
        val parsed = Messages.parseClientMessage(text) as ClientMessage.Hello
        assertEquals(1234, parsed.id)
        assertEquals("Ana", parsed.name)
        assertNull(parsed.room)

        val withRoom = Messages.hello(42, "Bia", "012345")
        assertTrue(withRoom.contains("\"room\":\"012345\""))
        val parsedRoom = Messages.parseClientMessage(withRoom) as ClientMessage.Hello
        assertEquals("012345", parsedRoom.room)
    }

    @Test
    fun clientHelloSanitizesNameAndValidatesFields() {
        val msg = Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1,\"id\":70000,\"name\":\"  Jo\\u0007ão  \"}") as ClientMessage.Hello
        assertNull("id fora da faixa deve virar null para o hub realocar", msg.id)
        assertEquals("João", msg.name)

        val emptyName = Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1,\"id\":5,\"name\":\"   \"}") as ClientMessage.Hello
        assertEquals("Convidado", emptyName.name)

        val badRoom = Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1,\"id\":5,\"name\":\"A\",\"room\":\"12ab56\"}") as ClientMessage.Hello
        assertNull(badRoom.room)

        // hello sem v, com versão diferente ou v fracionário é inválido (hub responde bad_hello).
        assertNull(Messages.parseClientMessage("{\"t\":\"hello\",\"id\":5,\"name\":\"A\"}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"hello\",\"v\":2,\"id\":5,\"name\":\"A\"}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1.5,\"id\":5,\"name\":\"A\"}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"hello\",\"v\":\"1\",\"id\":5,\"name\":\"A\"}"))
    }

    @Test
    fun nameRemovesUnicodeFormattingCharacters() {
        assertEquals("ABC", Validation.sanitizeName("A\u200BB\u202EC\uFEFF"))
        assertEquals("AnaBia", Validation.sanitizeName("Ana\u200D\u2066\u2069Bia"))
        assertEquals("João", Validation.sanitizeName("  \u200EJoão\u200F "))
        assertEquals("Convidado", Validation.sanitizeName("\u200B\u202E\uFEFF"))
    }

    @Test
    fun clientPingAndUnknownMessages() {
        assertEquals(ClientMessage.Ping, Messages.parseClientMessage("{\"t\":\"ping\"}"))
        assertEquals(ClientMessage.Unknown, Messages.parseClientMessage("{\"t\":\"algo\"}"))
        assertNull(Messages.parseClientMessage("não é json"))
        assertNull(Messages.parseClientMessage(""))
        assertNull(Messages.parseClientMessage("[1,2,3]"))
    }

    @Test
    fun directTargetSerializationAndValidation() {
        assertEquals("{\"t\":\"dm\",\"v\":1,\"to\":42}", Messages.directTarget(42))
        assertEquals("{\"t\":\"dm\",\"v\":1,\"to\":0}", Messages.directTarget(null))
        assertEquals(
            ClientMessage.DirectTarget(1, 42),
            Messages.parseClientMessage(Messages.directTarget(42)),
        )
        assertEquals(
            ClientMessage.DirectTarget(1, 0),
            Messages.parseClientMessage(Messages.directTarget(null)),
        )
        // v errado, to fora da faixa ou não inteiro: inválido.
        assertNull(Messages.parseClientMessage("{\"t\":\"dm\",\"v\":2,\"to\":42}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"dm\",\"v\":1,\"to\":-1}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"dm\",\"v\":1,\"to\":70000}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"dm\",\"v\":1,\"to\":\"42\"}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"dm\",\"v\":1,\"to\":1.5}"))
    }

    @Test
    fun presenceCarriesOfflineFlag() {
        val peers = listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia", online = false))
        val text = Messages.presence(peers)
        assertTrue(text.contains("\"online\":false"))
        val parsed = Messages.parseServerMessage(text) as ServerMessage.Presence
        assertEquals(peers, parsed.peers)
        val legacy = Messages.parseServerMessage("{\"t\":\"presence\",\"v\":1,\"peers\":[{\"id\":5,\"name\":\"Ana\"}]}") as ServerMessage.Presence
        assertTrue(legacy.peers.single().online)
    }

    @Test
    fun helloOwnerKeyRoundTrip() {
        val text = Messages.hello(10, "Ana", "123456", "abcDEF123456")
        assertTrue(text.contains("\"ownerKey\":\"abcDEF123456\""))
        val parsed = Messages.parseClientMessage(text) as ClientMessage.Hello
        assertEquals("abcDEF123456", parsed.ownerKey)
        val noKey = Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1,\"id\":1,\"name\":\"A\",\"room\":\"123456\"}") as ClientMessage.Hello
        assertNull(noKey.ownerKey)
        val bad = Messages.parseClientMessage("{\"t\":\"hello\",\"v\":1,\"id\":1,\"name\":\"A\",\"room\":\"123456\",\"ownerKey\":\"x\"}") as ClientMessage.Hello
        assertNull(bad.ownerKey)
    }

    @Test
    fun ownerCommandsAndPresenceOwnerRoundTrip() {
        assertEquals("{\"t\":\"kick\",\"v\":1,\"target\":7}", Messages.kick(7))
        assertEquals("{\"t\":\"block\",\"v\":1,\"target\":7}", Messages.block(7))
        assertEquals("{\"t\":\"delete\",\"v\":1}", Messages.deleteRoom())
        assertEquals(ClientMessage.Kick(1, 7), Messages.parseClientMessage(Messages.kick(7)))
        assertEquals(ClientMessage.Block(1, 7), Messages.parseClientMessage(Messages.block(7)))
        assertEquals(ClientMessage.DeleteRoom(1), Messages.parseClientMessage(Messages.deleteRoom()))
        assertNull(Messages.parseClientMessage("{\"t\":\"kick\",\"v\":1,\"target\":0}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"block\",\"v\":2,\"target\":7}"))
        assertNull(Messages.parseClientMessage("{\"t\":\"delete\",\"v\":2}"))

        val peers = listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia"))
        val presenceText = Messages.presence(peers, ownerId = 1)
        assertEquals(ServerMessage.Presence(1, peers, 1), Messages.parseServerMessage(presenceText))
        assertEquals("Você foi bloqueado neste canal pelo proprietário.", Messages.errorMessageFor("blocked"))
        assertEquals("O canal foi encerrado pelo proprietário.", Messages.errorMessageFor("room_deleted"))
    }

    @Test
    fun generateUniqueRoomNeverRepeatsExistingCodes() {
        val used = mutableListOf("000000", "000001", "123456")
        val random = Random(42)
        repeat(25) {
            val code = Validation.generateUniqueRoom(used, random)
            assertTrue("Código inválido: $code", Validation.isValidRoom(code))
            assertFalse("Sala repetida: $code", code in used)
            used.add(code)
        }
    }

    @Test
    fun autoAnnounceCarriesOptionalRoom() {
        val announce = Discovery.buildAnnounce(
            port = 8989,
            name = "Ana",
            auto = true,
            node = "0123abcd",
            room = "123456",
        )
        assertTrue(announce.contains("\"room\":\"123456\""))
        val parsed = Discovery.parseAnnounce(announce, "192.168.0.10")!!
        assertEquals("123456", parsed.room)
        assertEquals("0123abcd", parsed.node)
        assertTrue(parsed.auto)

        // Sala inválida é omitida; modo manual não anuncia sala.
        assertFalse(Discovery.buildAnnounce(8989, "Ana", auto = true, room = "12ab56").contains("\"room\""))
        val manual = Discovery.buildAnnounce(8989, "Ana", auto = false, room = "123456")
        assertFalse(manual.contains("\"room\""))
        assertNull(Discovery.parseAnnounce(manual, "192.168.0.10")!!.room)
    }

    @Test
    fun serverMessagesRoundTrip() {
        val welcome = Messages.parseServerMessage(Messages.welcome(77, "123456"))
        assertEquals(ServerMessage.Welcome(1, 77, "123456"), welcome)
        assertEquals(ServerMessage.Welcome(1, 88, null), Messages.parseServerMessage(Messages.welcome(88)))

        val peers = listOf(PeerInfo(1, "Ana"), PeerInfo(2, "Bia \"Z\""))
        val presenceText = Messages.presence(peers)
        assertEquals(ServerMessage.Presence(1, peers), Messages.parseServerMessage(presenceText))

        assertEquals(ServerMessage.Busy(1), Messages.parseServerMessage(Messages.busy()))
        assertEquals(ServerMessage.Pong(1), Messages.parseServerMessage(Messages.pong()))
        assertEquals(
            ServerMessage.ErrorMsg(1, "bad_room", "Sala inválida"),
            Messages.parseServerMessage(Messages.error("bad_room", "Sala inválida")),
        )
        assertEquals(ServerMessage.Unknown, Messages.parseServerMessage("{\"t\":\"futuro\"}"))
    }

    @Test
    fun presenceSkipsInvalidAndDuplicatePeers() {
        val text = "{\"t\":\"presence\",\"v\":1,\"peers\":[{\"id\":1,\"name\":\"Ana\"},{\"id\":1,\"name\":\"Dup\"},{\"id\":0,\"name\":\"Zero\"},{\"id\":3,\"name\":\"  Bia\\n \"},{\"id\":4}]}"
        val msg = Messages.parseServerMessage(text) as ServerMessage.Presence
        assertEquals(listOf(PeerInfo(1, "Ana"), PeerInfo(3, "Bia"), PeerInfo(4, "Convidado")), msg.peers)
    }

    @Test
    fun errorMessagesAreFriendly() {
        assertEquals("Código de canal inválido.", Messages.errorMessageFor("bad_room"))
        assertEquals("Canal cheio (máximo 16 pessoas).", Messages.errorMessageFor("room_full"))
        assertEquals("Mensagem do servidor", Messages.errorMessageFor("outro", "Mensagem do servidor"))
        assertEquals("Não foi possível entrar no canal.", Messages.errorMessageFor("outro", ""))
    }

    @Test
    fun jsonEscapingAndParsing() {
        val original = mapOf(
            "texto" to "Olá \"mundo\" \\ linha\nnova",
            "numero" to 123,
            "negativo" to -45,
            "booleano" to true,
            "nada" to null,
            "lista" to listOf(1, "dois", false),
            "obj" to mapOf("k" to "v"),
        )
        val text = Json.stringify(original)
        @Suppress("UNCHECKED_CAST")
        val parsed = Json.parse(text) as Map<String, Any?>
        assertEquals("Olá \"mundo\" \\ linha\nnova", parsed["texto"])
        assertEquals(123L, parsed["numero"])
        assertEquals(-45L, parsed["negativo"])
        assertEquals(true, parsed["booleano"])
        assertNull(parsed["nada"])
        assertEquals(listOf(1L, "dois", false), parsed["lista"])
        assertEquals(mapOf("k" to "v"), parsed["obj"])
    }

    @Test
    fun jsonRejectsMalformedInput() {
        val invalid = listOf("", "{", "{\"a\":}", "{\"a\":1,}", "[1,2", "\"abc", "{\"a\":1} extra", "tru", "{\"a\":01x}")
        for (text in invalid) {
            var failed = false
            try {
                Json.parse(text)
            } catch (_: Exception) {
                failed = true
            }
            assertTrue("Deveria falhar: $text", failed)
        }
    }

    @Test
    fun nameValidation() {
        assertEquals("Ana", Validation.sanitizeName("  Ana  "))
        assertEquals("AnaBia", Validation.sanitizeName("Ana\u0000\u0007\nBia"))
        assertEquals("Convidado", Validation.sanitizeName(null))
        assertEquals("Convidado", Validation.sanitizeName("   \n\t "))
        assertEquals(24, Validation.sanitizeName("a".repeat(40)).length)
        assertEquals("Meu celular", Validation.sanitizeName("", 24, "Meu celular"))
        assertEquals("Bia", Validation.sanitizeName("Bia\u0001\u001F"))
    }

    @Test
    fun roomValidation() {
        assertTrue(Validation.isValidRoom("000000"))
        assertTrue(Validation.isValidRoom("123456"))
        assertFalse(Validation.isValidRoom("12345"))
        assertFalse(Validation.isValidRoom("1234567"))
        assertFalse(Validation.isValidRoom("12a456"))
        assertFalse(Validation.isValidRoom(" 123456"))
        assertFalse(Validation.isValidRoom(null))
        val room = Validation.generateRoom(Random(1))
        assertTrue(room, Validation.isValidRoom(room))
    }

    @Test
    fun idAllocationHandlesCollisionAndInvalidIds() {
        assertEquals(77, Validation.allocateId(77, emptySet(), Random(1)))
        val used = setOf(77, 88)
        val allocated = Validation.allocateId(77, used, Random(1))
        assertTrue(allocated in 1..65535)
        assertFalse(allocated in used)
        assertTrue(Validation.allocateId(null, used, Random(1)) !in used)
        assertTrue(Validation.allocateId(0, used, Random(1)) !in used)
        assertTrue(Validation.allocateId(-5, used, Random(1)) !in used)
        assertFalse(Validation.isValidId(0))
        assertFalse(Validation.isValidId(65536))
        assertTrue(Validation.isValidId(65535))
    }

    @Test
    fun serverUrlNormalization() {
        assertEquals("wss://radio.exemplo.com.br/ws", ServerUrl.normalize("https://radio.exemplo.com.br"))
        assertEquals("wss://radio.exemplo.com.br/ws", ServerUrl.normalize("radio.exemplo.com.br"))
        assertEquals("wss://radio.exemplo.com.br/ws", ServerUrl.normalize("wss://radio.exemplo.com.br"))
        assertEquals("wss://radio.exemplo.com.br/ws", ServerUrl.normalize("https://radio.exemplo.com.br/"))
        assertEquals("wss://radio.exemplo.com.br/ws", ServerUrl.normalize("  HTTPS://Radio.Exemplo.com.br  "))
        assertEquals("wss://radio.exemplo.com.br:8443/ws", ServerUrl.normalize("wss://radio.exemplo.com.br:8443"))
        assertEquals("wss://radio.exemplo.com.br/radio", ServerUrl.normalize("wss://radio.exemplo.com.br/radio"))
        assertEquals("wss://radio.exemplo.com.br/ws/", ServerUrl.normalize("https://radio.exemplo.com.br/ws/"))
        assertEquals("wss://host/custom/ws?a=1", ServerUrl.normalize("https://host/custom/ws?a=1"))
        // ws:// explícito e http:// em rede local são aceitos mesmo em release
        assertEquals("ws://192.168.0.10:8080/ws", ServerUrl.normalize("http://192.168.0.10:8080"))
        assertEquals("ws://localhost:8080/ws", ServerUrl.normalize("ws://localhost:8080"))
        assertEquals("ws://10.1.2.3/ws", ServerUrl.normalize("ws://10.1.2.3"))
        assertEquals("ws://172.16.0.5/ws", ServerUrl.normalize("ws://172.16.0.5"))
        assertEquals("ws://172.31.255.1/ws", ServerUrl.normalize("ws://172.31.255.1"))
        assertEquals("ws://127.0.0.1:8080/ws", ServerUrl.normalize("ws://127.0.0.1:8080"))
        assertEquals("ws://169.254.10.20/ws", ServerUrl.normalize("ws://169.254.10.20"))
        assertEquals("ws://aparelho.local:8080/ws", ServerUrl.normalize("ws://aparelho.local:8080"))
        assertEquals("ws://[::1]:8080/ws", ServerUrl.normalize("ws://[::1]:8080"))

        // ws:///http:// para host público: rejeitado em release, aceito em debug
        assertNull(ServerUrl.normalize("http://host/canal"))
        assertNull(ServerUrl.normalize("ws://radio.exemplo.com/ws"))
        assertNull(ServerUrl.normalize("ws://8.8.8.8/ws"))
        assertNull(ServerUrl.normalize("ws://172.32.0.1/ws"))
        assertNull(ServerUrl.normalize("ws://192.169.0.1/ws"))
        assertEquals(
            ServerUrl.ERROR_TLS,
            ServerUrl.check("ws://radio.exemplo.com/ws", allowPublicPlaintext = false).error,
        )
        assertEquals(
            "ws://host/canal",
            ServerUrl.normalize("http://host/canal", allowPublicPlaintext = true),
        )
        assertEquals(
            "ws://radio.exemplo.com/ws",
            ServerUrl.normalize("ws://radio.exemplo.com", allowPublicPlaintext = true),
        )
        // https continua virando wss mesmo em release/debug
        assertEquals("wss://radio.exemplo.com/ws", ServerUrl.normalize("https://radio.exemplo.com", allowPublicPlaintext = true))
        assertTrue(ServerUrl.isPlaintext("ws://192.168.0.10:8989/ws"))
        assertFalse(ServerUrl.isPlaintext("wss://radio.exemplo.com/ws"))
        assertTrue(ServerUrl.isLocalOrPrivateHost("192.168.1.2"))
        assertTrue(ServerUrl.isLocalOrPrivateHost("localhost"))
        assertFalse(ServerUrl.isLocalOrPrivateHost("exemplo.com"))
        // Prefixos IPv6 não podem liberar domínios públicos
        assertNull(ServerUrl.normalize("ws://fda.gov/ws"))
        assertNull(ServerUrl.normalize("ws://fdcloud.com/ws"))
        assertNull(ServerUrl.normalize("ws://fe80.example.com/ws"))
        assertEquals("ws://fda.gov/ws", ServerUrl.normalize("ws://fda.gov/ws", allowPublicPlaintext = true))
        assertTrue(ServerUrl.isLocalOrPrivateHost("[fe80::1]"))
        assertTrue(ServerUrl.isLocalOrPrivateHost("[fd12:3456::1]"))
        assertTrue(ServerUrl.isLocalOrPrivateHost("[fc00::1]"))
        assertFalse(ServerUrl.isLocalOrPrivateHost("fda.gov"))
        assertFalse(ServerUrl.isLocalOrPrivateHost("fdcloud.com"))
        assertFalse(ServerUrl.isLocalOrPrivateHost("fe80.example.com"))

        // inválidos
        assertNull(ServerUrl.normalize(null))
        assertNull(ServerUrl.normalize(""))
        assertNull(ServerUrl.normalize("   "))
        assertNull(ServerUrl.normalize("ftp://host"))
        assertNull(ServerUrl.normalize("wss://"))
        assertNull(ServerUrl.normalize("tem espaço.com"))
        assertNull(ServerUrl.normalize("wss://host:99999"))
        assertNull(ServerUrl.normalize("wss://host:abc"))
        assertNull(ServerUrl.normalize("wss://user:pass@host"))
    }

    @Test
    fun discoveryAnnounceRoundTrip() {
        val announce = Discovery.buildAnnounce(8989, "Celular da Ana")
        val parsed = Discovery.parseAnnounce(announce, "192.168.0.5")
        assertNotNull(parsed)
        assertEquals("Celular da Ana", parsed!!.name)
        assertEquals("192.168.0.5", parsed.host)
        assertEquals(8989, parsed.port)
        assertEquals("192.168.0.5:8989", parsed.key)

        assertNull(Discovery.parseAnnounce("{\"app\":\"outro\",\"v\":1,\"port\":8989,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":2,\"port\":8989,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"port\":0,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("lixo", "1.2.3.4"))
        // v e port precisam ser inteiros exatos
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1.9,\"port\":8989,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"port\":8989.9,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":\"1\",\"port\":8989,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"port\":\"8989\",\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"port\":8989,\"name\":\"X\"}", "1.2.3.4"))
        assertNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"name\":\"X\"}", "1.2.3.4"))
        // 8989.0 é um inteiro exato (Double integral) e continua aceito pela política de inteiro exato
        assertNotNull(Discovery.parseAnnounce("{\"app\":\"radinho\",\"v\":1,\"port\":8989.0,\"name\":\"X\"}", "1.2.3.4"))
    }

    @Test
    fun manualHostPortParsing() {
        assertEquals(Discovery.Address("192.168.0.10", 8989), Discovery.parseHostPort("192.168.0.10"))
        assertEquals(Discovery.Address("192.168.0.10", 9000), Discovery.parseHostPort(" 192.168.0.10:9000 "))
        assertEquals(Discovery.Address("meu-host.local", 8989), Discovery.parseHostPort("meu-host.local"))
        assertEquals(Discovery.Address("meu-host", 1234), Discovery.parseHostPort("meu-host:1234"))
        assertNull(Discovery.parseHostPort(""))
        assertNull(Discovery.parseHostPort("http://192.168.0.10"))
        assertNull(Discovery.parseHostPort("192.168.0.10:0"))
        assertNull(Discovery.parseHostPort("192.168.0.10:70000"))
        assertNull(Discovery.parseHostPort("192.168.0.10:"))
        assertNull(Discovery.parseHostPort("300.1.1.1"))
        assertNull(Discovery.parseHostPort("tem espaço"))
        assertNull(Discovery.parseHostPort("host..local"))
    }
}
