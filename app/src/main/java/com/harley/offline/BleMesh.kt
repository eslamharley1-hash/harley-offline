package com.harley.offline

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.UUID

/**
 * بلوتوث LE حقيقي: GATT server + GATT client.
 * الاتصال بيتحول لـ Coded PHY (S=8) بعد ما يتم، وده اللي بيطول المدى.
 */
class BleMesh(
    private val ctx: Context,
    private val myId: String,
    private val myName: String,
    private val listener: Listener
) {

    interface Listener {
        fun onBytes(peerId: String, bytes: ByteArray)
        fun onPeersChanged()
        fun onLog(line: String)
        fun onRssi(peerId: String, rssi: Int, phy: String)
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("6f1c9a10-5b1e-4f7a-9e0d-1a2b3c4d5e6f")
        val RX: UUID = UUID.fromString("6f1c9a11-5b1e-4f7a-9e0d-1a2b3c4d5e6f")
        val TX: UUID = UUID.fromString("6f1c9a12-5b1e-4f7a-9e0d-1a2b3c4d5e6f")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    class Peer(val id: String) {
        var address: String = ""
        var name: String = ""
        var rank: String = ""
        var isOwner: Boolean = false
        var gatt: BluetoothGatt? = null
        var device: BluetoothDevice? = null
        var mtu: Int = 23
        var rssi: Int = 0
        var phy: String = "1M"
        var lastSeen: Long = 0
        val queue = ArrayDeque<ByteArray>()
        var writing = false
    }

    private class Assembler {
        val buf = ByteArrayOutputStream()
        var total = 0
    }

    private val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val peers = HashMap<String, Peer>()
    private val byAddress = HashMap<String, String>()
    private val assemblers = HashMap<String, Assembler>()
    private val pending = HashMap<String, String>()
    private val serverDevices = HashMap<String, BluetoothDevice>()
    private val heard = HashMap<String, Long>()
    private val failCount = HashMap<String, Int>()
    private val nextTry = HashMap<String, Long>()
    private val connecting = HashSet<String>()
    private val handler = Handler(Looper.getMainLooper())

    private var server: BluetoothGattServer? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCb1: ScanCallback? = null
    private var scanCb2: ScanCallback? = null
    private var running = false
    var advStarted = false
    var advError = -1
    var scanStarted = false
    var scanError = -1

    // ---------- التشغيل ----------

    fun start() {
        running = true
        Diag.serviceUuid = SERVICE.toString()
        Diag.myId = myId
        val adapter = manager.adapter
        Diag.bluetoothState = when {
            adapter == null -> "الجهاز مش بيدعم بلوتوث"
            !adapter.isEnabled -> "مقفول"
            !adapter.isMultipleAdvertisementSupported -> "مفتوح (الإعلان مش مدعوم!)"
            else -> "مفتوح"
        }
        startServer()
        startAdvertising()
        startScanning()
        handler.postDelayed(rssiLoop, 3000)
        listener.onLog("بلوتوث شغال · اسمي " + myId)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try {
            val cb1 = scanCb1
            if (cb1 != null) scanner?.stopScan(cb1)
            val cb2 = scanCb2
            if (cb2 != null) scanner?.stopScan(cb2)
        } catch (e: Exception) {
        }
        stopAdvertising()
        try {
            for (p in peers.values) {
                p.gatt?.disconnect()
                p.gatt?.close()
            }
            server?.close()
        } catch (e: Exception) {
        }
        peers.clear()
        byAddress.clear()
        pending.clear()
        connecting.clear()
    }

    private fun startServer() {
        try {
            server = manager.openGattServer(ctx, serverCallback)
            val svc = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val rx = BluetoothGattCharacteristic(
                RX,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            val tx = BluetoothGattCharacteristic(
                TX,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            tx.addDescriptor(
                BluetoothGattDescriptor(
                    CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
            svc.addCharacteristic(rx)
            svc.addCharacteristic(tx)
            txChar = tx
            val ok = server?.addService(svc)
            Diag.gattServer = if (ok == true) "اتفتح" else "مش راضي يضيف الخدمة"
            if (ok != true) listener.onLog("السيرفر مش راضي يضيف الخدمة")
        } catch (e: Exception) {
            Diag.gattServer = "فشل: " + e.message
            listener.onLog("سيرفر البلوتوث فشل: " + e.message)
        }
    }

    private fun advData(): AdvertiseData =
        AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(SERVICE))
            .setIncludeDeviceName(false)
            .build()

    private fun scanResponseData(): AdvertiseData =
        AdvertiseData.Builder()
            .addServiceData(ParcelUuid(SERVICE), hexToBytes(myId))
            .setIncludeDeviceName(false)
            .build()

    private fun startAdvertising() {
        val adapter = manager.adapter ?: return
        if (!adapter.isEnabled) {
            Diag.advertising = "البلوتوث مقفول"
            return
        }
        advertiser = adapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            Diag.advertising = "الجهاز مش بيدعم الإعلان"
            listener.onLog("الجهاز مش بيدعم الإعلان")
            return
        }
        stopAdvertising()
        try {
            // إعلان واحد بس في نفس الوقت، legacy، ومتصل وقابل للبحث (شرط أندرويد)
            val p = AdvertisingSetParameters.Builder()
                .setLegacyMode(true)
                .setConnectable(true)
                .setScannable(true)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_1M)
                .setInterval(320)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .build()
            advertiser?.startAdvertisingSet(p, advData(), scanResponseData(), null, null, advCallback)
            Diag.advertising = "بيبدأ (1M متصل وقابل للبحث)"
        } catch (e: Exception) {
            Diag.advertising = "فشل: " + e.message
            Diag.lastError = "startAdvertisingSet: " + e.message
            listener.onLog("الإعلان فشل: " + e.message)
            retryAdvertising()
        }
    }

    private fun stopAdvertising() {
        try {
            advertiser?.stopAdvertisingSet(advCallback)
        } catch (e: Exception) {
        }
        advStarted = false
    }

    private fun retryAdvertising() {
        handler.postDelayed({
            if (running && !advStarted) {
                listener.onLog("بحاول الإعلان تاني")
                startAdvertising()
            }
        }, 3000)
    }

    private val advCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(advertisingSet: android.bluetooth.le.AdvertisingSet?, txPower: Int, status: Int) {
            if (status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                advStarted = true
                advError = -1
                Diag.advertising = "شغال (1M متصل وقابل للبحث)"
                listener.onLog("الإعلان شغال")
            } else {
                advStarted = false
                advError = status
                Diag.advertising = "فشل بكود " + status
                Diag.lastError = "الإعلان فشل بكود " + status
                listener.onLog("الإعلان فشل بكود " + status)
                retryAdvertising()
            }
        }

        override fun onAdvertisingSetStopped(advertisingSet: android.bluetooth.le.AdvertisingSet?) {
        }
    }

    private fun startScanning() {
        val adapter = manager.adapter ?: return
        scanner = adapter.bluetoothLeScanner
        val sc = scanner ?: return

        // بحث واحد بس — تشغيل بحثين ورا بعض على نفس السكانر سلوكه مختلف بين الأجهزة
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                if (result != null) handleScan(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                results?.forEach { handleScan(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                scanError = errorCode
                Diag.scanning = "فشل بكود " + errorCode
                Diag.lastError = "onScanFailed " + errorCode
                listener.onLog("البحث فشل بكود " + errorCode)
            }
        }
        scanCb1 = cb
        try {
            val st = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            sc.startScan(null, st, cb)
            scanStarted = true
            Diag.scanning = "شغال (بدون فلتر)"
        } catch (e: Exception) {
            Diag.scanning = "فشل: " + e.message
            Diag.lastError = "startScan: " + e.message
            listener.onLog("البحث فشل: " + e.message)
        }
    }

    fun heardCount(windowMs: Long): Int {
        val now = System.currentTimeMillis()
        var n = 0
        for (t in heard.values) if (now - t <= windowMs) n++
        return n
    }

    private fun handleScan(result: ScanResult) {
        val rec = result.scanRecord
        val sd0 = rec?.getServiceData(ParcelUuid(SERVICE))
        var uuid0 = false
        val uu0 = rec?.serviceUuids
        if (uu0 != null) {
            for (u in uu0) if (u.uuid == SERVICE) uuid0 = true
        }
        try {
            Diag.noteScan(result.device.address, result.rssi, rec?.bytes, uuid0, sd0 != null, sd0)
        } catch (e: Exception) {
        }
        if (rec == null) return
        val sd = sd0

        val address = try {
            result.device.address
        } catch (e: Exception) {
            ""
        }
        if (address.isEmpty()) return

        var peerId = ""
        if (sd != null && sd.size >= 4) peerId = bytesToHex(sd.copyOfRange(0, 4))
        if (peerId == myId) return

        // لو مفيش service data: هوية بديلة ثابتة من العنوان، عشان طرف واحد بس اللي يتصل
        val identity = if (peerId.isNotEmpty()) peerId else "a" + fallbackId(address)

        // أي حاجة اتسمعت بتتسجل، حتى لو الاتصال لسه ما تمّش
        heard[identity] = System.currentTimeMillis()
        Diag.heardNow = heardCount(30000).toString()

        if (peerId.isNotEmpty()) {
            val known = peers[peerId]
            if (known != null) {
                known.rssi = result.rssi
                known.lastSeen = System.currentTimeMillis()
                known.phy = phyOf(result)
                listener.onRssi(peerId, result.rssi, known.phy)
                return
            }
        }

        if (byAddress.containsKey(address) || connecting.contains(address)) return

        // واحد بس اللي يبدأ الاتصال
        if (myId < identity) return

        // استنى قبل ما تحاول تاني لو فشلت قبل كده
        val now = System.currentTimeMillis()
        val wait = nextTry[address] ?: 0L
        if (now < wait) return

        connecting.add(address)
        pending[address] = peerId
        listener.onLog("لقيت جهاز · RSSI " + result.rssi + " · بتصل بيه")
        try {
            result.device.connectGatt(ctx, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            connecting.remove(address)
            onConnectFailed(address)
            Diag.lastError = "connectGatt: " + e.message
        }
    }

    private fun fallbackId(address: String): String {
        val clean = address.replace(":", "").replace("-", "")
        return if (clean.length >= 6) clean.substring(clean.length - 6) else clean
    }

    private fun onConnectFailed(address: String) {
        val f = (failCount[address] ?: 0) + 1
        failCount[address] = f
        val backoff = minOf(30000L, 2000L * (1L shl minOf(f, 4)))
        nextTry[address] = System.currentTimeMillis() + backoff
    }

    private fun phyOf(result: ScanResult): String {
        if (result.isLegacy) return "1M"
        return if (result.primaryPhy == BluetoothDevice.PHY_LE_CODED) "Coded" else "1M"
    }

    private val rssiLoop = object : Runnable {
        override fun run() {
            for (p in peers.values) {
                try {
                    p.gatt?.readRemoteRssi()
                } catch (e: Exception) {
                }
            }
            if (running) handler.postDelayed(this, 3000)
        }
    }

    // ---------- العميل ----------

    private val clientCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try {
                    gatt.requestMtu(517)
                } catch (e: Exception) {
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connecting.remove(address)
                if (status != BluetoothGatt.GATT_SUCCESS) onConnectFailed(address)
                val id = byAddress.remove(address)
                if (id != null) {
                    peers.remove(id)
                    listener.onPeersChanged()
                    listener.onLog("اتفصل جهاز")
                }
                try {
                    gatt.close()
                } catch (e: Exception) {
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            val id = pending[gatt.device.address]
            val p = if (id != null) peers[id] else null
            if (p != null) p.mtu = mtu
            try {
                gatt.setPreferredPhy(
                    BluetoothDevice.PHY_LE_CODED,
                    BluetoothDevice.PHY_LE_CODED,
                    BluetoothDevice.PHY_OPTION_S8
                )
            } catch (e: Exception) {
            }
            try {
                gatt.discoverServices()
            } catch (e: Exception) {
            }
        }

        override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            val id = byAddress[gatt.device.address]
            if (id != null) {
                val p = peers[id]
                if (p != null) {
                    p.phy = if (rxPhy == BluetoothDevice.PHY_LE_CODED) "Coded" else "1M"
                    listener.onRssi(id, p.rssi, p.phy)
                    listener.onLog("الوصلة بقت " + p.phy)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val address = gatt.device.address
            val knownId = pending[address]
            val peerId = if (knownId.isNullOrEmpty()) "tmp-" + address else knownId
            val svc = gatt.getService(SERVICE)
            if (svc == null) {
                listener.onLog("الخدمة مش موجودة عند الطرف التاني")
                return
            }
            val tx = svc.getCharacteristic(TX)
            val rx = svc.getCharacteristic(RX)
            if (tx == null || rx == null) return

            var p = peers[peerId]
            if (p == null) {
                p = Peer(peerId)
                peers[peerId] = p
            }
            p.address = address
            p.gatt = gatt
            p.mtu = 185
            p.lastSeen = System.currentTimeMillis()
            byAddress[address] = peerId
            connecting.remove(address)

            try {
                gatt.setCharacteristicNotification(tx, true)
                val d = tx.getDescriptor(CCCD)
                if (d != null) {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(d)
                }
            } catch (e: Exception) {
            }

            sendHello(p)
            listener.onPeersChanged()
            listener.onLog("اتوصلت بجهاز · " + peerId)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val v = ch.value
            if (ch.uuid == TX && v != null) feed(gatt.device.address, v)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch.uuid == TX) feed(gatt.device.address, value)
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            val id = byAddress[gatt.device.address] ?: return
            val p = peers[id] ?: return
            p.rssi = rssi
            p.lastSeen = System.currentTimeMillis()
            listener.onRssi(id, rssi, p.phy)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            val id = byAddress[gatt.device.address] ?: return
            val p = peers[id] ?: return
            p.writing = false
            writeNext(p)
        }
    }

    // ---------- السيرفر ----------

    private val serverCallback = object : BluetoothGattServerCallback() {

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                serverDevices[device.address] = device
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                serverDevices.remove(device.address)
                val id = byAddress.remove(device.address)
                if (id != null) {
                    peers.remove(id)
                    listener.onPeersChanged()
                    listener.onLog("جهاز فصل")
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (characteristic.uuid == RX && value != null) {
                feed(device.address, value)
            }
            if (responseNeeded) {
                try {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
                } catch (e: Exception) {
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                try {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
                } catch (e: Exception) {
                }
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            val id = byAddress[device.address] ?: return
            val p = peers[id] ?: return
            p.writing = false
            writeNext(p)
        }
    }

    // ---------- البيانات ----------

    private fun feed(address: String, data: ByteArray) {
        if (data.size < 2) return
        val idx = data[0].toInt() and 0xFF
        val total = data[1].toInt() and 0xFF
        if (total <= 0) return
        var a = assemblers[address]
        if (idx == 0 || a == null || a.total != total) {
            a = Assembler()
            a.total = total
            assemblers[address] = a
        }
        a.buf.write(data, 2, data.size - 2)
        if (idx == total - 1) {
            val full = a.buf.toByteArray()
            assemblers.remove(address)
            handlePacket(address, full)
        }
    }

    private fun handlePacket(address: String, data: ByteArray) {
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
            val tmp = peers.remove("tmp-" + address)
            byAddress[address] = id
            var p = peers[id]
            if (p != null && p.address.isNotEmpty() && p.address != address && p.gatt != null) {
                // عندنا اتصال عميل بالفعل بالجهاز ده: الاتصال الجديد مكرر
                return
            }
            if (p == null) {
                p = Peer(id)
                peers[id] = p
            }
            p.address = address
            p.name = name
            p.rank = o.optString("r")
            p.isOwner = o.optBoolean("o")
            if (p.gatt == null && tmp != null) {
                p.gatt = tmp.gatt
                p.mtu = tmp.mtu
                p.phy = tmp.phy
            }
            p.device = serverDevices[address]
            p.lastSeen = System.currentTimeMillis()
            Diag.peersSummary = peers.size.toString() + " جهاز"
            listener.onPeersChanged()
            listener.onLog("عرفت جهاز: " + name)
            return
        }
        val id = byAddress[address] ?: return
        val p = peers[id] ?: return
        p.lastSeen = System.currentTimeMillis()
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
                    "ble",
                    p.rssi,
                    Mesh.estimateMeters(p.rssi),
                    p.phy,
                    p.lastSeen,
                    p.rank,
                    p.isOwner
                )
            )
        }
        return out
    }

    private fun sendHello(p: Peer) {
        val o = JSONObject()
        o.put("k", "h")
        o.put("i", myId)
        o.put("n", myName)
        o.put("r", Mesh.myRank)
        o.put("o", Mesh.isOwner)
        sendTo(p, o.toString().toByteArray(Charsets.UTF_8))
    }

    private fun sendTo(p: Peer, data: ByteArray) {
        val chunkSize = maxOf(20, p.mtu - 5)
        val total = (data.size + chunkSize - 1) / chunkSize
        if (total > 255) return
        var i = 0
        while (i < total) {
            val start = i * chunkSize
            val end = minOf(data.size, start + chunkSize)
            val chunk = ByteArray(2 + (end - start))
            chunk[0] = i.toByte()
            chunk[1] = total.toByte()
            System.arraycopy(data, start, chunk, 2, end - start)
            p.queue.add(chunk)
            i++
        }
        if (!p.writing) writeNext(p)
    }

    private fun writeNext(p: Peer) {
        val chunk = p.queue.poll()
        if (chunk == null) {
            p.writing = false
            return
        }
        p.writing = true
        val g = p.gatt
        if (g != null) {
            val svc = g.getService(SERVICE)
            val rx = svc?.getCharacteristic(RX)
            if (rx == null) {
                p.writing = false
                return
            }
            rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            rx.value = chunk
            val ok = try {
                g.writeCharacteristic(rx)
            } catch (e: Exception) {
                false
            }
            if (!ok) p.writing = false
            return
        }
        val dev = p.device
        val tx = txChar
        if (dev != null && tx != null) {
            try {
                tx.value = chunk
                val ok = server?.notifyCharacteristicChanged(dev, tx, false)
                if (ok != true) p.writing = false
            } catch (e: Exception) {
                p.writing = false
            }
            return
        }
        p.writing = false
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace("-", "")
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i < out.size) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            i++
        }
        return out
    }

    private fun bytesToHex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) {
            sb.append("%02x".format(x.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
