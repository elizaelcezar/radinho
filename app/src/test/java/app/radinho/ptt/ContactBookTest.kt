package app.radinho.ptt

import app.radinho.ptt.data.Contact
import app.radinho.ptt.data.ContactBook
import app.radinho.ptt.ui.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactBookTest {
    @Test
    fun encodeParseRoundTripAndSanitizes() {
        val list = listOf(
            Contact("Ana", "123456", Mode.INTERNET, 100L),
            Contact("Bia", null, Mode.AUTO, 200L),
        )
        assertEquals(list, ContactBook.parse(ContactBook.encode(list)))
        assertTrue(ContactBook.parse("inválido").isEmpty())
    }

    @Test
    fun upsertDeduplicatesByIgnoringSameChannelPresence() {
        val a = ContactBook.upsert(emptyList(), "Ana", "123456", Mode.INTERNET, 10L)
        assertEquals(1, a.size)
        // Mesmo canal/modo não altera nem reescreve.
        assertEquals(a, ContactBook.upsert(a, "Ana", "123456", Mode.INTERNET, 20L))
        // Canal novo move para o topo e atualiza timestamp.
        val b = ContactBook.upsert(a, "Ana", "654321", Mode.AUTO, 30L)
        assertEquals(Contact("Ana", "654321", Mode.AUTO, 30L), b.single())
        val c = ContactBook.upsert(b, "Bia", "654321", Mode.AUTO, 40L)
        assertEquals(listOf("Bia", "Ana"), c.map { it.name })
    }

    @Test
    fun capsAtFifty() {
        var list = emptyList<Contact>()
        for (i in 0 until 60) list = ContactBook.upsert(list, "P$i", "123456", Mode.INTERNET, i.toLong())
        assertEquals(ContactBook.MAX, list.size)
        assertEquals("P59", list.first().name)
    }
}
