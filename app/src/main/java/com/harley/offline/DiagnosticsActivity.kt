package com.harley.offline

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class DiagnosticsActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var state: TextView
    private lateinit var logView: TextView

    private val tick = object : Runnable {
        override fun run() {
            state.text = Diag.snapshot() + "\n\nآخر إعلانات اترصدت:\n" + Diag.scanDump()
            logView.text = Mesh.logText()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diag)
        val t = Style.theme(this)
        findViewById<LinearLayout>(R.id.diagRoot).setBackgroundColor(t.bg)
        findViewById<LinearLayout>(R.id.diagBar).setBackgroundColor(t.bar)
        findViewById<TextView>(R.id.diagTitle).setTextColor(t.accent)
        findViewById<TextView>(R.id.diagBack).setTextColor(t.accent)

        state = findViewById(R.id.diagState)
        logView = findViewById(R.id.diagLog)
        state.setTextColor(t.text)
        logView.setTextColor(t.dim)
        findViewById<ScrollView>(R.id.diagScroll).setBackgroundColor(t.bg)

        findViewById<TextView>(R.id.diagBack).setOnClickListener { finish() }
        handler.post(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }
}
