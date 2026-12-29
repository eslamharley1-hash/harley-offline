package com.harley.offline

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class RangeActivity : AppCompatActivity() {

    private lateinit var linkType: TextView
    private lateinit var rssiText: TextView
    private lateinit var distText: TextView
    private lateinit var counters: TextView
    private lateinit var peersBox: LinearLayout
    private lateinit var logText: TextView
    private lateinit var autoBtn: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var auto = false
    private var autoCount = 0

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            if (auto) {
                autoCount++
                Mesh.send("حزمة اختبار رقم " + autoCount)
            }
            handler.postDelayed(this, 3000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_range)

        linkType = findViewById(R.id.linkType)
        rssiText = findViewById(R.id.rssiText)
        distText = findViewById(R.id.distText)
        counters = findViewById(R.id.counters)
        peersBox = findViewById(R.id.peersBox)
        logText = findViewById(R.id.logText)
        autoBtn = findViewById(R.id.autoTest)

        findViewById<TextView>(R.id.back).setOnClickListener { finish() }
        findViewById<TextView>(R.id.sendTest).setOnClickListener {
            Mesh.send("حزمة اختبار")
            refresh()
        }
        autoBtn.setOnClickListener {
            auto = !auto
            autoCount = 0
            autoBtn.text = if (auto) "وقف الاختبار" else "اختبار مستمر"
            Mesh.addLog(if (auto) "بدأ الاختبار المستمر" else "وقف الاختبار المستمر")
            refresh()
        }

        handler.post(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        auto = false
    }

    private fun refresh() {
        val peers = Mesh.peers()
        var bestRssi = 0
        var bestTransport = "-"
        var bestPhy = "-"
        for (p in peers) {
            if (p.rssi != 0 && (bestRssi == 0 || p.rssi > bestRssi)) {
                bestRssi = p.rssi
                bestTransport = p.transport
                bestPhy = p.phy
            }
        }
        if (bestRssi == 0 && peers.isNotEmpty()) {
            bestTransport = peers[0].transport
            bestPhy = peers[0].phy
        }

        linkType.text = "الوصلة: " + Mesh.transportName(bestTransport) + " · " + bestPhy
        rssiText.text = if (bestRssi != 0) "RSSI: $bestRssi dBm" else "RSSI: — (Wi-Fi Aware مابيديش RSSI)"
        val dist = Mesh.estimateMeters(bestRssi)
        distText.text = if (dist > 0) "مسافة تقديرية: ~$dist متر" else "مسافة تقديرية: —"

        counters.text = "حزم مرسلة: " + Mesh.packetsSent +
            " · مستقبلة: " + Mesh.packetsRecv +
            " · ريلاي: " + Mesh.packetsRelayed +
            "\nأجهزة متوصلة: " + peers.size

        peersBox.removeAllViews()
        if (peers.isEmpty()) {
            val tv = TextView(this)
            tv.text = "مفيش أجهزة متوصلة"
            tv.setTextColor(ContextCompat.getColor(this, R.color.dim))
            tv.textSize = 12f
            peersBox.addView(tv)
        } else {
            for (p in peers) {
                val tv = TextView(this)
                val d = if (p.distance > 0) " · ~" + p.distance + "م" else ""
                val r = if (p.rssi != 0) " · " + p.rssi + " dBm" else ""
                tv.text = p.name + " · " + Mesh.transportName(p.transport) + " " + p.phy + r + d
                tv.setTextColor(ContextCompat.getColor(this, R.color.text))
                tv.textSize = 13f
                tv.setPadding(0, 8, 0, 8)
                peersBox.addView(tv)
            }
        }

        logText.text = Mesh.logText()
    }
}
