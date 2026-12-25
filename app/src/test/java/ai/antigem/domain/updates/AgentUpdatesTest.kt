package ai.antigem.domain.updates

import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.updates.AgentUpdates.State
import org.junit.Assert.*
import org.junit.Test

class AgentUpdatesTest {
    @Test fun defaultsCheckOnFirstUseThenEveryThirtyDays() {
        val last = 42L
        val next = last + 30 * AgentUpdates.DAY
        assertTrue(AgentUpdates.DEFAULT_ENABLED)
        assertTrue(AgentUpdates.due(last, 0, AgentUpdates.DEFAULT_DAYS))
        assertFalse(AgentUpdates.due(next - 1, last, AgentUpdates.DEFAULT_DAYS))
        assertTrue(AgentUpdates.due(next, last, AgentUpdates.DEFAULT_DAYS))
    }

    @Test fun intervalStartsAtLastCheckAndRecoversFromClockRollback() {
        val last = 42L
        assertEquals(120_000L, AgentUpdates.START_DELAY)
        assertTrue(AgentUpdates.due(last, 0, 7))
        assertFalse(AgentUpdates.due(last + 7 * AgentUpdates.DAY - 1, last, 7))
        assertTrue(AgentUpdates.due(last + 7 * AgentUpdates.DAY, last, 7))
        assertTrue(AgentUpdates.due(last - 1, last, 7))
        assertFalse(AgentUpdates.due(last + 30 * AgentUpdates.DAY, last, 365))
    }

    @Test fun compareOnlyRecognizedReleasesWithoutDowngrading() {
        fun check(current: String, next: String) = AgentUpdates.release("versions", current, next).state
        assertEquals(State.AVAILABLE, check("v1.9.10", "1.10.0"))
        assertEquals(State.AVAILABLE, check("0.2.2-rc.5", "0.2.2-rc.10"))
        assertEquals(State.AVAILABLE, check("0.2.2-rc.5", "0.2.2"))
        assertEquals(State.CURRENT, check("0.2.2", "0.2.2-rc.5"))
        assertEquals(State.CURRENT, check("2.0.0", "1.99.99"))
        assertEquals(State.CURRENT, check("1.0.1+build", "1.0.1"))
        assertEquals(State.FAILED, check("unknown", "1.0.1"))
        assertEquals(State.FAILED, check("1.0.0", ""))
    }

    @Test fun skipAppliesToOneVersionAndOnlyToAutomaticChecks() {
        val offer = AgentUpdates.release("versions", "1.0.0", "1.0.1")
        assertFalse(AgentUpdates.shouldOffer(offer, true, "1.0.1"))
        assertTrue(AgentUpdates.shouldOffer(offer, true, "1.0.0"))
        assertTrue(AgentUpdates.shouldOffer(offer, false, "1.0.1"))
        for (state in listOf("absent", "external", "cached", "failed", "old_bridge", "unexpected")) {
            assertFalse(AgentUpdates.shouldOffer(AgentUpdates.release(state), false, null))
        }
    }

    @Test fun packageRevisionsUseBridgeOrderingAndRestartComesLast() {
        assertEquals(State.AVAILABLE, AgentUpdates.release("package_update", "1.0.0-1", "1.0.0-2").state)
        assertEquals(State.FAILED, AgentUpdates.release("package_update").state)
        assertEquals(AgentKind.AGY, AgentUpdates.order.last())
        assertFalse(AgentKind.LOCAL in AgentUpdates.order)
    }
}
