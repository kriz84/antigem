package ai.antigem.data.local.droidspaces

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuestWorkTest {
    private val guest = Droidspaces.Container(UbuntuGuest.NAME, 211)
    private val second = Droidspaces.Container("lab", 303, profile = GuestSystem.TRIXIE)
    private val tracker = GuestWorkTracker()

    @Test fun onlyLiveWorkForThisGuestAndPidCounts() {
        val work = GuestWork.Kind.entries.map { GuestWork(guest, it) } +
            GuestWork(guest, GuestWork.Kind.TERMINAL, GuestAgent.CODEX)
        val other = GuestWork(second, GuestWork.Kind.RUN)
        (work + other).forEach { task -> tracker.launch(task) { assertTrue(task in tracker.active.value) } }
        val same = guest.copy(os = "Ubuntu", profile = GuestSystem.NOBLE)
        assertEquals(work.toSet(), tracker.active.value.forGuest(same))
        assertEquals(listOf(GuestAgent.CODEX), work.mapNotNull { it.agent })
        assertTrue(tracker.active.value.forGuest(guest.copy(name = "other")).isEmpty())
        assertTrue(tracker.active.value.forGuest(guest.copy(pid = 222)).isEmpty())
        assertTrue(tracker.active.value.forGuest(guest.copy(pid = null)).isEmpty())
        work.forEach(tracker::finished)
        assertEquals(setOf(other), tracker.active.value)
    }

    @Test fun replacedRunInvalidatesReviewEvenWhenCountsMatch() = runBlocking {
        val first = GuestWork(guest, GuestWork.Kind.RUN)
        val next = GuestWork(guest, GuestWork.Kind.RUN)
        tracker.launch(first) {}
        val shown = tracker.active.value
        tracker.finished(first)
        tracker.launch(next) {}
        tracker.finished(first)
        val stale = runCatching { tracker.stopping(guest, shown) { fail("unexpected stop") } }.exceptionOrNull()
        assertEquals(Droidspaces.Problem.WORK_CHANGED, (stale as Droidspaces.Failure).problem)
        assertEquals(setOf(next), tracker.active.value)
        tracker.stopping(guest, setOf(next)) {}
    }

    @Test fun stopExcludesNewWorkOnlyForItsGuestAndReleasesOnCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stop = launch {
            tracker.stopping(guest, emptySet()) {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        val install = GuestWork(guest, GuestWork.Kind.INSTALL)
        try {
            assertThrows(Droidspaces.Failure::class.java) { tracker.requireAvailable(GuestWork.Instance(guest)) }
            tracker.requireAvailable(GuestWork.Instance(second))
            tracker.requireAvailable(GuestWork.Instance(guest.copy(pid = 222)))
            val busy = runCatching { tracker.launch(install) { fail("unexpected PTY") } }.exceptionOrNull()
            assertEquals(Droidspaces.Problem.IN_USE, (busy as Droidspaces.Failure).problem)
            val duplicate = runCatching { tracker.stopping(guest, emptySet()) { fail() } }.exceptionOrNull()
            assertEquals(Droidspaces.Problem.IN_USE, (duplicate as Droidspaces.Failure).problem)
            tracker.launch(GuestWork(second, GuestWork.Kind.RUN)) {}
            assertFalse(install in tracker.active.value)
        } finally {
            stop.cancelAndJoin()
        }
        tracker.launch(install) {}
        assertTrue(install in tracker.active.value)
    }

    @Test fun failedLaunchAndFailedStopReleaseTheGuest() = runBlocking {
        val task = GuestWork(guest, GuestWork.Kind.SERVICE)
        assertTrue(runCatching { tracker.launch(task) { error("spawn") } }.isFailure)
        assertTrue(tracker.active.value.isEmpty())
        assertTrue(runCatching { tracker.stopping(guest, emptySet()) { error("engine") } }.isFailure)
        tracker.launch(task) {}
        tracker.finished(task)
        tracker.stopping(guest, emptySet()) {}
    }

    @Test fun aSlowShutdownDoesNotLockTheOtherGuestOrItsIde() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val slow = stopClient { _, _ ->
            entered.complete(Unit)
            awaitCancellation()
        }
        val stop = launch { slow.stop(guest, emptyReview(guest)) }
        try {
            kotlinx.coroutines.withTimeout(5_000) {
                entered.await()
                assertThrows(Droidspaces.Failure::class.java) {
                    GuestWorkTracker.live.requireAvailable(GuestWork.Instance(guest))
                }
                GuestWorkTracker.live.requireAvailable(GuestWork.Instance(second))
                stopClient { _, _ -> "" }.stop(second, emptyReview(second))
            }
        } finally {
            stop.cancelAndJoin()
        }
        GuestWorkTracker.live.requireAvailable(GuestWork.Instance(guest))
    }

    @Test fun unreviewedWorkNeverReachesTheStopCommand() = runBlocking {
        val calls = mutableListOf<String>()
        val client = stopClient { command, _ -> calls += command; "" }
        val agent = GuestWork(guest, GuestWork.Kind.TERMINAL, GuestAgent.CODEX)
        GuestWorkTracker.live.launch(agent) {}
        try {
            val error = runCatching { client.stop(guest, emptyReview(guest)) }.exceptionOrNull()
            assertEquals(Droidspaces.Problem.WORK_CHANGED, (error as Droidspaces.Failure).problem)
            assertTrue(calls.isEmpty())
            client.stop(second, emptyReview(second))
            client.stop(guest, emptyReview(guest), setOf(agent))
            assertEquals(2, calls.size)
            assertTrue(calls.first().contains("--name='lab' stop"))
            assertTrue(calls.last().contains("= '211'"))
            assertTrue(calls.last().contains("--name='ubuntu-2404' stop"))
        } finally {
            GuestWorkTracker.live.finished(agent)
        }
    }
}
