package io.github.stephenjoy98.heatmap.cloud

import io.github.stephenjoy98.common.drive.DriveBackup
import io.github.stephenjoy98.common.drive.DriveFile
import io.github.stephenjoy98.common.drive.DriveFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/** The history in Google Drive, with a folder held in memory: nothing here reaches Drive or Firestore. */
class DriveHistoryTest {
    /** The app's folder as Drive keeps it: two files may have one name; later writes are newer. */
    private class Folder : DriveFiles {
        val held = linkedMapOf<String, Triple<String, ByteArray, Int>>()
        var next = 1
        var clock = 0
        fun names() = held.values.map { it.first }.sorted()
        fun put(name: String, bytes: ByteArray) { held["f${next++}"] = Triple(name, bytes, ++clock) }

        override suspend fun files() = held.entries.sortedByDescending { it.value.third }
            .map { (id, f) -> DriveFile(id, f.first, f.second.size.toLong(), null, "%08d".format(f.third), emptyMap()) }
        override suspend fun read(file: DriveFile) = held.getValue(file.id).second
        override suspend fun write(name: String, bytes: ByteArray, replaces: DriveFile?, properties: Map<String, String>): DriveFile {
            val id = replaces?.id ?: "f${next++}"
            held[id] = Triple(name, bytes, ++clock)
            return DriveFile(id, name, bytes.size.toLong(), null, "%08d".format(clock), emptyMap())
        }
        override suspend fun delete(file: DriveFile) { held.remove(file.id) }
    }

    private val folder = Folder()
    private val history = DriveHistory(folder)

    private fun day(id: String, n: Int, seed: Int = 1): BackupDoc {
        val r = Random(seed)
        return BackupDoc(id, mapOf(
            "t" to List(n) { 1_767_000_000_000L + it * 1000L },
            "la" to List(n) { 49.0 + r.nextDouble() },
            "lo" to List(n) { -122.0 - r.nextDouble() },
            // A missing height is NaN in Firestore; Drive's JSON can't hold it.
            "al" to List(n) { if (it % 3 == 0) Double.NaN else 50.0 + it },
        ))
    }

    @Test fun aMonthComesBackAsItWasWritten(): Unit = runBlocking {
        val docs = listOf(day("2026-12-01", 5), BackupDoc("trips_2026-12-01", mapOf("trips" to listOf(mapOf("s" to 1L, "e" to 2L, "r" to true)))))
        history.writeMonth("2026-12", docs.asSequence(), folder.files())
        val back = history.read().associateBy { it.id }
        assertEquals(listOf("history-2026-12.json.gz"), folder.names())
        assertEquals(5, DriveHistory.dotsIn(back.getValue("2026-12-01")))
        val al = back.getValue("2026-12-01").data["al"] as List<*>
        // NaN comes back as null, in its place, so the heights after it don't shift.
        assertNull(al[0])
        assertEquals(51.0, (al[1] as Number).toDouble(), 0.0)
        val trip = (back.getValue("trips_2026-12-01").data["trips"] as List<*>)[0] as Map<*, *>
        assertEquals(true, trip["r"])
        assertEquals(2L, (trip["e"] as Number).toLong())
    }

    @Test fun aBigMonthIsCutIntoPartsUnderTheLimitAndReadAsOne(): Unit = runBlocking {
        val docs = (1..12).map { day("2026-12-%02d".format(it), 4000, it) }
        val parts = DriveHistory.parts(docs.map { DriveHistory.encoded(it) }, limit = 300_000)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.size <= 300_000 })
        // Every document once; their order inside a file is JSON's (the desktop org.json used here doesn't keep it).
        assertEquals(docs.map { it.id }, parts.flatMap { DriveHistory.decode(it) }.map { it.id }.sorted())
    }

    @Test fun rewritingAMonthRemovesPartsItNoLongerNeedsAndOlderCopies(): Unit = runBlocking {
        val big = (1..12).map { day("2026-11-%02d".format(it), 4000, it) }
        // Written in several parts before (a smaller limit stands in for a busy month).
        DriveHistory.parts(big.map { DriveHistory.encoded(it) }, limit = 300_000).forEachIndexed { i, b ->
            folder.put(if (i == 0) "history-2026-11.json.gz" else "history-2026-11.${i + 1}.json.gz", b)
        }
        // Drive can hold two files of one name, and files it doesn't know, which are left alone.
        folder.put("history-2026-11.json.gz", DriveHistory.file(listOf(day("2026-11-01", 1))))
        folder.put(DriveBackup.MOVED, "1".toByteArray())
        folder.put("notes.txt", "x".toByteArray())
        history.writeMonth("2026-11", sequenceOf(day("2026-11-01", 3)), folder.files())
        assertEquals(listOf("history-2026-11.json.gz", "moved", "notes.txt"), folder.names())
        assertEquals(listOf("2026-11-01"), history.read().map { it.id })
    }

    @Test fun theNewestOfTwoFilesWithOneNameWins(): Unit = runBlocking {
        folder.put("history-2026-10.json.gz", DriveHistory.file(listOf(day("2026-10-05", 2))))
        folder.put("history-2026-10.json.gz", DriveHistory.file(listOf(day("2026-10-05", 7))))
        assertEquals(7, DriveHistory.dotsIn(history.read().single()))
    }

    @Test fun otherMonthsAndTheExtraFileAreLeftAsTheyAre(): Unit = runBlocking {
        history.writeMonth("2026-09", sequenceOf(day("2026-09-01", 2)), folder.files())
        history.writeExtra(listOf(BackupDoc("settings", mapOf("json" to "{}")), BackupDoc("modes", mapOf("next" to 101))), folder.files())
        history.writeMonth("2026-10", sequenceOf(day("2026-10-01", 4)), folder.files())
        assertEquals(setOf("2026-09-01", "2026-10-01", "settings", "modes"), history.read().map { it.id }.toSet())
    }

    @Test fun theCheckFindsWhatIsMissingOrDifferent(): Unit = runBlocking {
        history.writeMonth("2026-12", sequenceOf(day("2026-12-01", 5)), folder.files())
        history.check(mapOf("2026-12-01" to 5))
        assertThrows(IOException::class.java) { runBlocking { history.check(mapOf("2026-12-01" to 6)) } }
        assertThrows(IOException::class.java) { runBlocking { history.check(mapOf("2026-12-02" to 1)) } }
    }

    @Test fun daysAndMonthsAreToldFromNames() {
        assertEquals("2026-12-30", DriveHistory.dayOf("trips_2026-12-30"))
        assertEquals("2026-12-30", DriveHistory.dayOf("2026-12-30_2"))
        assertNull(DriveHistory.dayOf("settings"))
        assertEquals("2026-12", DriveHistory.monthOf("history-2026-12.3.json.gz"))
        assertNull(DriveHistory.monthOf(DriveHistory.EXTRA))
        assertTrue(!DriveHistory.isOurs(DriveBackup.MOVED))
    }
}
