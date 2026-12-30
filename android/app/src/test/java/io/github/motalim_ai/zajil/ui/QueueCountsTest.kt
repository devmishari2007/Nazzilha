package io.github.motalim_ai.zajil.ui

import io.github.motalim_ai.zajil.downloads.Status
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.8.3: the queue card's نشط / منتظر / مكتمل counts. */
class QueueCountsTest {
    @Test
    fun counts_by_stage() {
        val counts = queueCounts(
            listOf(
                Status.Running, Status.Merging, Status.Publishing,
                Status.Queued, Status.Paused, Status.Interrupted,
                Status.Done, Status.Done,
                Status.Failed,
            ),
        )
        assertEquals(QueueCounts(active = 3, waiting = 3, done = 2), counts)
    }

    @Test
    fun an_empty_queue_is_all_zero() {
        assertEquals(QueueCounts(0, 0, 0), queueCounts(emptyList()))
    }
}
