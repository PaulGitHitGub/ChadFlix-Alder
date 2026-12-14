package dev.alder

import java.util.concurrent.LinkedBlockingDeque
import org.junit.Assert.assertEquals
import org.junit.Test

class PosterQueueTest {
    private class Job(override val request: ImageVariant) : ImageJob {
        var deliveries = 0
        override fun run() { deliveries++ }
    }

    @Test fun selectedThenNearestNeighboursAheadOfOtherWork() {
        val row = List(5) { Job(ImageVariant("poster$it", 183, null)) }
        val stale = Job(row[2].request.copy())
        val other = Runnable {}
        val queue = LinkedBlockingDeque(listOf(stale, other) + row.reversed())
        promotePosters(queue, Array(row.size) { row[it].request }, 2)
        assertEquals(listOf(row[2], row[1], row[3], row[0], row[4], stale, other), queue.toList())
    }

    @Test fun pageRefreshAndReversalKeepEachPendingJobOnce() {
        val jobs = List(4) { Job(ImageVariant("poster$it", 183, null)) }
        val queue = LinkedBlockingDeque<Runnable>(jobs)
        val row = arrayOf(jobs[0].request, null, jobs[2].request, jobs[3].request)
        promotePosters(queue, row, 0)
        promotePosters(queue, row, 3)
        promotePosters(queue, row, 3)
        assertEquals(listOf(jobs[3], jobs[2], jobs[0], jobs[1]), queue.toList())
        while (queue.isNotEmpty()) queue.removeFirst().run()
        jobs.forEach { assertEquals(1, it.deliveries) }
    }

    @Test fun workerTakingAJobAfterTheScanPreventsResubmission() {
        val job = Job(ImageVariant("poster", 183, null))
        val queue = object : LinkedBlockingDeque<Runnable>() {
            override fun remove(element: Runnable?): Boolean {
                removeFirst().run() // Worker wins between the scan and removal.
                return super.remove(element)
            }
        }
        queue.add(job)
        promotePosters(queue, arrayOf(job.request), 0)
        assertEquals(0, queue.size)
        assertEquals(1, job.deliveries)
    }
}
