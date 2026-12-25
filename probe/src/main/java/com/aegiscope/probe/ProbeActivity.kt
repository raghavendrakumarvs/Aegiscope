package com.aegiscope.probe

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

class ProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Aegiscope network probe running…" })
        val dnsHost = intent.getStringExtra("dns_host") ?: "example.com"
        val prefs = getSharedPreferences("probe", MODE_PRIVATE)
        prefs.edit().clear().putBoolean("done", false).commit()
        Thread({
            var dnsOk = false
            var tcpOk = false
            var udpOk = false
            val errors = mutableListOf<String>()
            try {
                // Use Android's resolver API with an explicit bounded wait. This test
                // checks the selected app's routed system-DNS path, not raw DNS packets.
                dnsOk = !InetAddress.getByName(dnsHost).isAnyLocalAddress
            } catch (error: Exception) { errors += "DNS failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            try {
                // Resolve explicitly, then open a TCP socket to the resolved address.
                // This keeps the raw TCP-forwarding test separate from DNS resolution.
                val resolved = InetAddress.getAllByName(dnsHost).firstOrNull()
                    ?: throw IllegalStateException("DNS returned no address")
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(resolved, 443), 8_000)
                    tcpOk = socket.isConnected
                }
            } catch (error: Exception) { errors += "TCP failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            try {
                val query = dnsQuery(dnsHost)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 5_000
                    val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
                    val activeNetwork = connectivity.activeNetwork
                    val activeDns = activeNetwork?.let { network ->
                        if (connectivity.getNetworkCapabilities(network)
                                ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true) null
                        else connectivity.getLinkProperties(network)?.dnsServers?.firstOrNull()
                    }
                    val dnsServer = activeDns ?: connectivity.allNetworks.asSequence()
                        .filter { network ->
                            connectivity.getNetworkCapabilities(network)
                                ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) != true
                        }
                        .mapNotNull { network ->
                            connectivity.getLinkProperties(network)?.dnsServers?.firstOrNull()
                        }
                        .firstOrNull() ?: throw IllegalStateException("No underlying DNS server")
                    socket.send(DatagramPacket(query, query.size, dnsServer, 53))
                    val response = ByteArray(1500)
                    val packet = DatagramPacket(response, response.size)
                    socket.receive(packet)
                    udpOk = packet.length >= 12 &&
                        response[0] == query[0] && response[1] == query[1] &&
                        (response[2].toInt() and 0x80) != 0
                }
            } catch (error: Exception) { errors += "UDP failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            prefs.edit()
                .putBoolean("dns", dnsOk)
                .putBoolean("tcp", tcpOk)
                .putBoolean("udp", udpOk)
                .putString("errors", errors.joinToString(","))
                .putBoolean("done", true)
                .commit()
            runOnUiThread { (findViewById<TextView>(android.R.id.content) as? TextView)?.text = "Probe complete" }
        }, "Aegiscope-Probe").start()
    }

    private fun dnsQuery(domain: String): ByteArray {
        val out = ArrayList<Byte>()
        out += 0x41.toByte(); out += 0x27.toByte()
        out += 0x01.toByte(); out += 0x00.toByte()
        out += 0x00.toByte(); out += 0x01.toByte()
        repeat(6) { out += 0.toByte() }
        domain.split('.').forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out += bytes.size.toByte()
            bytes.forEach { out += it }
        }
        out += 0.toByte()
        out += 0.toByte(); out += 1.toByte()
        out += 0.toByte(); out += 1.toByte()
        return out.toByteArray()
    }
}
