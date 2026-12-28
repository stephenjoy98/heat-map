package io.github.stephenjoy98.heatmap.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which hops between dots are one route: drives, flights and fast trains are, GPS glitches aren't. */
class TrackRulesTest {
    private class Dot(val sec: Long, val lat: Double, val lon: Double)

    /** A dot [m] metres north of Vancouver's airport at [sec]. */
    private fun north(sec: Long, m: Double) = Dot(sec, 49.1947 + m / 111_195.0, -123.1792)

    private fun breaks(dots: List<Dot>, intervalMs: Int = 1_000) = (1 until dots.size).filter { i ->
        TrackRules.isBreakAt(i, dots.size, { dots[it].sec * 1000 }, { dots[it].lat }, { dots[it].lon }, { intervalMs })
    }

    private fun gap(minutes: Int, to: Dot, from: Dot = north(0, 0.0)) =
        TrackRules.isBreak(0, from.lat, from.lon, minutes * 60_000L, to.lat, to.lon, 5_000)

    private val toronto = Dot(0, 43.6777, -79.6248)

    @Test fun aFlightWithGpsIsOneRoute() {
        // Takes off, climbs and cruises at 250 m/s, a dot every 5 s.
        var m = 0.0
        val dots = (0..100L).map { i -> m += minOf(250.0, 30.0 + i * 8) * 5; north(i * 5, m) }
        assertEquals(emptyList<Int>(), breaks(dots, 5_000))
    }

    @Test fun aFastTrainIsOneRoute() = assertEquals(emptyList<Int>(), breaks((0..60L).map { north(it * 15, it * 15 * 85.0) }, 15_000))

    @Test fun aLoneLeapIsAGlitch() {
        // Walking, then 6 km away within 60 s, and walking there.
        val dots = (0..5L).map { north(it * 60, it * 60.0) } + (6..12L).map { north(it * 60, 6_300 + it * 60.0) }
        assertEquals(listOf(6), breaks(dots, 60_000))
    }

    @Test fun fasterThanAnyPlaneIsAGlitch() = assertTrue(TrackRules.isBreak(0, 49.0, -123.0, 5_000, 49.5, -123.0, 5_000))

    @Test fun aFlightWithoutGpsIsJoined() = assertFalse(gap(4 * 60 + 30, toronto))

    @Test fun notADriveOrADayLater() {
        assertTrue("100 km in an hour is a drive", gap(60, north(0, 100_000.0)))
        assertTrue("Toronto two days later", gap(48 * 60, toronto))
        assertTrue("Toronto in an hour", gap(60, toronto))
        assertTrue("20 km in 12 minutes is no flight", gap(12, north(0, 20_000.0)))
    }

    @Test fun aTunnelStillDoesNotBreakARoute() {
        assertFalse(gap(5, north(0, 6_000.0)))
        assertFalse("a fast train's", gap(5, north(0, 25_000.0)))
    }

    @Test fun theDateLineBreaks() = assertTrue(gap(60, Dot(0, 50.0, -175.0), Dot(0, 50.0, 178.0)))

    @Test fun flyingOverIsNotExploring() {
        assertTrue(TrackRules.isBreakOnGround(0, 49.0, -123.0, 5_000, 49.0 + 1_250 / 111_195.0, -123.0, 5_000))
        assertTrue(TrackRules.isBreakOnGround(0, 49.1947, -123.1792, 16_200_000, toronto.lat, toronto.lon, 5_000))
        assertFalse("driving is", TrackRules.isBreakOnGround(0, 49.0, -123.0, 5_000, 49.0 + 150 / 111_195.0, -123.0, 5_000))
    }

    @Test fun realSpeedNeedsProof() {
        assertTrue("GPS says so", TrackRules.isRealSpeed(250.0, 245.0, null))
        assertTrue("it goes on at the same pace", TrackRules.isRealSpeed(250.0, null, 240.0))
        assertTrue("though GPS says 0", TrackRules.isRealSpeed(250.0, 0.0, 240.0))
        assertFalse("nothing to go on", TrackRules.isRealSpeed(250.0, null, null))
        assertFalse("GPS says walking", TrackRules.isRealSpeed(250.0, 1.4, null))
        assertFalse("it stayed put after the leap", TrackRules.isRealSpeed(250.0, 1.4, 2.0))
        assertFalse("too fast for a plane", TrackRules.isRealSpeed(2_000.0, 2_000.0, 2_000.0))
    }

    @Test fun longDistancesFollowTheGlobe() {
        // Vancouver to London: 7,580 km.
        assertEquals(7_580.0, TrackRules.distanceMeters(49.1947, -123.1792, 51.4700, -0.4543) / 1000, 30.0)
        // Both formulas agree where one hands over to the other.
        assertEquals(1.0, TrackRules.distanceMeters(49.0, -123.0, 49.499, -122.501) / TrackRules.distanceMeters(49.0, -123.0, 49.501, -122.499), 0.01)
    }
}
