package app.radinho.ptt

import app.radinho.ptt.data.RoomBook
import app.radinho.ptt.data.SavedRoom
import app.radinho.ptt.ui.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomBookTest {
    @Test
    fun legacyCommaListDefaultsToAuto() {
        val rooms = RoomBook.parse("123456,654321")
        assertEquals(
            listOf(SavedRoom("123456", Mode.AUTO), SavedRoom("654321", Mode.AUTO)),
            rooms,
        )
    }

    @Test
    fun parseAndEncodeKeepModeAndDropInvalidDuplicates() {
        val parsed = RoomBook.parse("111111:INTERNET,222222:AUTO,111111:AUTO,abc,333333:WIFI")
        assertEquals(
            listOf(
                SavedRoom("111111", Mode.INTERNET),
                SavedRoom("222222", Mode.AUTO),
                SavedRoom("333333", Mode.WIFI),
            ),
            parsed,
        )
        val encoded = RoomBook.encode(parsed)
        assertEquals(parsed, RoomBook.parse(encoded))
    }

    @Test
    fun mergeMigratesLegacyActiveRoomsWithoutDuplicatesAndKeepsMode() {
        val saved = listOf(SavedRoom("123456", Mode.INTERNET))
        val legacy = listOf(
            SavedRoom("123456", Mode.AUTO),
            SavedRoom("654321", Mode.AUTO),
            SavedRoom("654321", Mode.INTERNET),
        )
        val merged = RoomBook.merge(saved, legacy)
        assertEquals(
            listOf(SavedRoom("123456", Mode.INTERNET), SavedRoom("654321", Mode.AUTO)),
            merged,
        )
    }

    @Test
    fun removeDropsOnlyTheDeletedChannel() {
        val rooms = listOf(SavedRoom("123456", Mode.AUTO), SavedRoom("654321", Mode.INTERNET))
        assertEquals(listOf(SavedRoom("654321", Mode.INTERNET)), RoomBook.remove(rooms, "123456"))
        assertEquals(rooms, RoomBook.remove(rooms, "999999"))
    }

    @Test
    fun addNeverCreatesDuplicateAndKeepsOriginalMode() {
        val initial = listOf(SavedRoom("123456", Mode.AUTO))
        val same = RoomBook.add(initial, SavedRoom("123456", Mode.INTERNET))
        assertEquals(initial, same)
        val added = RoomBook.add(same, SavedRoom("654321", Mode.INTERNET))
        assertEquals(2, added.size)
        assertEquals(listOf("123456", "654321"), added.map { it.code })
        assertEquals(Mode.AUTO, RoomBook.modeOf(added, "123456"))
        assertEquals(Mode.INTERNET, RoomBook.modeOf(added, "654321"))
        assertNull(RoomBook.modeOf(added, "999999"))
    }

    @Test
    fun addKeepsAtMostMaxRoomsEvictingOldest() {
        var rooms = emptyList<SavedRoom>()
        for (i in 0 until RoomBook.MAX + 2) {
            rooms = RoomBook.add(rooms, SavedRoom((100000 + i).toString(), Mode.AUTO))
        }
        assertEquals(RoomBook.MAX, rooms.size)
        assertEquals((100002..(100001 + RoomBook.MAX)).map { it.toString() }, rooms.map { it.code })
        assertTrue(rooms.none { it.code == "100000" || it.code == "100001" })
    }
}
