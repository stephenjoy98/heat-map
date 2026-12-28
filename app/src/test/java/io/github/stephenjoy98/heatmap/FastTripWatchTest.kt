package io.github.stephenjoy98.heatmap

import com.google.android.gms.location.DetectedActivity
import io.github.stephenjoy98.heatmap.data.PowerProfile
import io.github.stephenjoy98.heatmap.tracking.AutoInterval
import io.github.stephenjoy98.heatmap.tracking.FastTripWatch
import io.github.stephenjoy98.heatmap.tracking.FastTripWatch.Event
import org.junit.Assert.assertEquals
import org.junit.Test

/** When the "What kind of trip is this?" pop-up asks, and when what was picked ends. */
class FastTripWatchTest {
    private val watch = FastTripWatch()
    private var time = 1_000_000L

    /** Goes [mps] for [seconds], a dot a second; returns what happened. */
    private fun go(mps: Double, seconds: Int, picked: Boolean = false, flying: Boolean = false): List<Event> =
        (1..seconds).map { time += 1_000; watch.step(time, mps, 1.0, picked, flying) }.filter { it != Event.NONE }

    @Test fun aFlightIsAskedAboutOnceAndEndsAfterLanding() {
        go(20.0, 300)
        val takeoff = time
        assertEquals(listOf(Event.ASK), go(240.0, 3_000))
        assertEquals(takeoff, watch.fastSince)
        assertEquals("still landing", emptyList<Event>(), go(70.0, 200, picked = true, flying = true))
        assertEquals(listOf(Event.OVER), go(8.0, 300, picked = true, flying = true).take(1))
        assertEquals("the next flight", listOf(Event.ASK), go(240.0, 100))
    }

    @Test fun aTrainKeepsItsModeBetweenStations() {
        assertEquals(listOf(Event.ASK), go(80.0, 300))
        assertEquals("slow stretch, then a station", emptyList<Event>(), go(30.0, 1_200, picked = true) + go(0.0, 240, picked = true) + go(80.0, 600, picked = true))
        assertEquals(listOf(Event.OVER), go(1.3, 400, picked = true).take(1))
    }

    @Test fun aDriveIsNeverAskedAbout() {
        // Motorway driving with a GPS wobble every minute.
        repeat(300) { assertEquals(emptyList<Event>(), go(33.0, 59) + go(70.0, 1)) }
    }

    @Test fun aFlightWithoutGpsIsNotAskedAboutAfterwards() {
        time += 14_400_000
        assertEquals(Event.NONE, watch.step(time, 3_300_000.0, 14_400.0, picked = false, flying = false))
    }

    @Test fun aPickSurvivingARestartStillEnds() =
        assertEquals(Event.OVER, go(8.0, 300, picked = true, flying = true).first())

    @Test fun fastTravelIsRecordedEverySecondInEveryProfile() = PowerProfile.entries.forEach {
        assertEquals(1, AutoInterval.choose(DetectedActivity.STILL, 250f, 0, it))
        assertEquals(1, AutoInterval.choose(-1, 80f, 0, it))
    }
}
