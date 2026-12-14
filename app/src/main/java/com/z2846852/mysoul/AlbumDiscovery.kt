package com.z2846852.mysoul

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

internal class AlbumNoWifi : IOException()
internal class AlbumNotFound : IOException()

/** Only the current Wi-Fi link. Do not let a VPN, cellular route or proxy carry album credentials. */
@Suppress("DEPRECATION")
internal class AlbumDiscovery(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val nsd = context.getSystemService(NsdManager::class.java)

    private fun wifi(): Network = connectivity?.allNetworks?.firstOrNull { network ->
        val caps = connectivity.getNetworkCapabilities(network)
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    } ?: throw AlbumNoWifi()

    /** mDNS and a directed UDP broadcast race. Neither reply is trusted as a credential. */
    fun find(previous: AlbumPair?): AlbumClient {
        val network = wifi()
        val link = connectivity?.getLinkProperties(network)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 1..30
        } ?: throw AlbumNoWifi()
        val ip = link.address as Inet4Address
        val bits = link.prefixLength
        val broadcast = InetAddress.getByAddress(ip.address.also { bytes ->
            for (bit in bits until 32) {
                val i = bit / 8
                bytes[i] = (bytes[i].toInt() or (128 shr (bit % 8))).toByte()
            }
        })
        val queue = ArrayBlockingQueue<AlbumHost>(8)
        fun consider(candidate: AlbumHost?) {
            if (candidate != null && (previous == null || candidate.id == previous.id) &&
                AlbumHost.sameLan(ip, bits, candidate.ip)) queue.offer(candidate)
        }
        val watch = nsd?.let { DiscoveryListener(it, ::consider) }
        val active = watch != null && runCatching {
            nsd?.discoverServices(AlbumHost.TYPE, NsdManager.PROTOCOL_DNS_SD, watch)
        }.isSuccess
        val attempted = hashSetOf<AlbumHost>()
        var mismatch = false
        // A cold Windows launch may need ~12 seconds before it can advertise.
        val deadline = SystemClock.elapsedRealtime() + 16_000
        try {
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                socket.soTimeout = 240
                socket.broadcast = true
                val data = AlbumHost.PROBE.toByteArray(Charsets.US_ASCII)
                val reply = ByteArray(512)
                var nextSend = 0L
                while (SystemClock.elapsedRealtime() < deadline && !Thread.currentThread().isInterrupted) {
                    if (SystemClock.elapsedRealtime() >= nextSend) {
                        nextSend = SystemClock.elapsedRealtime() + 1100
                        try {
                            socket.send(DatagramPacket(data, data.size, broadcast, AlbumHost.DISCOVERY_PORT))
                        } catch (e: IOException) {
                            if (!active) throw e
                        }
                    }
                    try {
                        val packet = DatagramPacket(reply, reply.size)
                        socket.receive(packet)
                        consider(AlbumHost.fromUdp(packet.address, String(reply, 0, packet.length, Charsets.UTF_8)))
                    } catch (_: SocketTimeoutException) { /* also drain NSD results */ }
                    val peer = queue.poll() ?: continue
                    if (!attempted.add(peer)) continue
                    fun client(pin: String?) = AlbumClient(peer, { url ->
                        network.openConnection(url, Proxy.NO_PROXY) as HttpsURLConnection
                    }, pin)
                    try {
                        val pin = client(previous?.pin).info()
                        return client(pin)
                    } catch (e: Exception) {
                        if (generateSequence<Throwable>(e) { it.cause }.any { it is AlbumPinError }) mismatch = true
                    }
                }
            }
        } finally {
            if (active) {
                watch.closed.set(true)
                runCatching { nsd?.stopServiceDiscovery(watch) }
            }
        }
        if (mismatch) throw AlbumPinError()
        throw AlbumNotFound()
    }

    private class DiscoveryListener(
        private val manager: NsdManager,
        private val emit: (AlbumHost?) -> Unit
    ) : NsdManager.DiscoveryListener {
        val closed = AtomicBoolean(false)
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStopDiscoveryFailed(type: String, code: Int) {}
        override fun onStartDiscoveryFailed(type: String, code: Int) {}
        override fun onServiceLost(service: NsdServiceInfo) {}
        override fun onServiceFound(service: NsdServiceInfo) {
            if (closed.get()) return
            runCatching {
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, code: Int) {}
                    override fun onServiceResolved(service: NsdServiceInfo) {
                        if (closed.get()) return
                        emit(runCatching {
                            val txt = service.attributes
                            require(txt["v"]?.toString(Charsets.US_ASCII) == "1")
                            AlbumHost(checkNotNull(txt["id"]).toString(Charsets.US_ASCII),
                                service.host as Inet4Address, service.port)
                        }.getOrNull())
                    }
                })
            }
        }
    }
}
