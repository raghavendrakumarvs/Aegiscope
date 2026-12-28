package com.aegiscope.android

enum class PacketDirection { OUTBOUND, INBOUND }
enum class FlowObservationState { ATTEMPT, ESTABLISHED, DATAGRAM }

enum class NetworkEventType {
    DNS_QUERY_OBSERVED,
    DNS_RESPONSE_OBSERVED,
    CONNECTION_ATTEMPT_OBSERVED,
    CONNECTION_ESTABLISHED,
    DATAGRAM_OBSERVED,
    IOC_MATCH
}

enum class AttributionConfidence { EXACT_UID, SHARED_UID, UNKNOWN }

data class NetworkObservationEvent(
    val type: NetworkEventType,
    val timestampEpochMillis: Long,
    val packageName: String? = null,
    val packageNames: List<String> = emptyList(),
    val uid: Int? = null,
    val attributionConfidence: AttributionConfidence = AttributionConfidence.UNKNOWN,
    val protocol: String? = null,
    val destinationIp: String? = null,
    val destinationPort: Int? = null,
    val destinationCountryCode: String? = null,
    val destinationCountryName: String? = null,
    val destinationRegion: String? = null,
    val destinationCity: String? = null,
    val destinationAsn: Long? = null,
    val destinationAsnOrganization: String? = null,
    val dnsName: String? = null,
    val dnsRecordType: Int? = null,
    val answerIps: List<String> = emptyList(),
    val indicatorType: IndicatorType? = null,
    val indicatorValue: String? = null,
    val indicatorSource: String? = null,
    val evidence: String
)

data class FlowObservation(
    val state: FlowObservationState,
    val sourceIp: String,
    val sourcePort: Int,
    val destinationIp: String,
    val destinationPort: Int,
    val protocol: IpTransport,
    val observedAtEpochMillis: Long
)

/**
 * TCP handshake observer. It only reports ESTABLISHED after observing the
 * SYN -> SYN/ACK -> ACK sequence. An outbound SYN alone remains an attempt.
 * UDP is represented as a datagram, never as an established connection.
 *
 * The forwarding engine must feed both directions into this tracker. Packets
 * read from the Android TUN alone are insufficient to confirm a TCP handshake.
 */
class TcpFlowTracker(
    private val maxEntries: Int = 4096,
    private val expiryMillis: Long = 5 * 60 * 1000L
) {
    private data class FlowKey(
        val clientIp: String,
        val clientPort: Int,
        val serverIp: String,
        val serverPort: Int,
        val protocol: IpTransport
    )

    private data class FlowState(var synAckSeen: Boolean, var lastSeen: Long)

    private val flows = LinkedHashMap<FlowKey, FlowState>()

    @Synchronized
    fun observe(
        packet: IpPacketMetadata,
        direction: PacketDirection,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): FlowObservation? {
        val sourcePort = packet.sourcePort ?: return null
        val destinationPort = packet.destinationPort ?: return null
        if (packet.transport == IpTransport.UDP) {
            return FlowObservation(
                FlowObservationState.DATAGRAM,
                packet.sourceAddress, sourcePort, packet.destinationAddress, destinationPort,
                packet.transport, nowEpochMillis
            )
        }
        if (packet.transport != IpTransport.TCP) return null

        val flags = packet.tcpFlags ?: return null
        val key = if (direction == PacketDirection.OUTBOUND) {
            FlowKey(packet.sourceAddress, sourcePort, packet.destinationAddress, destinationPort, packet.transport)
        } else {
            FlowKey(packet.destinationAddress, destinationPort, packet.sourceAddress, sourcePort, packet.transport)
        }
        prune(nowEpochMillis)
        val syn = (flags and 0x02) != 0
        val ack = (flags and 0x10) != 0
        val rst = (flags and 0x04) != 0
        val state = flows[key]

        if (rst) {
            flows.remove(key)
            return null
        }

        if (direction == PacketDirection.OUTBOUND && syn && !ack) {
            flows[key] = FlowState(false, nowEpochMillis)
            trim()
            return FlowObservation(FlowObservationState.ATTEMPT,
                packet.sourceAddress, sourcePort, packet.destinationAddress, destinationPort,
                packet.transport, nowEpochMillis)
        }

        if (direction == PacketDirection.INBOUND && syn && ack && state != null) {
            state.synAckSeen = true
            state.lastSeen = nowEpochMillis
            return null
        }

        if (direction == PacketDirection.OUTBOUND && ack && !syn && state?.synAckSeen == true) {
            flows.remove(key)
            return FlowObservation(FlowObservationState.ESTABLISHED,
                packet.sourceAddress, sourcePort, packet.destinationAddress, destinationPort,
                packet.transport, nowEpochMillis)
        }

        if (state != null) state.lastSeen = nowEpochMillis
        return null
    }

    @Synchronized
    fun clear() = flows.clear()

    private fun prune(now: Long) {
        val iterator = flows.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value.lastSeen > expiryMillis) iterator.remove()
        }
    }

    private fun trim() {
        while (flows.size > maxEntries) {
            val iterator = flows.entries.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            } else break
        }
    }
}


/** Bounded in-memory journal. Persistence and user-controlled retention are a later milestone. */
object NetworkEventStore {
    private const val MAX_EVENTS = 2500
    private val lock = Any()
    private val events = ArrayDeque<NetworkObservationEvent>()

    fun add(event: NetworkObservationEvent) {
        synchronized(lock) {
            events.addLast(event)
            while (events.size > MAX_EVENTS) events.removeFirst()
        }
    }

    fun snapshot(limit: Int = 500): List<NetworkObservationEvent> =
        synchronized(lock) { events.toList().takeLast(limit.coerceIn(0, MAX_EVENTS)) }

    fun clear() {
        synchronized(lock) { events.clear() }
    }
}
