package com.aegiscope.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.celzero.firestack.backend.Backend
import com.celzero.firestack.backend.DNSOpts
import com.celzero.firestack.backend.DNSSummary
import com.celzero.firestack.backend.DomainOpts
import com.celzero.firestack.backend.ServerSummary
import com.celzero.firestack.backend.Tab
import com.celzero.firestack.intra.Bridge
import com.celzero.firestack.intra.FlowSummary
import com.celzero.firestack.intra.Mark
import com.celzero.firestack.intra.PreMark
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Firestack callback bridge for selected-app monitoring.
 * Firestack owns forwarding; this bridge observes flow and DNS callbacks.
 */
class AegiscopeFirestackBridge(
    private val vpnService: VpnService,
    private val selectedPackages: Set<String>,
    private val iocMatcher: LocalIocMatcher,
    private val onForwardingError: (String) -> Unit = {}
) : Bridge {
    private val connectivity = vpnService.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val ownerResolver = FlowOwnerResolver(vpnService)
    // Indexed local databases; no per-flow geolocation network requests.
    private val ipIntelLookup = IpIntelLookup(vpnService)
    private val activeFlows = ConcurrentHashMap<String, NetworkObservationEvent>()
    private val packageCache = ConcurrentHashMap<Int, List<String>>()
    private val forwardingErrorReported = AtomicBoolean(false)
    private val bind4Count = AtomicLong()
    private val bind6Count = AtomicLong()
    private val protectCount = AtomicLong()
    private val flowCount = AtomicLong()
    private val tcpFlowCount = AtomicLong()
    private val udpFlowCount = AtomicLong()
    private val inflowCount = AtomicLong()
    private val dnsQueryCount = AtomicLong()
    private val dnsResponseCount = AtomicLong()
    private val tcpUidResolvedCount = AtomicLong()
    private val tcpUidUnresolvedCount = AtomicLong()
    private val udpUidResolvedCount = AtomicLong()
    private val udpUidUnresolvedCount = AtomicLong()
    @Volatile private var callbacksActive = true
    @Volatile private var privateDnsActive = false

    fun callbackSummary(): String =
        "bind4=${bind4Count.get()} bind6=${bind6Count.get()} protect=${protectCount.get()} " +
            "flow=${flowCount.get()} tcp_flow=${tcpFlowCount.get()} udp_flow=${udpFlowCount.get()} " +
            "inflow=${inflowCount.get()} dns_query=${dnsQueryCount.get()} dns_response=${dnsResponseCount.get()} " +
            "tcp_uid_resolved=${tcpUidResolvedCount.get()} tcp_uid_unresolved=${tcpUidUnresolvedCount.get()} " +
            "udp_uid_resolved=${udpUidResolvedCount.get()} udp_uid_unresolved=${udpUidUnresolvedCount.get()}"

    /**
     * Called only after Firestack reports that its underlying netstack is disabled.
     * Synchronization waits for any callback already in progress and prevents later
     * callbacks from touching diagnostics, event state, or Android networking APIs.
     */
    @Synchronized
    fun deactivate() {
        callbacksActive = false
        runCatching { ipIntelLookup.close() }
    }

    @Synchronized
    override fun bind4(who: String, addrPort: String, fid: Long) {
        if (callbacksActive) {
            bind4Count.incrementAndGet()
            bindToActiveNetwork(fid)
        }
    }

    @Synchronized
    override fun bind6(who: String, addrPort: String, fid: Long) {
        if (callbacksActive) {
            bind6Count.incrementAndGet()
            bindToActiveNetwork(fid)
        }
    }

    @Synchronized
    override fun protect(who: String?, fd: Long) {
        if (!callbacksActive) return
        protectCount.incrementAndGet()
        try {
            val protected = vpnService.protect(fd.toInt())
            if (!protected) MonitorDiagnostics.record(vpnService, "socket_protect=failed")
        } catch (error: Exception) {
            MonitorDiagnostics.record(vpnService, "socket_protect=exception type=${error.javaClass.simpleName}")
            // Binding to an explicit non-VPN Network below is still attempted. If that
            // also fails, the bridge raises a forwarding error and the service stops VPN.
        }
    }

    /**
     * activeNetwork points at Aegiscope's VPN after establish(). Binding Firestack's
     * own outbound sockets to that network can feed them back into the TUN and stall
     * every monitored app. Select a connected non-VPN network instead.
     */
    fun isUnderlyingPrivateDnsActive(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val network = underlyingNetwork() ?: return false
        return connectivity.getLinkProperties(network)?.isPrivateDnsActive == true
    }

    fun setPrivateDnsActive(active: Boolean) {
        privateDnsActive = active
    }

    fun underlyingDnsServers(): List<String> {
        val network = underlyingNetwork() ?: return emptyList()
        return connectivity.getLinkProperties(network)?.dnsServers.orEmpty()
            .mapNotNull { it.hostAddress }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun isUsableUnderlying(network: Network): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        return !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun underlyingNetwork(): Network? {
        // The active default network must win. Preferring any validated Wi-Fi network
        // can bind protected sockets to a non-default/stale network when cellular is active.
        val active = connectivity.activeNetwork
        if (active != null && isUsableUnderlying(active)) {
            // Avoid per-socket diagnostic writes on the forwarding hot path.
            return active
        }
        return connectivity.allNetworks
            .filter(::isUsableUnderlying)
            .mapNotNull { network ->
                connectivity.getNetworkCapabilities(network)?.let { network to it }
            }
            .maxByOrNull { (_, capabilities) ->
                (if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 100 else 0) +
                    (if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) 10 else 0) +
                    (if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) 5 else 0)
            }
            ?.first
    }

    private fun bindToActiveNetwork(fd: Long) {
        // Protect first to prevent a routing loop. If explicit Network binding fails,
        // a successfully protected socket can still use Android's default underlay.
        val protected = try {
            vpnService.protect(fd.toInt()).also {
                if (!it) MonitorDiagnostics.record(vpnService, "socket_protect=failed")
            }
        } catch (error: Exception) {
            MonitorDiagnostics.record(vpnService, "socket_protect=exception type=${error.javaClass.simpleName}")
            false
        }
        val network = underlyingNetwork()
        if (network == null) {
            MonitorDiagnostics.record(vpnService, "upstream_network=unavailable protected=$protected")
            if (!protected) reportForwardingError("No usable underlying network or protected socket is available for monitor forwarding.")
            return
        }
        var descriptor: ParcelFileDescriptor? = null
        try {
            descriptor = ParcelFileDescriptor.fromFd(fd.toInt())
            network.bindSocket(descriptor.fileDescriptor)
            // Successful binds are counted and summarized at shutdown; do not write per socket.
        } catch (error: Exception) {
            MonitorDiagnostics.record(vpnService, "upstream_socket_bind=failed type=${error.javaClass.simpleName} protected=$protected")
            if (!protected) {
                reportForwardingError("Both socket protection and explicit network binding failed (${error.javaClass.simpleName}).")
            }
            // A protected socket remains routed outside the VPN even if explicit
            // Network binding fails, so do not unnecessarily interrupt that flow.
        } finally {
            try { descriptor?.close() } catch (_: Exception) {}
        }
    }

    private fun reportForwardingError(message: String) {
        if (forwardingErrorReported.compareAndSet(false, true)) onForwardingError(message)
    }

    @Synchronized
    override fun preflow(protocol: Int, uid: Int, cid: String, src: String?, dst: String?): PreMark {
        if (!callbacksActive) return PreMark().apply { this.uid = "-1"; isUidSelf = false }
        val resolvedUid = if (uid >= 0) uid else resolveUid(protocol, src, dst) ?: -1
        return PreMark().apply {
            this.uid = resolvedUid.toString()
            this.isUidSelf = false
        }
    }

    @Synchronized
    override fun flow(
        protocol: Int, uid: Int, cid: String, src: String?, dst: String?,
        realIps: String?, domains: String?, probableDomains: String?,
        blocklists: String?, isAlg: Boolean
    ): Mark {
        if (!callbacksActive) return Mark().apply {
            pidcsv = Backend.Exit
            this.cid = cid
            this.uid = uid.toString()
        }
        flowCount.incrementAndGet()
        when (protocol) {
            6 -> tcpFlowCount.incrementAndGet()
            17 -> udpFlowCount.incrementAndGet()
        }
        val endpoint = parseEndpoint(dst)
        val uidValue = uid.takeIf { it >= 0 }
        when (protocol) {
            6 -> if (uidValue != null) tcpUidResolvedCount.incrementAndGet() else tcpUidUnresolvedCount.incrementAndGet()
            17 -> if (uidValue != null) udpUidResolvedCount.incrementAndGet() else udpUidUnresolvedCount.incrementAndGet()
        }
        // Never attribute an unresolved flow to every selected app. That creates
        // false cross-app activity when multiple applications are monitored.
        val packages = if (uidValue != null) packagesForUid(uidValue) else emptyList()
        val knownDomains = csv(domains)
        val realAddresses = csv(realIps).filter(::looksLikeIp)
        val destinationIp = endpoint?.first?.takeIf(::looksLikeIp) ?: realAddresses.firstOrNull()
        val destinationIntel = destinationIp?.let(ipIntelLookup::lookup)
        val protocolName = when (protocol) {
            6 -> "TCP"
            17 -> "UDP"
            1, 58 -> "ICMP"
            else -> "IP($protocol)"
        }
        val event = NetworkObservationEvent(
            type = if (protocol == 17) NetworkEventType.DATAGRAM_OBSERVED else NetworkEventType.CONNECTION_ATTEMPT_OBSERVED,
            timestampEpochMillis = System.currentTimeMillis(),
            packageName = packages.singleOrNull(),
            packageNames = packages,
            uid = uidValue,
            attributionConfidence = when {
                uidValue == null -> AttributionConfidence.UNKNOWN
                packages.size > 1 -> AttributionConfidence.SHARED_UID
                else -> AttributionConfidence.EXACT_UID
            },
            protocol = protocolName,
            destinationIp = destinationIp,
            destinationPort = endpoint?.second,
            destinationCountryCode = destinationIntel?.countryCode,
            destinationCountryName = destinationIntel?.countryName,
            destinationRegion = destinationIntel?.region,
            destinationCity = destinationIntel?.city,
            destinationAsn = destinationIntel?.asn,
            destinationAsnOrganization = destinationIntel?.asnOrganization,
            answerIps = realAddresses,
            evidence = buildString {
                append("Firestack flow callback; route decision requested.")
                if (isAlg) append(" Destination uses an algorithmic address.")
                if (knownDomains.isNotEmpty()) append(" Domain correlation: ${knownDomains.joinToString()}.")
                if (probableDomains.orEmpty().isNotBlank()) append(" Probable domain hints: $probableDomains.")
                if (blocklists.orEmpty().isNotBlank()) append(" Resolver blocklist context: $blocklists.")
                if (packages.isEmpty()) append(" App identity is unresolved; no application has been assumed.")
            }
        )
        NetworkEventStore.add(event)
        if (protocol == 6 || protocol == 17) {
            activeFlows[cid] = event
            if (activeFlows.size > 4096) {
                val oldest = activeFlows.entries.minByOrNull { it.value.timestampEpochMillis }
                if (oldest != null) activeFlows.remove(oldest.key, oldest.value)
            }
        }
        knownDomains.forEach { matchDomain(it, event) }
        (realAddresses + listOfNotNull(destinationIp)).distinct().forEach { matchIp(it, event) }

        // Firestack only invokes its DNS resolver for flows marked Base when the
        // destination is the configured fake DNS endpoint. Marking every flow Exit
        // bypassed DNS interception and attempted to connect to 10.111.222.3:53.
        // Keep ordinary application traffic on the direct local Exit path.
        val route = if (isVpnDnsEndpoint(endpoint)) Backend.Base else Backend.Exit
        return Mark().apply {
            pidcsv = route
            this.cid = cid
            this.uid = uidValue?.toString() ?: "-1"
        }
    }

    @Synchronized
    override fun inflow(protocol: Int, recvdUid: Int, cid: String, src: String?, dst: String?): Mark =
        if (!callbacksActive) Mark().apply { pidcsv = Backend.Ingress; this.cid = cid; this.uid = recvdUid.toString() }
        else {
            inflowCount.incrementAndGet()
            Mark().apply {
                pidcsv = Backend.Ingress
                this.cid = cid
                this.uid = recvdUid.toString()
            }
        }

    @Synchronized
    override fun flowing(mark: Mark?) {}

    @Synchronized
    override fun postflow(summary: FlowSummary?) {
        if (!callbacksActive || summary == null) return
        val start = activeFlows.remove(summary.id) ?: return
        // Successful flow summaries are intentionally not written to disk. Keep
        // detailed local diagnostics focused on failed TCP establishment or an
        // explicit Firestack error so normal traffic does not cause per-flow I/O.
        if (summary.msg.orEmpty().isNotBlank() ||
            (summary.proto.equals("tcp", ignoreCase = true) && summary.rtt <= 0)
        ) {
            MonitorDiagnostics.record(
                vpnService,
                "flow_end_failed proto=${summary.proto} port=${start.destinationPort} " +
                    "ipv6=${start.destinationIp?.contains(':') == true} " +
                    "tx=${summary.tx} rx=${summary.rx} rtt=${summary.rtt} " +
                    "duration_ms=${summary.duration} error_present=${summary.msg.orEmpty().isNotBlank()}"
            )
        }
        if (summary.proto.equals("tcp", ignoreCase = true) && summary.rtt > 0) {
            NetworkEventStore.add(
                start.copy(
                    type = NetworkEventType.CONNECTION_ESTABLISHED,
                    timestampEpochMillis = System.currentTimeMillis(),
                    evidence = "Firestack reported a TCP SYN/ACK round-trip (${summary.rtt} ms); " +
                        "flow closed after ${summary.duration} ms, uploaded ${summary.tx} bytes, " +
                        "downloaded ${summary.rx} bytes. ${summary.msg}"
                )
            )
        }
    }

    @Synchronized
    override fun onPrequery(origin: String, fid: String, uid: String, domain: String, qtyp: Long): DomainOpts? = null

    @Synchronized
    override fun onQuery(origin: String, fid: String, uid: String, domain: String, qtyp: Long): DNSOpts {
        if (!callbacksActive) return DNSOpts().apply {
            this.uid = uid
            tidcsv = Backend.System
            noblock = true
        }
        dnsQueryCount.incrementAndGet()
        val uidValue = uid.toIntOrNull()?.takeIf { it >= 0 }
        val relatedFlow = activeFlows[fid]
        val effectiveUid = uidValue ?: relatedFlow?.uid
        val packages = if (uidValue != null) packagesForUid(uidValue) else relatedFlow?.packageNames.orEmpty()
        val confidence = when {
            uidValue != null -> AttributionConfidence.EXACT_UID
            relatedFlow != null -> relatedFlow.attributionConfidence
            else -> AttributionConfidence.UNKNOWN
        }
        val event = NetworkObservationEvent(
            type = NetworkEventType.DNS_QUERY_OBSERVED,
            timestampEpochMillis = System.currentTimeMillis(),
            packageName = packages.singleOrNull(),
            packageNames = packages,
            uid = effectiveUid,
            attributionConfidence = confidence,
            protocol = "DNS",
            dnsName = domain,
            dnsRecordType = qtyp.toInt(),
            evidence = "Firestack DNS query callback; origin=$origin, flow=$fid."
        )
        NetworkEventStore.add(event)
        matchDomain(domain, event)
        // Use the explicit Firestack System transport on ordinary networks.
        // Goos delegates to Android's OS resolver when Private DNS is active.
        return DNSOpts().apply {
            this.uid = uid
            this.tidcsv = if (privateDnsActive) Backend.Goos else Backend.System
            this.noblock = true
        }
    }

    @Synchronized
    override fun onUpstreamAnswer(
        id: String, fid: String, summary: DNSSummary, receivedOptions: DNSOpts, ipCsv: String
    ): DNSOpts = receivedOptions

    @Synchronized
    override fun onResponse(summary: DNSSummary?) {
        if (!callbacksActive || summary == null) return
        dnsResponseCount.incrementAndGet()
        if (summary.rCode != 0L || summary.status != 1) {
            // Never log query names or answers; record only failed resolver metadata.
            MonitorDiagnostics.record(
                vpnService,
                "dns_response_failed rcode=${summary.rCode} status=${summary.status} " +
                    "qtype=${summary.qType} answer_count=${csv(summary.rData).size}"
            )
        }
        val uidValue = summary.uid.toIntOrNull()?.takeIf { it >= 0 }
        val relatedFlow = activeFlows[summary.fid]
        val effectiveUid = uidValue ?: relatedFlow?.uid
        val packages = if (uidValue != null) packagesForUid(uidValue) else relatedFlow?.packageNames.orEmpty()
        val confidence = when {
            uidValue != null -> AttributionConfidence.EXACT_UID
            relatedFlow != null -> relatedFlow.attributionConfidence
            else -> AttributionConfidence.UNKNOWN
        }
        val answerIps = csv(summary.rData).filter(::looksLikeIp)
        val event = NetworkObservationEvent(
            type = NetworkEventType.DNS_RESPONSE_OBSERVED,
            timestampEpochMillis = System.currentTimeMillis(),
            packageName = packages.singleOrNull(),
            packageNames = packages,
            uid = effectiveUid,
            attributionConfidence = confidence,
            protocol = "DNS",
            dnsName = summary.qName,
            dnsRecordType = summary.qType.toInt(),
            answerIps = answerIps,
            evidence = "Firestack DNS response; server=${summary.server}, rcode=${summary.rCode}, " +
                "status=${summary.status}, latency=${summary.latency} s, cached=${summary.cached}."
        )
        NetworkEventStore.add(event)
        summary.qName.takeIf { it.isNotBlank() }?.let { matchDomain(it, event) }
        answerIps.forEach { matchIp(it, event) }
    }

    @Synchronized
    override fun svcRoute(
        sid: String, pid: String, network: String, sipport: String, dipport: String
    ): Tab = Tab().apply {
        this.block = false
    }

    override fun onSvcComplete(summary: ServerSummary) {}
    override fun onProxiesStopped() {}
    override fun onProxyAdded(id: String?, handle: String) {}
    override fun onProxyRemoved(id: String?, handle: String) {}
    override fun onProxyStopped(id: String?, handle: String) {}
    override fun onProxyUpdated(id: String, handle: String) {}
    override fun onDNSAdded(id: String?) {}
    override fun onDNSRemoved(id: String?) {}
    override fun onDNSStopped() {}

    private fun isVpnDnsEndpoint(endpoint: Pair<String, Int>?): Boolean {
        if (endpoint == null || endpoint.second != 53) return false
        return endpoint.first == "10.111.222.3"
    }

    private fun resolveUid(protocol: Int, src: String?, dst: String?): Int? {
        val local = parseEndpoint(src) ?: return null
        val remote = parseEndpoint(dst) ?: return null
        val transport = when (protocol) {
            6 -> IpTransport.TCP
            17 -> IpTransport.UDP
            else -> return null
        }
        return ownerResolver.resolve(transport, local.first, local.second, remote.first, remote.second).uid
    }

    private fun packagesForUid(uid: Int): List<String> {
        return packageCache.getOrPut(uid) {
            // A UID can be shared by multiple installed packages. Preserve the
            // complete package set so the UI can disclose that ambiguity.
            vpnService.packageManager.getPackagesForUid(uid)?.toList().orEmpty().sorted()
        }
    }

    private fun matchDomain(domain: String, source: NetworkObservationEvent) {
        val match = iocMatcher.matchDomain(domain) ?: return
        NetworkEventStore.add(source.copy(
            type = NetworkEventType.IOC_MATCH,
            timestampEpochMillis = System.currentTimeMillis(),
            indicatorType = IndicatorType.DOMAIN,
            indicatorValue = match.indicator.value,
            indicatorSource = match.indicator.source,
            evidence = "Exact local domain IOC match: ${match.indicator.value}; category=${match.indicator.category}; severity=${match.indicator.severity}."
        ))
    }

    private fun matchIp(address: String, source: NetworkObservationEvent) {
        val match = iocMatcher.matchIp(address) ?: return
        NetworkEventStore.add(source.copy(
            type = NetworkEventType.IOC_MATCH,
            timestampEpochMillis = System.currentTimeMillis(),
            indicatorType = match.indicator.type,
            indicatorValue = match.indicator.value,
            indicatorSource = match.indicator.source,
            evidence = "Exact local IP IOC match: ${match.indicator.value}; category=${match.indicator.category}; severity=${match.indicator.severity}."
        ))
    }

    private fun parseEndpoint(raw: String?): Pair<String, Int>? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val host: String
        val portText: String
        if (value.startsWith("[")) {
            val end = value.indexOf("]:")
            if (end <= 1) return null
            host = value.substring(1, end)
            portText = value.substring(end + 2)
        } else {
            val separator = value.lastIndexOf(':')
            if (separator <= 0) return null
            host = value.substring(0, separator)
            portText = value.substring(separator + 1)
        }
        val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (!looksLikeIp(host)) return null
        return host to port
    }

    private fun csv(value: String?): List<String> =
        value.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun looksLikeIp(value: String): Boolean =
        value.isNotBlank() && (value.contains(':') ||
            (value.all { it.isDigit() || it == '.' } && value.count { it == '.' } == 3))
}
