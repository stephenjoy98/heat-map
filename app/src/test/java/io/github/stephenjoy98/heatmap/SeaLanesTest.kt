package io.github.stephenjoy98.heatmap

import io.github.stephenjoy98.heatmap.data.TrackRules
import io.github.stephenjoy98.heatmap.roads.SeaLanes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Voyages with the signal lost on the way, on the bundled network. */
class SeaLanesTest {
    private val lanes = SeaLanes(File("src/main/assets/sea_lanes.bin").inputStream())

    private fun fill(vararg p: Double) =
        lanes.fill(DoubleArray(p.size / 2) { p[it * 2] }, DoubleArray(p.size / 2) { p[it * 2 + 1] })

    private fun km(l: DoubleArray) = (2 until l.size step 2).sumOf { TrackRules.distanceMeters(l[it - 2], l[it - 1], l[it], l[it + 1]) } / 1000

    private fun DoubleArray.passes(lat: Double, lon: Double, withinKm: Double) =
        (indices step 2).any { TrackRules.distanceMeters(this[it], this[it + 1], lat, lon) < withinKm * 1000 }

    @Test fun anAlaskaCruiseGoesUpTheInsidePassage() {
        val line = fill(49.29, -123.11, 58.30, -134.41)!!
        assertEquals("${km(line)} km", 1_450.0, km(line), 150.0)
        assertTrue("past Vancouver Island on the inside", line.passes(50.0, -124.8, 40.0))
    }

    @Test fun theMediterraneanToTheRedSeaGoesThroughSuez() {
        assertTrue(fill(37.94, 23.62, 27.2, 34.2)!!.passes(30.4, 32.35, 40.0))
    }

    @Test fun recordedDotsAreAllKept() {
        val line = fill(25.77, -80.17, 25.76, -80.12, 25.10, -77.35, 25.08, -77.34)!!
        assertEquals(listOf(25.77, -80.17, 25.76, -80.12), line.take(4))
        assertEquals(listOf(25.10, -77.35, 25.08, -77.34), line.takeLast(4))
    }

    @Test fun aLineWithoutSilencesIsLeftAlone() = assertNull(fill(48.40, -123.40, 48.35, -123.35, 48.30, -123.30))

    @Test fun placesFarFromTheSeaAreLeftAlone() = assertNull(fill(51.05, -114.07, 50.45, -104.62))

    @Test fun thePacificDoesNotCrossTheMap() {
        val line = fill(35.4, 139.8, 37.8, -122.5)
        if (line != null) assertTrue((3 until line.size step 2).all { kotlin.math.abs(line[it] - line[it - 2]) <= 180 })
    }

    @Test fun anAtlanticCrossingWorks() = assertNotNull(fill(50.89, -1.42, 40.70, -74.01))
}
