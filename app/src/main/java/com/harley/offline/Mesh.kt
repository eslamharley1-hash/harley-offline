package com.harley.offline

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PeerInfo(
    val id: String,
    val name: String,
    val transport: String,
    val rssi: Int,
    val distance: Int,
    val phy: String,
    val lastSeen: Long,
    val rank: String = "",
    val owner: Boolean = false
)

/**
 * القلب: بيستقبل من كل الوصلات (بلوتوث، Wi-Fi Aware، لورا)، يمنع التكرار،
 * يخزّن، يعمل ريلاي، ويحسب الإحصائيات.
 */
object Mesh {

    var myId: String = ""
    var myName: String = ""
    private var ctxRef: Context? = null
    private var storeRef: Store? = null

    var ble: BleMesh? = null
    var nan: NanLink? = null
    var lora: LoraRadio? = null

    private val seen = LinkedHashMap<String, Long>()

    var packetsSent = 0
    var packetsRecv = 0
    var packetsRelayed = 0
    var bytesSent = 0
    var bytesRecv = 0
    var lastRssi = 0
    var lastPhy = "-"
    var myRank = ""
    var isOwner = false
    var ownerId = ""
    var loraConnected = false
    var loraLabel = "مش متوصل"

    val log = ArrayDeque<String>()
    private val logFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    var onMessage: ((Msg) -> Unit)? = null
    var onUpdate: (() -> Unit)? = null
    var onAck: ((String) -> Unit)? = null

    private val acks = HashMap<String, LinkedHashMap<String, String>>()

    fun acksFor(msgId: String): Map<String, String> = acks[msgId] ?: LinkedHashMap()

    fun init(ctx: Context) {
        if (ctxRef == null) {
            ctxRef = ctx.applicationContext
            storeRef = Store(ctx.applicationContext)
        }
    }

    fun start(id: String, name: String) {
        myId = id
        myName = name
        val ctx = ctxRef ?: return

        if (ble == null) {
            val b = BleMesh(ctx, id, name, object : BleMesh.Listener {
                override fun onBytes(peerId: String, bytes: ByteArray) {
                    handleIncoming(bytes, "ble", peerId)
                }

                override fun onPeersChanged() {
                    notifyUpdate()
                }

                override fun onLog(line: String) {
                    addLog(line)
                }

                override fun onRssi(peerId: String, rssi: Int, phy: String) {
                    lastRssi = rssi
                    lastPhy = phy
                    notifyUpdate()
                }
            })
            ble = b
            b.start()
        }

        if (nan == null) {
            val n = NanLink(ctx, id, name, object : NanLink.Listener {
                override fun onBytes(peerId: String, bytes: ByteArray) {
                    handleIncoming(bytes, "nan", peerId)
                }

                override fun onPeersChanged() {
                    notifyUpdate()
                }

                override fun onLog(line: String) {
                    addLog(line)
                }
            })
            nan = n
            n.start()
        }
    }

    fun stop() {
        try {
            ble?.stop()
        } catch (e: Exception) {
        }
        try {
            nan?.stop()
        } catch (e: Exception) {
        }
        try {
            lora?.disconnect()
        } catch (e: Exception) {
        }
        ble = null
        nan = null
    }

    fun loadHistory(): List<Msg> = storeRef?.load() ?: ArrayList()

    fun send(text: String): Msg {
        val id = UUID.randomUUID().toString().replace("-", "")
        val m = Msg(id, myId, myName, text, System.currentTimeMillis(), "me", 0)
        remember(id)
        storeRef?.append(m)
        val bytes = encodeMessage(id, myId, myName, text, 6)
        packetsSent++
        bytesSent += bytes.size
        ble?.broadcast(bytes)
        nan?.broadcast(bytes)
        if (loraConnected) lora?.sendText(text)
        addLog("بعتت · BLE ${ble?.peerCount() ?: 0} · NAN ${nan?.peerCount() ?: 0}")
        notifyUpdate()
        return m
    }

    fun handleIncoming(bytes: ByteArray, transport: String, fromPeer: String) {
        val o = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            return
        }
        val id = o.optString("i")
        if (id.isEmpty()) return

        if (o.optString("k") == "r") {
            val target = o.optString("i")
            val rank = o.optString("v")
            val from = o.optString("s")
            val hopsR = o.optInt("h", 0)
            if (target == myId && (ownerId.isEmpty() || from == ownerId)) {
                myRank = rank
                ctxRef?.let { Prefs.put(it, "myRank", rank) }
                addLog("رتبتك بقت: " + (if (rank.isEmpty()) "عادي" else rank))
                notifyUpdate()
            }
            if (hopsR > 0) {
                val fwd = o.toString().toByteArray(Charsets.UTF_8)
                if (transport == "ble") {
                    ble?.relay(fromPeer, fwd)
                    nan?.broadcast(fwd)
                } else {
                    nan?.relay(fromPeer, fwd)
                    ble?.broadcast(fwd)
                }
            }
            return
        }

        if (o.optString("k") == "a") {
            val devId = o.optString("d")
            val devName = o.optString("n")
            val hopsA = o.optInt("h", 0)
            if (devId.isEmpty()) return
            val ackKey = "ack|" + id + "|" + devId
            if (!seen.containsKey(ackKey)) {
                remember(ackKey)
                val list = acks.getOrPut(id) { LinkedHashMap() }
                list[devId] = if (devName.isEmpty()) devId else devName
                onAck?.invoke(id)
            }
            if (hopsA > 0) {
                val fwdAck = encodeAck(id, devId, devName, hopsA - 1)
                if (transport == "ble") {
                    ble?.relay(fromPeer, fwdAck)
                    nan?.broadcast(fwdAck)
                } else {
                    nan?.relay(fromPeer, fwdAck)
                    ble?.broadcast(fwdAck)
                }
            }
            notifyUpdate()
            return
        }

        if (seen.containsKey(id)) return
        remember(id)
        packetsRecv++
        bytesRecv += bytes.size
        val hops = o.optInt("h", 0)
        val sender = o.optString("n")
        val senderId = o.optString("s")
        val text = o.optString("t")
        val m = Msg(id, senderId, sender, text, System.currentTimeMillis(), transport, hops)
        storeRef?.append(m)
        addLog("استلمت من " + sender + " · " + transportName(transport))
        onMessage?.invoke(m)
        // ack صغير يرجع للمرسل: أنا استلمت
        val ack = encodeAck(id, myId, myName, hops)
        ble?.broadcast(ack)
        nan?.broadcast(ack)
        if (hops > 0) {
            packetsRelayed++
            val fwd = encodeMessage(id, senderId, sender, text, hops - 1)
            if (transport == "ble") {
                ble?.relay(fromPeer, fwd)
                nan?.broadcast(fwd)
            } else {
                nan?.relay(fromPeer, fwd)
                ble?.broadcast(fwd)
            }
        }
        notifyUpdate()
    }

    fun onLoraText(fromNode: Long, text: String, nodeName: String?) {
        val id = "lora-" + fromNode + "-" + text.hashCode() + "-" + (System.currentTimeMillis() / 120000)
        if (seen.containsKey(id)) return
        remember(id)
        packetsRecv++
        val name = nodeName ?: ("راديو " + "%04X".format(fromNode and 0xFFFF))
        val m = Msg(id, "lora-" + fromNode, name, text, System.currentTimeMillis(), "lora", 0)
        storeRef?.append(m)
        addLog("استلمت من " + name + " · لورا")
        onMessage?.invoke(m)
        val fwd = encodeMessage(id, "lora-" + fromNode, name, text, 3)
        ble?.broadcast(fwd)
        nan?.broadcast(fwd)
        notifyUpdate()
    }

    fun setLoraState(label: String, connected: Boolean) {
        loraLabel = label
        loraConnected = connected
        notifyUpdate()
    }

    fun assignRank(targetId: String, rank: String) {
        if (!isOwner) return
        val ctx = ctxRef ?: return
        val map = Prefs.ranks(ctx)
        if (rank.isEmpty()) map.remove(targetId) else map[targetId] = rank
        Prefs.putRanks(ctx, map)
        val o = JSONObject()
        o.put("k", "r")
        o.put("i", targetId)
        o.put("v", rank)
        o.put("s", myId)
        o.put("h", 4)
        val bytes = o.toString().toByteArray(Charsets.UTF_8)
        ble?.broadcast(bytes)
        nan?.broadcast(bytes)
        addLog("رتبة لـ " + targetId + ": " + (if (rank.isEmpty()) "اتشالت" else rank))
        notifyUpdate()
    }

    fun heardCount(): Int = ble?.heardCount(30000) ?: 0

    fun peers(): List<PeerInfo> {
        val out = ArrayList<PeerInfo>()
        val b = ble
        if (b != null) out.addAll(b.peerInfos())
        val n = nan
        if (n != null) out.addAll(n.peerInfos())
        for (p in out) {
            if (p.owner && p.id != myId) ownerId = p.id
        }
        return out
    }

    fun addLog(line: String) {
        synchronized(log) {
            log.addFirst(logFmt.format(Date()) + "  " + line)
            while (log.size > 200) log.removeLast()
        }
    }

    fun logText(): String {
        val sb = StringBuilder()
        synchronized(log) {
            for (l in log) {
                sb.append(l).append('\n')
            }
        }
        return sb.toString()
    }

    fun estimateMeters(rssi: Int): Int {
        if (rssi == 0) return -1
        val tx = -59.0
        val n = 2.5
        val d = Math.pow(10.0, (tx - rssi) / (10.0 * n))
        return d.toInt()
    }

    fun transportName(t: String): String = when (t) {
        "ble" -> "بلوتوث"
        "nan" -> "Wi-Fi Aware"
        "lora" -> "لورا"
        else -> t
    }

    private fun remember(id: String) {
        seen[id] = System.currentTimeMillis()
        if (seen.size > 800) {
            val it = seen.keys.iterator()
            var n = 0
            while (it.hasNext() && n < 200) {
                it.next()
                it.remove()
                n++
            }
        }
    }

    private fun notifyUpdate() {
        onUpdate?.invoke()
    }

    private fun encodeAck(msgId: String, devId: String, name: String, hops: Int): ByteArray {
        val o = JSONObject()
        o.put("k", "a")
        o.put("i", msgId)
        o.put("d", devId)
        o.put("n", name)
        o.put("h", hops)
        return o.toString().toByteArray(Charsets.UTF_8)
    }

    private fun encodeMessage(id: String, senderId: String, name: String, text: String, hops: Int): ByteArray {
        val o = JSONObject()
        o.put("k", "m")
        o.put("i", id)
        o.put("s", senderId)
        o.put("n", name)
        o.put("t", text)
        o.put("h", hops)
        return o.toString().toByteArray(Charsets.UTF_8)
    }
}
