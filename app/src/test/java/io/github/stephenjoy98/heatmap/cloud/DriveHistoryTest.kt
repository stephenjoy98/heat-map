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

/** The history in Google Drive, with a folder and phones held in memory: nothing here reaches Drive or Firestore. */
class DriveHistoryTest {
    /** The app's folder as Drive keeps it: two files may have one name; later writes are newer. [failAfter] writes: cut off. */
    private class Folder : DriveFiles {
        val held = linkedMapOf<String, Triple<String, ByteArray, Int>>()
        var next = 1
        var clock = 0
        var failAfter = Int.MAX_VALUE
        fun names() = held.values.map { it.first }.sorted()
        fun put(name: String, bytes: ByteArray) { held["f${next++}"] = Triple(name, bytes, ++clock) }

        override suspend fun files() = held.entries.sortedByDescending { it.value.third }
            .map { (id, f) -> DriveFile(id, f.first, f.second.size.toLong(), null, "%08d".format(f.third), emptyMap()) }
        override suspend fun read(file: DriveFile) = held.getValue(file.id).second
        override suspend fun write(name: String, bytes: ByteArray, replaces: DriveFile?, properties: Map<String, String>): DriveFile {
            if (failAfter-- <= 0) throw IOException("cut off")
            val id = replaces?.id ?: "f${next++}"
            held[id] = Triple(name, bytes, ++clock)
            return DriveFile(id, name, bytes.size.toLong(), null, "%08d".format(clock), emptyMap())
        }
        override suspend fun delete(file: DriveFile) { held.remove(file.id) }
    }

    /** A phone: its days (day → dots' times), the days it changed and marked, and its settings. */
    private class Phone(val name: String) : BackupSource {
        val days = sortedMapOf<String, List<Long>>()
        val changed = mutableSetOf<String>()
        val marks = mutableSetOf<String>()
        var settings = "{\"from\":\"$name\"}"
        val levels = mutableListOf<Map<String, Any?>>()
        /** Called while a day is read, as if the person edited something meanwhile. */
        var whileReading: (String) -> Unit = {}

        fun record(day: String, vararg times: Long) { days[day] = (days[day].orEmpty() + times.toList()).sorted(); changed += day }
        override fun changedDays() = changed + marks
        override fun allDays() = days.keys + marks
        override fun marked() = marks.toSet()
        override fun unmark(days: Collection<String>) { marks -= days.toSet() }
        override fun mark(days: Collection<String>) { marks += days }
        override fun dayDocs(day: String): List<BackupDoc> {
            whileReading(day)
            val t = days[day] ?: return emptyList()
            return listOf(BackupDoc(day, mapOf("t" to t, "la" to t.map { 49.0 }, "lo" to t.map { -122.0 })))
        }
        override fun unknownDots(docs: List<BackupDoc>): Int {
            val mine = days.values.flatten().toSet()
            return docs.flatMap { (it.data["t"] as? List<*>).orEmpty() }.count { (it as Number).toLong() !in mine }
        }
        override fun extraDocs() = listOf(
            BackupDoc("settings", mapOf("json" to settings)), BackupDoc("levels", mapOf("levels" to levels.toList())),
        )
    }

    private val folder = Folder()
    private val history = DriveHistory(folder)

    private suspend fun times(day: String): List<Long>? =
        history.read().firstOrNull { it.id == day }?.let { d -> (d.data["t"] as List<*>).map { (it as Number).toLong() } }

    private suspend fun doc(id: String) = history.read().firstOrNull { it.id == id }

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

    @Test fun aBigMonthIsCutIntoPartsUnderTheLimitWithADayNeverSplit(): Unit = runBlocking {
        val docs = (1..12).flatMap { listOf(day("2026-12-%02d".format(it), 4000, it), day("2026-12-%02d_1".format(it), 4000, it + 50)) }
        val parts = DriveHistory.parts(docs.map { DriveHistory.encoded(it) }, limit = 300_000)
        assertTrue(parts.size > 1)
        val inParts = parts.map { p -> DriveHistory.decode(p).map { DriveHistory.groupOf(it.id) }.toSet() }
        // Every day in exactly one part.
        assertEquals(12, inParts.sumOf { it.size })
        // Every document once; their order inside a file is JSON's (the desktop org.json used here doesn't keep it).
        assertEquals(docs.map { it.id }.sorted(), parts.flatMap { DriveHistory.decode(it) }.map { it.id }.sorted())
    }

    @Test fun rewritingAMonthRemovesItsOldFilesAndLeavesOthersAlone(): Unit = runBlocking {
        val big = (1..12).map { day("2026-11-%02d".format(it), 4000, it) }
        DriveHistory.parts(big.map { DriveHistory.encoded(it) }, limit = 300_000).forEachIndexed { i, b ->
            folder.put(if (i == 0) "history-2026-11.json.gz" else "history-2026-11.${i + 1}.json.gz", b)
        }
        folder.put(DriveBackup.MOVED, "1".toByteArray())
        folder.put("notes.txt", "x".toByteArray())
        history.writeMonth("2026-11", sequenceOf(day("2026-11-01", 3)), folder.files())
        assertEquals(listOf("history-2026-11.json.gz", "moved", "notes.txt"), folder.names())
        assertEquals(listOf("2026-11-01"), history.read().map { it.id })
    }

    @Test fun theNewestFileWithADayWins(): Unit = runBlocking {
        folder.put("history-2026-10.json.gz", DriveHistory.file(listOf(day("2026-10-05", 2), day("2026-10-05_1", 2))))
        folder.put("history-2026-10.json.gz", DriveHistory.file(listOf(day("2026-10-05", 7))))
        // The whole day from the newer file: its older second part doesn't come back with it.
        assertEquals(listOf("2026-10-05"), history.read().map { it.id })
        assertEquals(7, DriveHistory.dotsIn(history.read().single()))
    }

    @Test fun twoPhonesInOneMonthKeepEachOthersDays(): Unit = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.record("2026-12-01", 1, 2, 3)
        history.write(a)
        b.record("2026-12-02", 10, 11)
        history.write(b, careful = true)
        a.changed.clear(); b.changed.clear()
        // Both ways round: each one's changed day replaces only that day.
        a.record("2026-12-01", 4)
        history.write(a)
        b.record("2026-12-02", 12)
        history.write(b)
        assertEquals(listOf(1L, 2, 3, 4), times("2026-12-01"))
        assertEquals(listOf(10L, 11, 12), times("2026-12-02"))
    }

    @Test fun aChangedDayThatIsNowEmptyLeavesTheFile(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-12-01", 1); a.record("2026-12-03", 3)
        history.write(a)
        a.changed.clear()
        a.days.remove("2026-12-03"); a.changed += "2026-12-03"
        history.write(a)
        assertNull(times("2026-12-03"))
        assertEquals(listOf(1L), times("2026-12-01"))
    }

    @Test fun aNewEmptyPhoneLeavesAFullDriveAsItIs(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-12-01", 1, 2, 3)
        a.levels += mapOf("a" to 7L, "d" to 1)
        history.write(a)
        val fresh = Phone("new")
        fresh.levels += mapOf("a" to 8L, "d" to 2)
        history.write(fresh, careful = true, ownsSettings = false)
        assertEquals(listOf(1L, 2, 3), times("2026-12-01"))
        assertEquals("{\"from\":\"a\"}", doc("settings")!!.data["json"])
        // Height answers are put together.
        assertEquals(setOf(7L, 8L), (doc("levels")!!.data["levels"] as List<*>).map { ((it as Map<*, *>)["a"] as Number).toLong() }.toSet())
    }

    @Test fun aCarefulPhoneKeepsDaysWithDotsItNeverHad(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-12-01", 1, 2, 3)
        history.write(a)
        val fresh = Phone("new")
        fresh.record("2026-12-01", 9)
        fresh.record("2026-12-02", 20)
        history.write(fresh, careful = true, ownsSettings = false)
        assertEquals(listOf(1L, 2, 3), times("2026-12-01"))
        assertEquals(listOf(20L), times("2026-12-02"))
    }

    @Test fun theMoveWritesTheOldBackupWithTheChangedDaysOnTopAndUnmarksNothing(): Unit = runBlocking {
        val old = listOf(day("2026-11-30", 4), BackupDoc("2026-12-01", mapOf("t" to listOf(1L, 2L))), BackupDoc("settings", mapOf("json" to "{}")))
        val a = Phone("a")
        a.record("2026-12-01", 1, 2, 5)
        a.marks += "2026-12-01"
        val written = history.write(a, base = old, clear = false)
        assertEquals(4, DriveHistory.dotsIn(doc("2026-11-30")!!))
        assertEquals(listOf(1L, 2, 5), times("2026-12-01"))
        assertEquals(setOf("2026-12-01"), a.marks)
        history.check(written)
        // A check that fails leaves the marks too, so the next backup to Firestore still sends the edited day.
        assertThrows(IOException::class.java) { runBlocking { history.check(written + ("2026-12-01" to 99)) } }
        assertEquals(setOf("2026-12-01"), a.marks)
    }

    @Test fun anEditWhileItsMonthIsWrittenStaysMarked(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-12-01", 1)
        a.marks += "2026-12-01"
        a.whileReading = { day -> a.marks += day }
        history.write(a)
        assertEquals(setOf("2026-12-01"), a.marks)
    }

    @Test fun aFailedWriteMarksItsDaysAgain(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-12-01", 1)
        a.marks += "2026-12-01"
        folder.failAfter = 0
        assertThrows(IOException::class.java) { runBlocking { history.write(a) } }
        assertEquals(setOf("2026-12-01"), a.marks)
    }

    @Test fun cutOffBetweenPartsEveryDayIsStillThere(): Unit = runBlocking {
        val big = (1..12).map { day("2026-11-%02d".format(it), 4000, it) }
        val parts = DriveHistory.parts(big.map { DriveHistory.encoded(it) }, limit = 300_000)
        assertTrue(parts.size > 2)
        parts.forEachIndexed { i, b -> folder.put(if (i == 0) "history-2026-11.json.gz" else "history-2026-11.${i + 1}.json.gz", b) }
        // The month again, with more dots on its first day; cut off after the first new part.
        val again = listOf(day("2026-11-01", 4001, 1)) + big.drop(1)
        folder.failAfter = 1
        val small = DriveHistory(folder, partBytes = 300_000)
        assertThrows(IOException::class.java) { runBlocking { small.writeMonth("2026-11", again.asSequence(), folder.files()) } }
        val back = history.read().associateBy { it.id }
        assertEquals(big.map { it.id }.toSet(), back.keys)
        assertEquals(4001, DriveHistory.dotsIn(back.getValue("2026-11-01")))
    }

    @Test fun afterTheBackupWasDeletedACarefulPhoneWritesEveryDayNotOnlyRecentOnes(): Unit = runBlocking {
        val a = Phone("a")
        a.days["2024-03-01"] = listOf(1L); a.days["2025-07-01"] = listOf(2L)
        // Its last backup was long ago: only today counts as changed, but Drive is empty now.
        a.record("2027-01-02", 3)
        history.write(a, careful = true)
        assertEquals(listOf(1L), times("2024-03-01"))
        assertEquals(listOf(2L), times("2025-07-01"))
        assertEquals(listOf(3L), times("2027-01-02"))
    }

    @Test fun aSecondMoveAfterAFailedOneTakesFirestoresNewerDays(): Unit = runBlocking {
        // The first try left half a day in Drive; this phone went on backing up to Firestore since.
        history.writeMonth("2026-12", sequenceOf(BackupDoc("2026-12-01", mapOf("t" to listOf(1L, 2L)))), folder.files())
        history.writeMonth("2026-11", sequenceOf(BackupDoc("2026-11-20", mapOf("t" to listOf(7L)))), folder.files())
        val firestore = listOf(BackupDoc("2026-12-01", mapOf("t" to listOf(1L, 2L, 3L, 4L))), BackupDoc("settings", mapOf("json" to "{}")))
        val a = Phone("a")
        a.days["2026-12-01"] = listOf(1L, 2L, 3L, 4L)
        history.write(a, base = DriveHistory.moveBase(firestore, history.read()), clear = false)
        assertEquals(listOf(1L, 2, 3, 4), times("2026-12-01"))
        // What only Drive has stays.
        assertEquals(listOf(7L), times("2026-11-20"))
    }

    @Test fun aDayMarkedAfterTheStartStaysMarked(): Unit = runBlocking {
        val a = Phone("a")
        a.record("2026-11-10", 1)
        a.record("2026-12-10", 2)
        // While November is written, a December day nobody changed before is edited.
        a.whileReading = { day -> if (day == "2026-11-10") a.marks += "2026-12-20" }
        history.write(a)
        assertEquals(setOf("2026-12-20"), a.marks)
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
