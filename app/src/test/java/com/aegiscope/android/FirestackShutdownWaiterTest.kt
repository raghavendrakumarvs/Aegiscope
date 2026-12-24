package com.aegiscope.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestackShutdownWaiterTest {
    @Test fun returnsImmediatelyWhenStackIsAlreadyDisabled() {
        var sleeps = 0
        val stopped = FirestackShutdownWaiter.awaitDisabled(
            isEnabled = { false },
            timeoutMs = 1_000,
            sleep = { sleeps++ }
        )
        assertTrue(stopped)
        assertTrue(sleeps == 0)
    }

    @Test fun waitsUntilUnderlyingStackBecomesDisabled() {
        var now = 0L
        var checks = 0
        val stopped = FirestackShutdownWaiter.awaitDisabled(
            isEnabled = { ++checks <= 3 },
            timeoutMs = 1_000,
            pollIntervalMs = 50,
            nowNanos = { now },
            sleep = { now += it * 1_000_000L }
        )
        assertTrue(stopped)
        assertTrue(checks >= 4)
    }

    @Test fun reportsTimeoutInsteadOfClaimingShutdown() {
        var now = 0L
        val stopped = FirestackShutdownWaiter.awaitDisabled(
            isEnabled = { true },
            timeoutMs = 100,
            pollIntervalMs = 50,
            nowNanos = { now },
            sleep = { now += it * 1_000_000L }
        )
        assertFalse(stopped)
    }

    @Test fun zeroTimeoutStillChecksCurrentStateOnce() {
        var checks = 0
        val stopped = FirestackShutdownWaiter.awaitDisabled(
            isEnabled = { ++checks == 1 },
            timeoutMs = 0,
            nowNanos = { 0L },
            sleep = {}
        )
        assertFalse(stopped)
        assertTrue(checks == 1)
    }
}
