package com.harley.offline

import java.util.Random

/**
 * Minimal Meshtastic client wire format.
 * Field numbers taken from meshtastic/protobufs mesh.proto:
 *   ToRadio{packet=1, want_config_id=3, disconnect=4}
 *   FromRadio{id=1, packet=2, node_info=4}
 *   MeshPacket{from=1, to=2, channel=3, decoded=4, encrypted=5, id=6, hop_limit=9}
 *   Data{portnum=1, payload=2}  PortNum.TEXT_MESSAGE_APP = 1
 *   NodeInfo{num=1, user=2}  User{long_name=2}
 */
object Meshtastic {

    class Incoming(val text: String?, val from: Long, val nodeNum: Long, val nodeName: String?)

    fun buildWantConfig(id: Long): ByteArray {
        val w = ProtoWriter()
        w.uint(3, id)
        return w.toByteArray()
    }

    fun buildTextPacket(text: String, channel: Int, hopLimit: Int): ByteArray {
        val data = ProtoWriter()
        data.uint(1, 1L)
        data.bytes(2, text.toByteArray(Charsets.UTF_8))

        val packet = ProtoWriter()
        packet.fixed32(2, 0xFFFFFFFFL)
        packet.uint(3, channel.toLong())
        packet.bytes(4, data.toByteArray())
        packet.fixed32(6, (Random().nextInt().toLong() and 0xFFFFFFFFL))
        packet.uint(9, hopLimit.toLong())

        val to = ProtoWriter()
        to.bytes(1, packet.toByteArray())
        return to.toByteArray()
    }

    fun parse(bytes: ByteArray): List<Incoming> {
        val out = ArrayList<Incoming>()
        try {
            val r = ProtoReader(bytes)
            while (r.hasMore()) {
                val t = r.readTag()
                val field = t.first
                val wire = t.second
                if (field == 2 && wire == 2) {
                    val inc = parsePacket(r.readBytes())
                    if (inc != null) out.add(inc)
                } else if (field == 4 && wire == 2) {
                    val inc = parseNode(r.readBytes())
                    if (inc != null) out.add(inc)
                } else {
                    r.skip(wire)
                }
            }
        } catch (e: Exception) {
            // تجاهل الحزم المشوهة
        }
        return out
    }

    private fun parsePacket(b: ByteArray): Incoming? {
        val r = ProtoReader(b)
        var from = 0L
        var text: String? = null
        while (r.hasMore()) {
            val t = r.readTag()
            val field = t.first
            val wire = t.second
            if (field == 1 && wire == 5) {
                from = r.readFixed32()
            } else if (field == 4 && wire == 2) {
                text = parseData(r.readBytes())
            } else {
                r.skip(wire)
            }
        }
        return Incoming(text, from, 0L, null)
    }

    private fun parseData(b: ByteArray): String? {
        val r = ProtoReader(b)
        var portnum = 0L
        var payload: ByteArray? = null
        while (r.hasMore()) {
            val t = r.readTag()
            val field = t.first
            val wire = t.second
            if (field == 1 && wire == 0) {
                portnum = r.readVarint()
            } else if (field == 2 && wire == 2) {
                payload = r.readBytes()
            } else {
                r.skip(wire)
            }
        }
        if (portnum == 1L && payload != null) return String(payload, Charsets.UTF_8)
        return null
    }

    private fun parseNode(b: ByteArray): Incoming? {
        val r = ProtoReader(b)
        var num = 0L
        var name: String? = null
        while (r.hasMore()) {
            val t = r.readTag()
            val field = t.first
            val wire = t.second
            if (field == 1 && wire == 0) {
                num = r.readVarint()
            } else if (field == 2 && wire == 2) {
                name = parseUser(r.readBytes())
            } else {
                r.skip(wire)
            }
        }
        if (num == 0L || name == null) return null
        return Incoming(null, 0L, num, name)
    }

    private fun parseUser(b: ByteArray): String? {
        val r = ProtoReader(b)
        var longName: String? = null
        while (r.hasMore()) {
            val t = r.readTag()
            val field = t.first
            val wire = t.second
            if (field == 2 && wire == 2) {
                longName = String(r.readBytes(), Charsets.UTF_8)
            } else {
                r.skip(wire)
            }
        }
        return longName
    }
}
