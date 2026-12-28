package io.github.stephenjoy98.heatmap.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothingTest {
    /** Taxiing in Vancouver, no GPS until Calgary: both airports stay where they are, with one straight hop between. */
    @Test fun aLongHopKeepsItsEnds() {
        val lat = doubleArrayOf(49.190, 49.191, 49.192, 51.120, 51.121, 51.122)
        val lon = doubleArrayOf(-123.180, -123.181, -123.180, -114.010, -114.011, -114.010)
        val (la, lo) = Smoothing.smooth(lat, lon, 0, 6)
        assertEquals(la.size, lo.size)
        val hop = (1 until la.size).single { la[it] - la[it - 1] > 1 }
        assertEquals(49.192, la[hop - 1], 1e-9)
        assertEquals(51.120, la[hop], 1e-9)
        assertTrue(la.all { it < 49.193 || it > 51.119 })
    }
}
