package com.harley.offline

import java.io.ByteArrayOutputStream

class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(value: Long) {
        var v = value
        val mask = 0x7FL.inv().toLong()
        while (true) {
            if ((v and mask) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    fun tag(field: Int, wire: Int) {
        varint(((field shl 3) or wire).toLong())
    }

    fun uint(field: Int, v: Long) {
        tag(field, 0)
        varint(v)
    }

    fun bytes(field: Int, b: ByteArray) {
        tag(field, 2)
        varint(b.size.toLong())
        out.write(b)
    }

    fun fixed32(field: Int, v: Long) {
        tag(field, 5)
        out.write((v and 0xFF).toInt())
        out.write(((v shr 8) and 0xFF).toInt())
        out.write(((v shr 16) and 0xFF).toInt())
        out.write(((v shr 24) and 0xFF).toInt())
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

class ProtoReader(private val b: ByteArray) {
    var pos = 0

    fun hasMore(): Boolean = pos < b.size

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (pos < b.size) {
            val x = b[pos].toInt() and 0xFF
            pos++
            result = result or ((x and 0x7F).toLong() shl shift)
            if ((x and 0x80) == 0) return result
            shift += 7
            if (shift > 63) break
        }
        return result
    }

    fun readTag(): Pair<Int, Int> {
        val t = readVarint().toInt()
        return Pair(t ushr 3, t and 7)
    }

    fun readBytes(): ByteArray {
        val len = readVarint().toInt()
        if (len < 0 || pos + len > b.size) throw IllegalStateException("bad length")
        val r = b.copyOfRange(pos, pos + len)
        pos += len
        return r
    }

    fun readFixed32(): Long {
        if (pos + 4 > b.size) throw IllegalStateException("short fixed32")
        val v = (b[pos].toLong() and 0xFF) or
            ((b[pos + 1].toLong() and 0xFF) shl 8) or
            ((b[pos + 2].toLong() and 0xFF) shl 16) or
            ((b[pos + 3].toLong() and 0xFF) shl 24)
        pos += 4
        return v
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> readVarint()
            1 -> pos += 8
            2 -> {
                val l = readVarint().toInt()
                pos += l
            }
            5 -> pos += 4
            else -> throw IllegalStateException("wire $wire")
        }
    }
}
