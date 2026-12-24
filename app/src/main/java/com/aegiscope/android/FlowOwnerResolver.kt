package com.aegiscope.android

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import java.net.InetSocketAddress

data class FlowOwner(val uid: Int?, val confidence: AttributionConfidence)

/**
 * Best-effort Android socket-owner attribution for TCP/UDP tuples.
 * Android 10+ exposes this API; unsupported, denied or unresolved tuples
 * deliberately return UNKNOWN rather than guessing an application.
 */
class FlowOwnerResolver(context: Context) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun resolve(
        protocol: IpTransport,
        localAddress: String,
        localPort: Int,
        remoteAddress: String,
        remotePort: Int
    ): FlowOwner {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return FlowOwner(null, AttributionConfidence.UNKNOWN)
        val protocolNumber = when (protocol) {
            IpTransport.TCP -> 6
            IpTransport.UDP -> 17
            else -> return FlowOwner(null, AttributionConfidence.UNKNOWN)
        }
        return try {
            val uid = connectivity.getConnectionOwnerUid(
                protocolNumber,
                InetSocketAddress(localAddress, localPort),
                InetSocketAddress(remoteAddress, remotePort)
            )
            if (uid >= 0) FlowOwner(uid, AttributionConfidence.EXACT_UID)
            else FlowOwner(null, AttributionConfidence.UNKNOWN)
        } catch (_: SecurityException) {
            FlowOwner(null, AttributionConfidence.UNKNOWN)
        } catch (_: IllegalArgumentException) {
            FlowOwner(null, AttributionConfidence.UNKNOWN)
        } catch (_: UnsupportedOperationException) {
            FlowOwner(null, AttributionConfidence.UNKNOWN)
        }
    }
}
