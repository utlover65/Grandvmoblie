package com.utlover65.grandvandroid

import android.content.Context
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

object LanDiscovery {
    private const val PORT = 8014
    private const val MARKER = "GTA5LAN1"
    data class Found(val name: String, val url: String, val fingerprint: String)

    fun localIpv4(): List<String> = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces()).flatMap { ni ->
            if (!ni.isUp || ni.isLoopback) emptyList() else Collections.list(ni.inetAddresses)
                .filterIsInstance<Inet4Address>().filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                .map { it.hostAddress }
        }.distinct().sorted()
    }.getOrDefault(emptyList())

    fun isPrivate(ip: InetAddress): Boolean {
        if (ip.isLoopbackAddress || ip.isLinkLocalAddress) return true
        val b = ip.address.map { it.toInt() and 0xff }
        if (ip is Inet4Address && b.size == 4) {
            return b[0] == 10 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168)
        }
        return false
    }

    class Advertiser(
        private val context: Context,
        private val port: Int,
        private val https: Boolean,
        private val fingerprint: String
    ) {
        private val running = AtomicBoolean(false)
        private var thread: Thread? = null
        private var socket: DatagramSocket? = null
        private var multicast: WifiManager.MulticastLock? = null
        fun start() {
            if (!running.compareAndSet(false, true)) return
            runCatching {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicast = wifi.createMulticastLock("grandv-discovery").apply { setReferenceCounted(false); acquire() }
            }
            thread = Thread({
                try {
                    DatagramSocket(PORT, InetAddress.getByName("0.0.0.0")).use { s ->
                        socket = s; s.soTimeout = 1000
                        val buffer = ByteArray(513)
                        val seen = mutableMapOf<String, Long>()
                        while (running.get()) {
                            try {
                                val packet = DatagramPacket(buffer, buffer.size)
                                s.receive(packet)
                                if (packet.length > 512 || !isPrivate(packet.address)) continue
                                val request = JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                                val nonce = request.optString("nonce")
                                if (request.optString("marker") != MARKER || nonce.length !in 16..128) continue
                                val now = System.currentTimeMillis()
                                seen.entries.removeAll { now - it.value > 5000 }
                                if (now - (seen[packet.address.hostAddress] ?: 0L) < 500) continue
                                if (!seen.containsKey(packet.address.hostAddress) && seen.size >= 256) continue
                                seen[packet.address.hostAddress] = now
                                val reply = JSONObject().put("marker", MARKER).put("nonce", nonce)
                                    .put("port", port).put("https", https).put("name", "GrandV Android")
                                    .put("fingerprint", fingerprint).toString().toByteArray(Charsets.UTF_8)
                                if (reply.size <= 1024) s.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                            } catch (_: SocketTimeoutException) { }
                            catch (e: Exception) { if (running.get()) GrandVDiagnostics.record("Discovery", e.message ?: "UDP request failed") }
                        }
                    }
                } catch (e: Exception) { GrandVDiagnostics.record("Discovery", "Unavailable: ${e.message}") }
            }, "GrandV-LAN-advertiser").apply { isDaemon = true; start() }
        }
        fun stop() {
            running.set(false); socket?.close(); thread?.interrupt(); thread = null
            runCatching { multicast?.release() }; multicast = null
        }
    }

    fun discover(context: Context): List<Found> {
        val nonceBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val nonce = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)
        val msg = JSONObject().put("marker", MARKER).put("nonce", nonce).toString().toByteArray(Charsets.UTF_8)
        val found = linkedMapOf<String, Found>()
        val bound = mutableListOf<DatagramSocket>()
        var multicast: WifiManager.MulticastLock? = null
        try {
            runCatching {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                multicast = wifi.createMulticastLock("grandv-discovery-client").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            val addresses = mutableListOf<InetAddress?>().apply {
                add(null) // wildcard source
                localIpv4().forEach { add(InetAddress.getByName(it)) }
            }.take(9)
            for (ip in addresses) runCatching {
                val s = if (ip == null) DatagramSocket() else DatagramSocket(null).apply { bind(java.net.InetSocketAddress(ip, 0)) }
                s.broadcast = true; s.soTimeout = 1500
                s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), PORT))
                bound.add(s)
            }
            if (bound.isEmpty()) error("No LAN interface could send a discovery request")
            // Poll every bound interface in short slices. Waiting for the full deadline on
            // the first socket would starve replies queued on the remaining interfaces.
            val deadline = System.currentTimeMillis() + 1500
            bound.forEach { it.soTimeout = 20 }
            while (System.currentTimeMillis() < deadline && found.size < 32) {
                var receivedAny = false
                for (socket in bound) {
                    if (System.currentTimeMillis() >= deadline || found.size >= 32) break
                    try {
                        val buf = ByteArray(1025)
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        receivedAny = true
                        if (packet.length > 1024 || !isPrivate(packet.address)) continue
                        val value = JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                        val port = value.optInt("port", -1)
                        val secure = value.optBoolean("https", false)
                        if (value.optString("marker") != MARKER || value.optString("nonce") != nonce || port !in 1..65535) continue
                        val url = "${if (secure) "https" else "http"}://${packet.address.hostAddress}:$port/launcher.html"
                        found[url] = Found(value.optString("name").take(80), url, value.optString("fingerprint").take(128))
                    } catch (_: SocketTimeoutException) {
                        // Keep rotating through the other bound interfaces until the shared deadline.
                    }
                }
                if (!receivedAny) Thread.sleep(5)
            }
            return found.values.sortedBy { it.url }.take(32)
        } finally {
            bound.forEach { it.close() }
            runCatching { multicast?.release() }
        }
    }
}
