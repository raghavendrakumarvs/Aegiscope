package com.aegiscope.android

/**
 * Waits for Firestack's underlying TUN stack to become disabled after the
 * high-level tunnel has received Disconnect(). IsConnected() on the wrapper
 * can become false before the underlying netstack has finished teardown.
 *
 * Clock and sleep are injectable so timeout and delayed-shutdown behaviour
 * can be tested deterministically without Android or a real VPN.
 */
internal object FirestackShutdownWaiter {
    fun awaitDisabled(
        isEnabled: () -> Boolean,
        timeoutMs: Long,
        pollIntervalMs: Long = 50L,
        nowNanos: () -> Long = System::nanoTime,
        sleep: (Long) -> Unit = { Thread.sleep(it) }
    ): Boolean {
        require(timeoutMs >= 0L) { "timeoutMs must not be negative" }
        require(pollIntervalMs > 0L) { "pollIntervalMs must be positive" }

        val deadline = nowNanos() + timeoutMs * 1_000_000L
        while (isEnabled()) {
            val remainingNanos = deadline - nowNanos()
            if (remainingNanos <= 0L) return false
            val remainingMs = (remainingNanos + 999_999L) / 1_000_000L
            sleep(minOf(pollIntervalMs, remainingMs).coerceAtLeast(1L))
        }
        return true
    }
}
