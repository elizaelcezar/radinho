package app.radinho.ptt

import app.radinho.ptt.protocol.ServerChannelsParser
import app.radinho.ptt.protocol.ServerUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerChannelsTest {
    @Test
    fun endpointConvertsWebSocketOriginToHttp() {
        assertEquals(
            "https://radio.exemplo.com.br/channels?name=Elizael",
            ServerUrl.channelsEndpoint("wss://radio.exemplo.com.br/ws", "Elizael"),
        )
        assertEquals(
            "http://192.168.0.10:8080/channels?name=Ana",
            ServerUrl.channelsEndpoint("ws://192.168.0.10:8080/ws", "Ana"),
        )
        assertNull(ServerUrl.channelsEndpoint("wss://radio.exemplo.com.br/ws", "  "))
        assertNull(ServerUrl.httpEndpoint("", "/channels"))
    }

    @Test
    fun parserReadsValidRoomCodesOnly() {
        val text = """{"rooms":[{"code":"654321","owner":true},{"code":"abc"},{"code":"799070"},{"code":"654321"}]}"""
        assertEquals(listOf("654321", "799070"), ServerChannelsParser.parse(text))
        assertEquals(emptyList<String>(), ServerChannelsParser.parse("não é json"))
        assertEquals(emptyList<String>(), ServerChannelsParser.parse("{}"))
    }
}
