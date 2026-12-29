package com.harley.offline

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import java.util.ArrayDeque
import java.util.UUID

/**
 * ربط راديو Meshtastic LoRa بالبلوتوث (بدون إنترنت).
 * الخدمة والخصائص من توثيق Meshtastic الرسمي، والرسائل protobuf مبنيّة يدوي.
 */
class LoraRadio(private val ctx: Context, private val listener: Listener) {

    interface Listener {
        fun onLoraState(state: String, connected: Boolean)
        fun onLoraText(fromNode: Long, text: String)
        fun onNodeName(num: Long, name: String)
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        val FROM_RADIO: UUID = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        val TO_RADIO: UUID = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        val FROM_NUM: UUID = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private var scanner: BluetoothLeScanner? = null
    private var scanCb: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var fromRadioChar: BluetoothGattCharacteristic? = null
    private var toRadioChar: BluetoothGattCharacteristic? = null
    private var fromNumChar: BluetoothGattCharacteristic? = null
    private var writing = false
    private val writeQueue = ArrayDeque<ByteArray>()
    private var configId = 1L

    fun scan(onFound: (String, String) -> Unit) {
        val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = mgr?.adapter
        if (adapter == null || !adapter.isEnabled) {
            listener.onLoraState("البلوتوث مقفول", false)
            return
        }
        scanner = adapter.bluetoothLeScanner
        listener.onLoraState("بيدور", false)
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                if (result == null) return
                val name = result.device.name ?: "Meshtastic"
                onFound(name, result.device.address)
            }

            override fun onScanFailed(errorCode: Int) {
                listener.onLoraState("البحث فشل", false)
            }
        }
        scanCb = cb
        val filters = ArrayList<ScanFilter>()
        filters.add(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner?.startScan(filters, settings, cb)
        } catch (e: Exception) {
            listener.onLoraState("البحث فشل", false)
        }
    }

    fun stopScan() {
        try {
            val cb = scanCb
            if (scanner != null && cb != null) scanner?.stopScan(cb)
        } catch (e: Exception) {
        }
        scanCb = null
    }

    fun connect(address: String) {
        stopScan()
        val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = mgr?.adapter ?: return
        try {
            val device: BluetoothDevice = adapter.getRemoteDevice(address)
            listener.onLoraState("بيتوصل", false)
            gatt = device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            listener.onLoraState("مش متوصل", false)
        }
    }

    fun isReady(): Boolean = gatt != null && toRadioChar != null

    fun sendText(text: String) {
        if (toRadioChar == null) return
        writeQueue.add(Meshtastic.buildTextPacket(text, 0, 3))
        if (!writing) writeNext()
    }

    fun disconnect() {
        stopScan()
        try {
            gatt?.disconnect()
        } catch (e: Exception) {
        }
        try {
            gatt?.close()
        } catch (e: Exception) {
        }
        gatt = null
        fromRadioChar = null
        toRadioChar = null
        fromNumChar = null
        writing = false
        writeQueue.clear()
    }

    private fun readNext() {
        val g = gatt ?: return
        val ch = fromRadioChar ?: return
        try {
            g.readCharacteristic(ch)
        } catch (e: Exception) {
        }
    }

    private fun writeNext() {
        val next = writeQueue.poll()
        if (next == null) {
            writing = false
            return
        }
        val g = gatt
        val ch = toRadioChar
        if (g == null || ch == null) {
            writing = false
            return
        }
        ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        ch.value = next
        writing = true
        val ok = try {
            g.writeCharacteristic(ch)
        } catch (e: Exception) {
            false
        }
        if (!ok) writing = false
    }

    private fun handleFromRadio(data: ByteArray) {
        var bytes = data
        if (bytes.size > 4 && (bytes[0].toInt() and 0xFF) == 0x94 && (bytes[1].toInt() and 0xFF) == 0xC3) {
            bytes = bytes.copyOfRange(4, bytes.size)
        }
        val list = Meshtastic.parse(bytes)
        for (inc in list) {
            val nodeName = inc.nodeName
            if (nodeName != null && nodeName.isNotEmpty()) {
                listener.onNodeName(inc.nodeNum, nodeName)
            }
            val text = inc.text
            if (text != null && text.isNotEmpty()) {
                listener.onLoraText(inc.from, text)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try {
                    g.requestMtu(512)
                } catch (e: Exception) {
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                listener.onLoraState("مش متوصل", false)
                try {
                    g.close()
                } catch (e: Exception) {
                }
                gatt = null
                toRadioChar = null
                fromRadioChar = null
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            try {
                g.discoverServices()
            } catch (e: Exception) {
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE)
            if (svc == null) {
                listener.onLoraState("الراديو مش بيدعم الوضع ده", false)
                return
            }
            fromRadioChar = svc.getCharacteristic(FROM_RADIO)
            toRadioChar = svc.getCharacteristic(TO_RADIO)
            fromNumChar = svc.getCharacteristic(FROM_NUM)
            val num = fromNumChar
            if (num != null) {
                try {
                    g.setCharacteristicNotification(num, true)
                    val d: BluetoothGattDescriptor? = num.getDescriptor(CCCD)
                    if (d != null) {
                        d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        g.writeDescriptor(d)
                    }
                } catch (e: Exception) {
                }
            }
            listener.onLoraState("متوصل", true)
            writeQueue.add(Meshtastic.buildWantConfig(configId))
            if (!writing) writeNext()
            readNext()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            if (ch.uuid == FROM_NUM) readNext()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch.uuid == FROM_NUM) readNext()
        }

        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            onReadData(ch, ch.value)
        }

        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            onReadData(ch, value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            writing = false
            writeNext()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            writing = false
            writeNext()
        }

        private fun onReadData(ch: BluetoothGattCharacteristic, data: ByteArray?) {
            if (ch.uuid != FROM_RADIO) return
            if (data == null || data.isEmpty()) return
            handleFromRadio(data)
            readNext()
        }
    }
}
