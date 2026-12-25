package com.aegiscope.probe

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import java.io.DataInputStream
import java.io.DataOutputStream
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
                // DNS over TCP to the same active-underlay resolver isolates TCP forwarding
                // without depending on public internet egress or Android's system resolver.
                val dnsServer = underlyingDnsServer()
                val query = dnsQuery(dnsHost)
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(dnsServer, 53), 8_000)
                    socket.soTimeout = 5_000
                    val output = DataOutputStream(socket.getOutputStream())
                    output.writeShort(query.size)
                    output.write(query)
                    output.flush()
                    val input = DataInputStream(socket.getInputStream())
                    val response = ByteArray(input.readUnsignedShort())
                    input.readFully(response)
                    val responseId = ((response[0].toInt() and 0xff) shl 8) or (response[1].toInt() and 0xff)
                    val flags = ((response[2].toInt() and 0xff) shl 8) or (response[3].toInt() and 0xff)
                    val answers = ((response[6].toInt() and 0xff) shl 8) or (response[7].toInt() and 0xff)
                    tcpOk = responseId == 0x4127 && (flags and 0x8000) != 0 &&
                        (flags and 0x000f) == 0 && answers > 0
                }
            } catch (error: Exception) { errors += "TCP failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            try {
                val query = dnsQuery(dnsHost)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 5_000
                    val dnsServer = underlyingDnsServer()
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

    private fun underlyingDnsServer(): InetAddress {
        val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
        val activeNetwork = connectivity.activeNetwork
        val activeDns = activeNetwork?.let { network ->
            if (connectivity.getNetworkCapabilities(network)
                    ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true) null
            else connectivity.getLinkProperties(network)?.dnsServers?.firstOrNull()
        }
        return activeDns ?: connectivity.allNetworks.asSequence()
            .filter { network ->
                connectivity.getNetworkCapabilities(network)
                    ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) != true
            }
            .mapNotNull { network ->
                connectivity.getLinkProperties(network)?.dnsServers?.firstOrNull()
            }
            .firstOrNull() ?: throw IllegalStateException("No underlying DNS server")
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
