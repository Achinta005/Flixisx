package com.muxics.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningTrackerTest {
    private val track = Track("song", "Song", "Artist", "Album", 120, "", "audio/mpeg", 0, false)
    private val reports = mutableListOf<ListeningReport>()
    private val tracker = ListeningTracker { reports.add(it) }

    @Test fun pauseAndSpeedChangesKeepListeningTimeSeparateFromCompletion() {
        tracker.observe("owner", track, true, 120_000, 1f, 0)
        tracker.observe("owner", track, false, 120_000, 1f, 20_000)
        tracker.observe("owner", track, true, 120_000, 2f, 60_000)
        tracker.finish(80_000, switched = true)

        val report = reports.single()
        assertEquals(40.0, report.listenedSeconds, 0.0)
        assertEquals(0.5, report.completionRatio!!, 0.0)
        assertFalse(report.skipped)
    }

    @Test fun earlySwitchIsASkipAndReplayingTheSameSongStartsANewEvent() {
        tracker.observe("owner", track, true, 120_000, 1f, 0)
        tracker.finish(4_000, switched = true)
        tracker.observe("owner", track, true, 120_000, 1f, 5_000)
        tracker.finish(125_000)

        assertTrue(reports[0].skipped)
        assertFalse(reports[1].skipped)
        assertEquals(1.0, reports[1].completionRatio!!, 0.0)
        assertNotEquals(reports[0].eventId, reports[1].eventId)
    }

    @Test fun interruptionsAreNotSkipsAndUnknownDurationOmitsCompletion() {
        val unknown = track.copy(duration = 0)
        tracker.observe("owner", unknown, true, 0, 1f, 0)
        tracker.finish(1_000)
        assertTrue(reports.isEmpty())
        tracker.observe("owner", unknown, true, 0, 1f, 5_000)
        tracker.finish(10_000)
        assertFalse(reports.single().skipped)
        assertNull(reports.single().completionRatio)
    }
}
