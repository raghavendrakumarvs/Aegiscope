package com.aegiscope.android

import org.junit.Assert.*
import org.junit.Test

class TcpFlowTrackerTest {
    @Test fun reportsAttemptThenEstablishedOnlyAfterHandshake() {
        val tracker = TcpFlowTracker()
        val syn = tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x02)
        val synAck = tcp("198.51.100.8", "10.0.0.2", 443, 41000, 0x12)
        val ack = tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x10)

        assertEquals(FlowObservationState.ATTEMPT,
            tracker.observe(syn, PacketDirection.OUTBOUND, 1000)?.state)
        assertNull(tracker.observe(synAck, PacketDirection.INBOUND, 1010))
        assertEquals(FlowObservationState.ESTABLISHED,
            tracker.observe(ack, PacketDirection.OUTBOUND, 1020)?.state)
    }

    @Test fun doesNotCallSynAloneEstablished() {
        val tracker = TcpFlowTracker()
        val syn = tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x02)
        assertEquals(FlowObservationState.ATTEMPT,
            tracker.observe(syn, PacketDirection.OUTBOUND, 1000)?.state)
        assertNull(tracker.observe(tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x10),
            PacketDirection.OUTBOUND, 1020))
    }

    @Test fun expiresHalfOpenFlowsAndDoesNotReportLateHandshake() {
        val tracker = TcpFlowTracker(expiryMillis = 100)
        tracker.observe(tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x02), PacketDirection.OUTBOUND, 1000)
        tracker.observe(tcp("198.51.100.8", "10.0.0.2", 443, 41000, 0x12), PacketDirection.INBOUND, 1200)
        assertNull(tracker.observe(tcp("10.0.0.2", "198.51.100.8", 41000, 443, 0x10),
            PacketDirection.OUTBOUND, 1210))
    }

    private fun tcp(src: String, dst: String, srcPort: Int, dstPort: Int, flags: Int): IpPacketMetadata =
        IpPacketMetadata(4, src, dst, IpTransport.TCP, srcPort, dstPort, flags, 40, 0, false)
}
