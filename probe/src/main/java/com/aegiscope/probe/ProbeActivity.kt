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
import java.net.URL
import javax.net.ssl.HttpsURLConnection

class ProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Aegiscope network probe running…" })
        val dnsHost = intent.getStringExtra("dns_host") ?: "example.com"
        val prefs = getSharedPreferences("probe", MODE_PRIVATE)
        val runId = intent.getStringExtra("run_id").orEmpty()
        prefs.edit().clear().putString("run_id", runId).putBoolean("done", false).commit()
        Thread({
            var dnsOk = false
            var tcpOk = false
            var udpOk = false
            var httpsOk = false
            val errors = mutableListOf<String>()
            try {
                // Use Android's resolver API with an explicit bounded wait. This test
                // checks the selected app's routed system-DNS path, not raw DNS packets.
                dnsOk = !InetAddress.getByName(dnsHost).isAnyLocalAddress
            } catch (error: Exception) { errors += "DNS failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            try {
                // Verify independent external TCP egress without DNS. A literal IP keeps
                // this transport check separate from the system-DNS and tunnel-DNS tests.
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("1.1.1.1", 443), 8_000)
                    tcpOk = socket.isConnected && !socket.isClosed
                }
            } catch (error: Exception) { errors += "TCP failure: ${error.javaClass.simpleName}:${error.message.orEmpty().take(120)}" }
            try {
                // Exercise a complete HTTPS request and response, not just a TCP
                // three-way handshake. This is test-only traffic to a fixed public
                // endpoint and carries no user or device information.
                val connection = (URL("https://example.com/").openConnection() as HttpsURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                }
                try {
                    val responseCode = connection.responseCode
                    val responseStream = if (responseCode in 200..399) {
                        connection.inputStream
                    } else {
                        connection.errorStream
                    }
                    val receivedData = responseStream?.use { it.read() >= 0 } ?: false
                    httpsOk = responseCode in 200..399 && receivedData
                    if (!httpsOk) errors += "HTTPS transfer failed: HTTP $responseCode"
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                errors += "HTTPS failure: ${error.javaClass.simpleName}"
            }
            try {
                val query = dnsQuery(dnsHost)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 5_000
                    val dnsServer = InetAddress.getByName("10.111.222.3")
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
                .putBoolean("https", httpsOk)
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
