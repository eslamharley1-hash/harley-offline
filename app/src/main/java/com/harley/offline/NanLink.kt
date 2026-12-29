package com.harley.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareNetworkInfo
import android.net.wifi.aware.WifiAwareNetworkSpecifier
import android.net.wifi.aware.WifiAwareSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Wi-Fi Aware (NAN): اتصال مباشر بين جهازين من غير راوتر ومن غير إنترنت.
 * مدى أطول من البلوتوث وبسرعة أعلى، ومحتاج أندرويد 10+ وواي فاي مفتوح.
 */
class NanLink(
    private val ctx: Context,
    private val myId: String,
    private val myName: String,
    private val listener: Listener
) {

    interface Listener {
        fun onBytes(peerId: String, bytes: ByteArray)
        fun onPeersChanged()
        fun onLog(line: String)
    }

    companion object {
        const val SERVICE_NAME = "harley-offline-mesh"
        const val PSK = "harley-mesh-2026"
        const val PORT = 8931
    }

    class NanPeer(val id: String) {
        var name: String = ""
        var rank: String = ""
        var isOwner: Boolean = false
        var socket: Socket? = null
        var lastSeen: Long = 0
    }

    private val handler = Handler(Looper.getMainLooper())
    private var manager: WifiAwareManager? = null
    private var cm: ConnectivityManager? = null
    private var session: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null
    private val peers = HashMap<String, NanPeer>()
    private val bySocket = HashMap<Socket, String>()
    private var serverSocket: ServerSocket? = null
    private var running = false

    fun isSupported(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val m = ctx.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
        return m != null && m.isAvailable
    }

    fun start() {
        running = true
        if (Build.VERSION.SDK_INT < 29) {
            listener.onLog("Wi-Fi Aware محتاج أندرويد 10 أو أحدث")
            return
        }
        manager = ctx.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
        cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val m = manager
        if (m == null || !m.isAvailable) {
            Diag.nanState = "مش مدعوم على الجهاز (شغال بلوتوث بس)"
            listener.onLog("Wi-Fi Aware مش متاح على الجهاز — شغال بلوتوث بس")
            return
        }
        Diag.nanState = "بيدخل"
        try {
            m.attach(object : AttachCallback() {
                override fun onAttached(s: WifiAwareSession) {
                    session = s
                    Diag.nanState = "متاح وشغال"
                    listener.onLog("Wi-Fi Aware اتفتح")
                    publish(s)
                    subscribe(s)
                }

                override fun onAttachFailed() {
                    Diag.nanState = "مش راضي يفتح (الواي فاي مقفول؟)"
                    listener.onLog("Wi-Fi Aware مش راضي يفتح — اتأكد إن الواي فاي مفتوح")
                }
            }, handler)
        } catch (e: Exception) {
            listener.onLog("Wi-Fi Aware فشل: " + e.message)
        }
    }

    fun stop() {
        running = false
        try {
            publishSession?.close()
        } catch (e: Exception) {
        }
        try {
            subscribeSession?.close()
        } catch (e: Exception) {
        }
        try {
            session?.close()
        } catch (e: Exception) {
        }
        try {
            serverSocket?.close()
        } catch (e: Exception) {
        }
        for (p in peers.values) {
            try {
                p.socket?.close()
            } catch (e: Exception) {
            }
        }
        peers.clear()
        bySocket.clear()
    }

    private fun publish(s: WifiAwareSession) {
        try {
            val cfg = PublishConfig.Builder().setServiceName(SERVICE_NAME).build()
            s.publish(cfg, object : DiscoverySessionCallback() {
                override fun onPublishStarted(session: PublishDiscoverySession) {
                    publishSession = session
                    listener.onLog("NAN بيعلن عن نفسه")
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    openServerPath(peerHandle)
                }

                override fun onSessionConfigFailed() {
                    listener.onLog("NAN الإعلان فشل")
                }
            }, handler)
        } catch (e: Exception) {
            listener.onLog("NAN إعلان فشل: " + e.message)
        }
    }

    private fun subscribe(s: WifiAwareSession) {
        try {
            val cfg = SubscribeConfig.Builder().setServiceName(SERVICE_NAME).build()
            s.subscribe(cfg, object : DiscoverySessionCallback() {
                override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                    subscribeSession = session
                    listener.onLog("NAN بيدور على أجهزة")
                }

                override fun onServiceDiscovered(
                    peerHandle: PeerHandle,
                    serviceSpecificInfo: ByteArray?,
                    matchFilter: MutableList<ByteArray>?
                ) {
                    openClientPath(peerHandle)
                }

                override fun onSessionConfigFailed() {
                    listener.onLog("NAN البحث فشل")
                }
            }, handler)
        } catch (e: Exception) {
            listener.onLog("NAN بحث فشل: " + e.message)
        }
    }

    private fun openServerPath(peerHandle: PeerHandle) {
        val sess = publishSession ?: return
        if (Build.VERSION.SDK_INT < 29) return
        try {
            if (serverSocket == null) {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(PORT))
                serverSocket = ss
                Thread {
                    while (running) {
                        try {
                            val s = ss.accept()
                            setupSocket(s)
                        } catch (e: Exception) {
                            break
                        }
                    }
                }.start()
            }
            val spec = WifiAwareNetworkSpecifier.Builder(sess, peerHandle)
                .setPskPassphrase(PSK)
                .setPort(PORT)
                .build()
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(spec)
                .build()
            cm?.requestNetwork(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    listener.onLog("NAN مسار بيانات جاهز")
                }

                override fun onUnavailable() {
                    listener.onLog("NAN مسار البيانات فشل")
                }
            }, 15000)
        } catch (e: Exception) {
            listener.onLog("NAN سيرفر فشل: " + e.message)
        }
    }

    private fun openClientPath(peerHandle: PeerHandle) {
        val sess = subscribeSession ?: return
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val spec = WifiAwareNetworkSpecifier.Builder(sess, peerHandle)
                .setPskPassphrase(PSK)
                .setPort(PORT)
                .build()
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                .setNetworkSpecifier(spec)
                .build()
            cm?.requestNetwork(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    try {
                        val caps = cm?.getNetworkCapabilities(network)
                        val info = caps?.transportInfo as? WifiAwareNetworkInfo
                        val addr = info?.peerIpv6Addr
                        if (addr == null) {
                            listener.onLog("NAN مش عارف عنوان الطرف التاني")
                            return
                        }
                        val sock = Socket()
                        network.bindSocket(sock)
                        sock.connect(InetSocketAddress(addr, PORT), 10000)
                        setupSocket(sock)
                        listener.onLog("NAN اتوصل بالطرف التاني")
                    } catch (e: Exception) {
                        listener.onLog("NAN اتصال فشل: " + e.message)
                    }
                }

                override fun onUnavailable() {
                    listener.onLog("NAN الطرف التاني مش متاح")
                }
            }, 15000)
        } catch (e: Exception) {
            listener.onLog("NAN اتصال فشل: " + e.message)
        }
    }

    private fun setupSocket(s: Socket) {
        try {
            s.tcpNoDelay = true
        } catch (e: Exception) {
        }
        Thread { readLoop(s) }.start()
        sendHello(s)
    }

    private fun readLoop(s: Socket) {
        try {
            val input = DataInputStream(s.getInputStream())
            while (running) {
                val len = input.readInt()
                if (len <= 0 || len > 262144) break
                val buf = ByteArray(len)
                input.readFully(buf)
                handlePacket(s, buf)
            }
        } catch (e: Exception) {
        }
        try {
            s.close()
        } catch (e: Exception) {
        }
        val id = bySocket.remove(s)
        if (id != null) {
            peers.remove(id)
            listener.onPeersChanged()
        }
    }

    private fun handlePacket(s: Socket, data: ByteArray) {
        val o = try {
            JSONObject(String(data, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
        if (o == null) return
        if (o.optString("k") == "h") {
            val id = o.optString("i")
            val name = o.optString("n")
            if (id.isEmpty() || id == myId) return
            var p = peers[id]
            if (p == null) {
                p = NanPeer(id)
                peers[id] = p
            }
            p.name = name
            p.rank = o.optString("r")
            p.isOwner = o.optBoolean("o")
            p.socket = s
            p.lastSeen = System.currentTimeMillis()
            bySocket[s] = id
            listener.onPeersChanged()
            listener.onLog("NAN عرفت جهاز: " + name)
            return
        }
        val id = bySocket[s] ?: return
        listener.onBytes(id, data)
    }

    fun broadcast(data: ByteArray) {
        for (p in peers.values) sendTo(p, data)
    }

    fun relay(excludePeerId: String, data: ByteArray) {
        for (p in peers.values) {
            if (p.id == excludePeerId) continue
            sendTo(p, data)
        }
    }

    fun peerCount(): Int = peers.size

    fun peerInfos(): List<PeerInfo> {
        val out = ArrayList<PeerInfo>()
        for (p in peers.values) {
            out.add(
                PeerInfo(
                    p.id,
                    if (p.name.isEmpty()) p.id else p.name,
                    "nan",
                    0,
                    -1,
                    "NAN",
                    p.lastSeen,
                    p.rank,
                    p.isOwner
                )
            )
        }
        return out
    }

    private fun sendTo(p: NanPeer, data: ByteArray) {
        val s = p.socket ?: return
        writeFrame(s, data)
    }

    private fun sendHello(s: Socket) {
        val o = JSONObject()
        o.put("k", "h")
        o.put("i", myId)
        o.put("n", myName)
        o.put("r", Mesh.myRank)
        o.put("o", Mesh.isOwner)
        writeFrame(s, o.toString().toByteArray(Charsets.UTF_8))
    }

    private fun writeFrame(s: Socket, data: ByteArray) {
        try {
            synchronized(s) {
                val out = s.getOutputStream()
                val len = data.size
                out.write(
                    byteArrayOf(
                        (len ushr 24).toByte(),
                        (len ushr 16).toByte(),
                        (len ushr 8).toByte(),
                        len.toByte()
                    )
                )
                out.write(data)
                out.flush()
            }
        } catch (e: Exception) {
        }
    }
}
