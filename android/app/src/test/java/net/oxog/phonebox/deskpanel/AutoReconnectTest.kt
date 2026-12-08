package net.oxog.phonebox.deskpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reconnecting by itself: the jittered back-off, when and where to follow another computer, and the USB link edge. */
class AutoReconnectTest {
    @Test
    fun failureWaitsSpreadByAFifthEitherWayAndNoneByDefault() {
        assertEquals(8_000L, AgentStream.retryWait(false, null, 2, 2_000, 30_000, 60_000))
        assertEquals(6_400L, AgentStream.retryWait(false, null, 2, 2_000, 30_000, 60_000, jitter = 0.0))
        assertEquals(9_600L, AgentStream.retryWait(false, null, 2, 2_000, 30_000, 60_000, jitter = 1.0))
        assertEquals(36_000L, AgentStream.retryWait(false, null, 10, 2_000, 30_000, 60_000, jitter = 1.0)) // the cap, then ±20 %
        // an open connection and a refusal are not spread
        assertEquals(300L, AgentStream.retryWait(true, null, 0, 2_000, 30_000, 60_000, jitter = 1.0))
        assertEquals(60_000L, AgentStream.retryWait(false, 403, 0, 2_000, 30_000, 60_000, jitter = 0.0))
    }

    @Test
    fun onlyOtherComputersWithAutoConnectAreFollowed() {
        val ids = listOf("a", "b", "c")
        assertEquals(listOf("b", "c"), Failover.candidates(ids, "a", true) { true })
        assertEquals(listOf("c"), Failover.candidates(ids, "a", true) { it != "b" })
        assertEquals(emptyList<String>(), Failover.candidates(ids, "a", false) { true })
        assertEquals(emptyList<String>(), Failover.candidates(ids, null, true) { true })
    }

    @Test
    fun followingStartsAfterThirtySecondsWithoutAnAnswerThenAtMostEveryWait() {
        assertFalse(Failover.due(0L, 100_000, 0L, 30_000))               // the chosen computer answers
        assertFalse(Failover.due(80_000, 100_000, 0L, 30_000))           // 20 s without an answer
        assertTrue(Failover.due(70_000, 100_000, 0L, 30_000))            // 30 s
        assertFalse(Failover.due(10_000, 100_000, 90_000, 30_000))       // looked 10 s ago
        assertTrue(Failover.due(10_000, 100_000, 70_000, 30_000))
    }

    @Test
    fun followingWaitsAreSpreadAndOnlyAnAcceptedAnswerCounts() {
        assertEquals(24_000L, Failover.jittered(30_000, 0.0))
        assertEquals(36_000L, Failover.jittered(30_000, 1.0))
        assertEquals(36_000L, Failover.jittered(30_000, 7.0))
        assertTrue(Failover.accepted(200))
        assertTrue(Failover.accepted(404)) // a running agent without MQTT
        assertFalse(Failover.accepted(401))
        assertFalse(Failover.accepted(403))
        assertFalse(Failover.accepted(500))
    }

    @Test
    fun theUsbLinkIsUpWhenConnectedOrConfigured() {
        assertTrue(ConnectionEvents.usbLinkUp(connected = true, configured = false))
        assertTrue(ConnectionEvents.usbLinkUp(connected = false, configured = true))
        assertFalse(ConnectionEvents.usbLinkUp(connected = false, configured = false))
    }
}
