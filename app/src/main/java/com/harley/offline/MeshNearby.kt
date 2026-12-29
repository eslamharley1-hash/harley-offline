package com.harley.offline

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import org.json.JSONObject

/**
 * بلوتوث/واي فاي مباشر بين الأجهزة من غير إنترنت.
 * الرسالة بتتنقل جهاز لجهاز (ريلاي) لحد ما توصل.
 */
class MeshNearby(ctx: Context, private val listener: Listener) {

    interface Listener {
        fun onPeers(count: Int)
        fun onIncoming(id: String, senderId: String, name: String, text: String, hops: Int, endpoint: String)
    }

    companion object {
        const val SERVICE_ID = "com.harley.offline.mesh.v1"
    }

    private val client: ConnectionsClient? = try {
        Nearby.getConnectionsClient(ctx)
    } catch (e: Exception) {
        null
    }

    private val peers = HashMap<String, String>()
    private val requested = HashSet<String>()
    private var myName = "HARLEY"
    private var running = false

    private val connCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            client?.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                peers[endpointId] = ""
                listener.onPeers(peers.size)
            } else {
                requested.remove(endpointId)
            }
        }

        override fun onDisconnected(endpointId: String) {
            peers.remove(endpointId)
            requested.remove(endpointId)
            listener.onPeers(peers.size)
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            try {
                val o = JSONObject(String(bytes, Charsets.UTF_8))
                val id = o.optString("i")
                if (id.isEmpty()) return
                listener.onIncoming(
                    id,
                    o.optString("s"),
                    o.optString("n"),
                    o.optString("t"),
                    o.optInt("h", 0),
                    endpointId
                )
            } catch (e: Exception) {
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (peers.containsKey(endpointId) || requested.contains(endpointId)) return
            requested.add(endpointId)
            client?.requestConnection(myName, endpointId, connCallback)
        }

        override fun onEndpointLost(endpointId: String) {
            requested.remove(endpointId)
        }
    }

    fun start(name: String) {
        myName = name
        running = true
        val c = client ?: return
        try {
            val adv = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            c.startAdvertising(name, SERVICE_ID, connCallback, adv)
            val disc = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            c.startDiscovery(SERVICE_ID, discoveryCallback, disc)
        } catch (e: Exception) {
        }
    }

    fun stop() {
        running = false
        val c = client ?: return
        try {
            c.stopAdvertising()
            c.stopDiscovery()
            c.stopAllEndpoints()
        } catch (e: Exception) {
        }
        peers.clear()
        requested.clear()
    }

    fun broadcast(id: String, senderId: String, name: String, text: String, hops: Int) {
        val bytes = encode(id, senderId, name, text, hops)
        for (ep in peers.keys.toList()) {
            send(ep, bytes)
        }
    }

    fun relay(exclude: String, id: String, senderId: String, name: String, text: String, hops: Int) {
        val bytes = encode(id, senderId, name, text, hops)
        for (ep in peers.keys.toList()) {
            if (ep == exclude) continue
            send(ep, bytes)
        }
    }

    fun peerCount(): Int = peers.size

    private fun encode(id: String, senderId: String, name: String, text: String, hops: Int): ByteArray {
        val o = JSONObject()
        o.put("i", id)
        o.put("s", senderId)
        o.put("n", name)
        o.put("t", text)
        o.put("h", hops)
        return o.toString().toByteArray(Charsets.UTF_8)
    }

    private fun send(endpointId: String, bytes: ByteArray) {
        try {
            client?.sendPayload(endpointId, Payload.fromBytes(bytes))
        } catch (e: Exception) {
        }
    }
}
