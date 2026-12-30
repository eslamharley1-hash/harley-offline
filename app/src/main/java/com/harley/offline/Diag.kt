package com.harley.offline

/** حالات التشخيص اللي بتظهر في صفحة التشخيص عشان نعرف بالظبط فين الوصلة اتكسرت. */
object Diag {
    var permissions = "-"
    var bluetoothState = "-"
    var advertising = "لسه ما بدأش"
    var scanning = "لسه ما بدأش"
    var serviceUuid = "-"
    var myId = "-"
    var nanState = "-"
    var gattServer = "-"
    var peersSummary = "-"
    var heardNow = "0"
    var lastError = "-"
    // آخر سبب لقطع الوصلة وكود الحالة — ده اللي بيقول ليه الوصلة بتقع
    var lastLink = "-"
    var lastMtu = "-"
    var lastNotify = "-"
    var lastWrite = "-"
    var scanCount = 0
    private val dump = ArrayList<String>()

    fun noteScan(address: String, rssi: Int, raw: ByteArray?, hasUuid: Boolean, hasData: Boolean, data: ByteArray?) {
        scanCount++
        val hex = if (raw == null) "فاضي" else toHex(raw)
        val len = raw?.size ?: 0
        val line = address + " · RSSI " + rssi + " · طول " + len +
            " · UUID:" + (if (hasUuid) "أيوة" else "لأ") +
            " · data:" + (if (hasData) "أيوة" else "لأ") +
            "\n   " + hex
        synchronized(dump) {
            dump.add(0, line)
            while (dump.size > 5) dump.removeAt(dump.size - 1)
        }
    }

    fun scanDump(): String {
        val sb = StringBuilder()
        sb.append("عدد نتائج البحث: ").append(scanCount).append("\n")
        synchronized(dump) {
            for (l in dump) sb.append(l).append("\n")
        }
        return sb.toString().trim()
    }

    private fun toHex(b: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i < b.size && i < 48) {
            sb.append("%02X".format(b[i].toInt() and 0xFF)).append(' ')
            i++
        }
        if (b.size > 48) sb.append("…")
        return sb.toString().trim()
    }

    fun snapshot(): String {
        val sb = StringBuilder()
        sb.append("الصلاحيات: ").append(permissions).append("\n\n")
        sb.append("البلوتوث: ").append(bluetoothState).append("\n")
        sb.append("سيرفر GATT: ").append(gattServer).append("\n")
        sb.append("الإعلان: ").append(advertising).append("\n")
        sb.append("البحث: ").append(scanning).append("\n\n")
        sb.append("Wi-Fi Aware: ").append(nanState).append("\n\n")
        sb.append("معرّفي: ").append(myId).append("\n")
        sb.append("UUID الخدمة: ").append(serviceUuid).append("\n\n")
        sb.append("الأجهزة المتوصلة: ").append(peersSummary).append("\n")
        sb.append("اتسمع في البحث: ").append(heardNow).append("\n\n")
        sb.append("آخر وصلة: ").append(lastLink).append("\n")
        sb.append("آخر MTU: ").append(lastMtu).append("\n")
        sb.append("الإشعارات: ").append(lastNotify).append("\n")
        sb.append("آخر كتابة: ").append(lastWrite).append("\n\n")
        sb.append("آخر خطأ: ").append(lastError).append("\n")
        return sb.toString()
    }
}
