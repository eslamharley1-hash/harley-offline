package com.harley.offline

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private var myName = ""
    private var myId = ""
    private val nodeNames = HashMap<Long, String>()
    private val timeFmt = SimpleDateFormat("h:mm a", Locale.US)

    private lateinit var messagesBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var statusBluetooth: TextView
    private lateinit var statusLora: TextView
    private lateinit var rangeLine: TextView

    private val ackViews = HashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        messagesBox = findViewById(R.id.messagesBox)
        scroll = findViewById(R.id.scroll)
        input = findViewById(R.id.input)
        statusBluetooth = findViewById(R.id.statusBluetooth)
        statusLora = findViewById(R.id.statusLora)
        rangeLine = findViewById(R.id.rangeLine)

        val prefs = getSharedPreferences("harley", Context.MODE_PRIVATE)
        myName = prefs.getString("name", "") ?: ""
        myId = prefs.getString("id", "") ?: ""
        if (myId.isEmpty()) {
            myId = UUID.randomUUID().toString().replace("-", "").substring(0, 8)
            prefs.edit().putString("id", myId).apply()
        }

        Mesh.init(this)
        Mesh.isOwner = Prefs.b(this, "isOwner", false)
        Mesh.myRank = Prefs.s(this, "myRank", "")
        Mesh.addLog("التطبيق فتح · " + myId)

        findViewById<TextView>(R.id.menuBtn).setOnClickListener { showMenu() }
        findViewById<TextView>(R.id.send).setOnClickListener { sendMessage() }

        applyStyle()
        reloadChat()

        if (myName.isEmpty()) {
            askName()
        } else {
            ensurePermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        Mesh.onMessage = { m ->
            runOnUiThread {
                render(m, true)
                buzz()
            }
        }
        Mesh.onUpdate = { runOnUiThread { updateStatus() } }
        Mesh.onAck = { msgId -> runOnUiThread { refreshAck(msgId) } }
        if (myName.isNotEmpty()) reloadChat()
        updateStatus()
        checkUpdates()
    }

    override fun onPause() {
        super.onPause()
        Mesh.onMessage = null
        Mesh.onUpdate = null
        Mesh.onAck = null
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) Mesh.stop()
    }

    // ---------- الصلاحيات ----------

    private fun granted(p: String): Boolean =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun neededPermissions(): List<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) {
                list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                // أندرويد 12 و12L: Wi-Fi Aware محتاج الموقع
                list.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        } else {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return list
    }

    private fun bluetoothGranted(): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            return granted(Manifest.permission.BLUETOOTH_SCAN) &&
                granted(Manifest.permission.BLUETOOTH_ADVERTISE) &&
                granted(Manifest.permission.BLUETOOTH_CONNECT)
        }
        return granted(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun permissionLabel(p: String): String = when (p) {
        Manifest.permission.BLUETOOTH_SCAN -> "البحث بالبلوتوث"
        Manifest.permission.BLUETOOTH_ADVERTISE -> "الإعلان بالبلوتوث"
        Manifest.permission.BLUETOOTH_CONNECT -> "الاتصال بالبلوتوث"
        Manifest.permission.NEARBY_WIFI_DEVICES -> "الأجهزة القريبة (واي فاي)"
        Manifest.permission.ACCESS_FINE_LOCATION -> "الموقع (بيطلبه أندرويد للبلوتوث)"
        else -> p
    }

    private fun updatePermDiag() {
        val sb = StringBuilder()
        for (p in neededPermissions()) {
            sb.append(permissionLabel(p)).append(": ").append(if (granted(p)) "مسموح" else "مرفوض").append(" | ")
        }
        Diag.permissions = sb.toString().trim()
    }

    private fun ensurePermissions() {
        val missing = ArrayList<String>()
        for (p in neededPermissions()) {
            if (!granted(p)) missing.add(p)
        }
        updatePermDiag()
        if (missing.isEmpty()) {
            startMesh()
        } else {
            requestPermissions(missing.toTypedArray(), 77)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 77) {
            updatePermDiag()
            if (bluetoothGranted()) {
                startMesh()
                val missing = ArrayList<String>()
                for (p in neededPermissions()) if (!granted(p)) missing.add(permissionLabel(p))
                if (missing.isNotEmpty()) {
                    systemNote("شغال، بس ناقص: " + missing.joinToString(" و "))
                }
            } else {
                showPermissionHelp()
            }
        }
    }

    private fun showPermissionHelp() {
        val missing = ArrayList<String>()
        for (p in neededPermissions()) if (!granted(p)) missing.add(permissionLabel(p))
        val text = "التطبيق مش هيقدر يلاقي أجهزة من غير: " + missing.joinToString(" و ") +
            "\n\nافتح إعدادات التطبيق واسمح بيهم، وبعدين ارجع."
        AlertDialog.Builder(this)
            .setTitle("محتاج صلاحية")
            .setMessage(text)
            .setPositiveButton("افتح الإعدادات") { _, _ ->
                try {
                    val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    i.data = android.net.Uri.parse("package:" + packageName)
                    startActivity(i)
                } catch (e: Exception) {
                }
            }
            .setNegativeButton("بعدين", null)
            .show()
        Diag.lastError = "صلاحيات ناقصة: " + missing.joinToString(", ")
    }

    private fun startMesh() {
        Mesh.start(myId, myName)
        updateStatus()
        systemNote("بدأ البحث — أي حد جنبك فاتح التطبيق هيتوصل تلقائي")
    }

    private fun updateStatus() {
        val b = Mesh.ble?.peerCount() ?: 0
        val n = Mesh.nan?.peerCount() ?: 0
        statusBluetooth.text = "بلوتوث: $b · واي فاي: $n"
        statusLora.text = "لورا: " + Mesh.loraLabel
        val heard = Mesh.heardCount()
        val total = b + n
        val titleView = findViewById<TextView>(R.id.titleText)
        titleView.text = if (Mesh.myRank.isEmpty()) "هارلي أوفلاين" else "هارلي أوفلاين · " + Mesh.myRank
        rangeLine.text = when {
            total > 0 -> "في المدى: $total متوصل · $heard اتسمع"
            heard > 0 -> "في المدى: $heard اتسمع بس مش متوصل · افتح «التشخيص»"
            else -> "في المدى: مفيش حد · افتح «التشخيص»"
        }
        rangeLine.setTextColor(
            ContextCompat.getColor(
                this,
                if (total == 0) R.color.dim else R.color.gold
            )
        )
    }

    // ---------- الإرسال ----------

    private fun sendMessage() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        val m = Mesh.send(text)
        render(m, true)
        val b = Mesh.ble?.peerCount() ?: 0
        val n = Mesh.nan?.peerCount() ?: 0
        if (b == 0 && n == 0 && !Mesh.loraConnected) {
            systemNote("مفيش حد متوصل دلوقتي — الرسالة محفوظة")
        }
    }

    // ---------- العرض ----------

    private fun reloadChat() {
        messagesBox.removeAllViews()
        for (m in Mesh.loadHistory()) render(m, false)
        scrollToBottom()
    }

    private fun render(m: Msg, animate: Boolean) {
        val row = LayoutInflater.from(this).inflate(R.layout.item_message, messagesBox, false) as LinearLayout
        val bubble = row.findViewById<LinearLayout>(R.id.bubble)
        val nameView = row.findViewById<TextView>(R.id.msgName)
        val body = row.findViewById<TextView>(R.id.msgBody)
        val time = row.findViewById<TextView>(R.id.msgTime)

        val mine = m.senderId == myId
        row.gravity = if (mine) Gravity.END else Gravity.START
        val th = Style.theme(this)
        bubble.background = Style.bubble(mine, th)
        body.setTextColor(th.text)
        time.setTextColor(th.dim)
        nameView.setTextColor(th.accent)
        body.textSize = Style.fontSize(this)
        body.maxWidth = (resources.displayMetrics.widthPixels * 0.75).toInt()

        if (mine) {
            nameView.visibility = View.GONE
        } else {
            nameView.visibility = View.VISIBLE
            var rank = ""
            for (p in Mesh.peers()) {
                if (p.id == m.senderId) rank = p.rank
            }
            nameView.text = if (rank.isEmpty()) m.sender else m.sender + " · " + rank
        }
        body.text = m.text

        var tag = timeFmt.format(Date(m.ts))
        if (m.via != "me") tag = tag + " · " + Mesh.transportName(m.via)
        time.text = tag

        body.setOnLongClickListener {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("message", m.text))
                Toast.makeText(this, "اتنسخت", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
            }
            true
        }

        messagesBox.addView(row)
        if (mine) {
            val ackView = TextView(this)
            ackView.textSize = 10f
            ackView.setTextColor(ContextCompat.getColor(this, R.color.dim))
            ackView.setPadding(6, 2, 6, 2)
            ackView.gravity = Gravity.END
            ackView.setOnClickListener { showAcks(m.id) }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            messagesBox.addView(ackView, lp)
            ackViews[m.id] = ackView
            refreshAck(m.id)
        }
        if (animate) scrollToBottom()
    }

    private fun refreshAck(msgId: String) {
        val v = ackViews[msgId] ?: return
        val n = Mesh.acksFor(msgId).size
        v.text = if (n == 0) "وصلت لـ 0 · بتستنى تأكيد" else "وصلت لـ $n جهاز · اضغط للتفاصيل"
    }

    private fun showAcks(msgId: String) {
        val map = Mesh.acksFor(msgId)
        if (map.isEmpty()) {
            Toast.makeText(this, "لسه مفيش تأكيد وصول", Toast.LENGTH_SHORT).show()
            return
        }
        val names = StringBuilder()
        for (name in map.values) names.append("• ").append(name).append("\n")
        AlertDialog.Builder(this)
            .setTitle("وصلت لـ " + map.size + " جهاز")
            .setMessage(names.toString())
            .setPositiveButton("تمام", null)
            .show()
    }

    private fun scrollToBottom() {
        scroll.post {
            scroll.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun systemNote(text: String) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 11f
        tv.setTextColor(ContextCompat.getColor(this, R.color.dim))
        tv.gravity = Gravity.CENTER
        tv.setPadding(8, 10, 8, 10)
        messagesBox.addView(tv)
        scrollToBottom()
    }

    private fun buzz() {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {
        }
    }

    // ---------- القوائم ----------

    private fun askName() {
        val ed = EditText(this)
        ed.hint = "اسمك في الشلة"
        ed.setText(myName)
        ed.inputType = InputType.TYPE_CLASS_TEXT
        val dlg = AlertDialog.Builder(this)
            .setTitle("اسمك")
            .setMessage("الاسم ده اللي هيظهر لصحابك في الرسايل")
            .setView(ed)
            .setPositiveButton("حفظ") { _, _ ->
                val n = ed.text.toString().trim()
                if (n.isNotEmpty()) {
                    myName = n
                    getSharedPreferences("harley", Context.MODE_PRIVATE).edit().putString("name", n).apply()
                    if (!Prefs.b(this, "seenHelp", false)) {
                        Prefs.putBool(this, "seenHelp", true)
                        firstRunHelp()
                    }
                    if (!Prefs.b(this, "ownerClaimed", false)) {
                        Prefs.putBool(this, "ownerClaimed", true)
                        Prefs.putBool(this, "isOwner", true)
                        Mesh.isOwner = true
                        systemNote("إنت الأونر على الجهاز ده")
                    }
                    ensurePermissions()
                } else {
                    askName()
                }
            }
            .create()
        dlg.setCancelable(false)
        dlg.show()
    }

    private fun showMenu() {
        val base = arrayListOf(
            "اسمي", "اختبار المدى", "الشكل", "طريقة الاستعمال", "شروط الاستعمال", "التشخيص",
            "ربط راديو LoRa", "الإعدادات", "مسح الشات", "عن التطبيق"
        )
        if (Mesh.isOwner) base.add(1, "الرتب")
        val items = base.toTypedArray()
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (items[which]) {
                "اسمي" -> askName()
                "الرتب" -> showRanks()
                "الشكل" -> showAppearance()
                "التشخيص" -> startActivity(Intent(this, DiagnosticsActivity::class.java))
                "طريقة الاستعمال" -> openDoc("howto")
                "شروط الاستعمال" -> openDoc("terms")
                "اختبار المدى" -> startActivity(Intent(this, RangeActivity::class.java))
                "ربط راديو LoRa" -> showLoraDialog()
                "الإعدادات" -> showSettings()
                "مسح الشات" -> confirmClear()
                else -> about()
            }
        }.show()
    }

    private fun openDoc(which: String) {
        val i = Intent(this, DocActivity::class.java)
        i.putExtra("doc", which)
        startActivity(i)
    }

    private fun firstRunHelp() {
        AlertDialog.Builder(this)
            .setTitle("قبل ما تبدأ")
            .setMessage("اقرأ طريقة الاستعمال مرة واحدة، فيها كل حاجة عن الربط والمدى والأرقام اللي بتظهر في الشاشة.")
            .setPositiveButton("افتح الشرح") { _, _ -> openDoc("howto") }
            .setNegativeButton("بعدين", null)
            .show()
    }

    private fun applyStyle() {
        val t = Style.theme(this)
        findViewById<View>(R.id.root).setBackgroundColor(t.bg)
        findViewById<View>(R.id.topBar).setBackgroundColor(t.bar)
        findViewById<View>(R.id.bottomBar).setBackgroundColor(t.bar)
        findViewById<TextView>(R.id.titleText).setTextColor(t.accent)
        findViewById<TextView>(R.id.menuBtn).setTextColor(t.accent)
        statusBluetooth.setTextColor(t.dim)
        statusLora.setTextColor(t.dim)
        rangeLine.setTextColor(if ((Mesh.ble?.peerCount() ?: 0) + (Mesh.nan?.peerCount() ?: 0) == 0) t.dim else t.accent)
        input.setTextColor(t.text)
        input.setHintTextColor(t.dim)
        val send = findViewById<TextView>(R.id.send)
        val sg = android.graphics.drawable.GradientDrawable()
        sg.setColor(t.mine)
        sg.cornerRadius = 40f
        send.background = sg
        send.setTextColor(0xFFFFFFFF.toInt())
        val wp = Style.wallpaper(this)
        if (wp != null) scroll.setBackground(wp) else scroll.setBackgroundColor(t.bg)
    }

    private fun showAppearance() {
        val items = arrayOf("الثيم", "الخلفية", "حجم الخط", "لون الفقاعة (من الثيم)")
        AlertDialog.Builder(this).setTitle("الشكل").setItems(items) { _, which ->
            when (which) {
                0 -> {
                    val names = Style.themes.map { it.name }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("الثيم").setItems(names) { _, i ->
                        Prefs.putInt(this, "themeIdx", i)
                        applyStyle()
                        reloadChat()
                    }.show()
                }
                1 -> {
                    val names = ArrayList<String>()
                    names.add("بدون خلفية")
                    for (i in Style.wallpapers.indices) names.add("خلفية " + (i + 1))
                    AlertDialog.Builder(this).setTitle("الخلفية").setItems(names.toTypedArray()) { _, i ->
                        Prefs.putInt(this, "wallIdx", i - 1)
                        applyStyle()
                    }.show()
                }
                2 -> {
                    val names = arrayOf("صغير", "عادي", "كبير")
                    AlertDialog.Builder(this).setTitle("حجم الخط").setItems(names) { _, i ->
                        Prefs.putInt(this, "fontIdx", i)
                        applyStyle()
                        reloadChat()
                    }.show()
                }
                else -> {
                    AlertDialog.Builder(this)
                        .setTitle("لون الفقاعة")
                        .setMessage("لون فقاعتك بيتبع الثيم المختار. غيّر الثيم من فوق عشان تغيّر لون الفقاعة.")
                        .setPositiveButton("تمام", null)
                        .show()
                }
            }
        }.show()
    }

    private fun showRanks() {
        val peers = Mesh.peers()
        if (peers.isEmpty()) {
            Toast.makeText(this, "مفيش أجهزة متوصلة دلوقتي", Toast.LENGTH_SHORT).show()
            return
        }
        val names = ArrayList<String>()
        for (p in peers) {
            names.add((if (p.name.isEmpty()) p.id else p.name) + "  ·  " + (if (p.rank.isEmpty()) "عادي" else p.rank))
        }
        AlertDialog.Builder(this)
            .setTitle("رتب الأجهزة")
            .setItems(names.toTypedArray()) { _, which ->
                val p = peers[which]
                val ed = EditText(this)
                ed.hint = "اسم الرتبة (سيبه فاضي عشان تشيلها)"
                ed.setText(p.rank)
                AlertDialog.Builder(this)
                    .setTitle(if (p.name.isEmpty()) p.id else p.name)
                    .setView(ed)
                    .setPositiveButton("حفظ") { _, _ ->
                        Mesh.assignRank(p.id, ed.text.toString().trim())
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .setNegativeButton("قفل", null)
            .show()
    }

    private fun checkUpdates() {
        Updater.checkQuietly(this) { name, url ->
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("فيه تحديث " + name)
                    .setMessage("تحب تنزّله دلوقتي؟")
                    .setPositiveButton("نزّل") { _, _ -> Updater.downloadAndInstall(this, url) }
                    .setNegativeButton("بعدين", null)
                    .show()
            }
        }
    }

    private fun showSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(48, 32, 48, 16)

        val info = TextView(this)
        val nanOk = Mesh.nan?.isSupported() ?: false
        info.text = "Wi-Fi Aware: " + (if (nanOk) "مدعوم" else "مش مدعوم على الجهاز") +
            "\nبلوتوث Coded PHY: بيتم تفعيله بعد الاتصال\nصلاحية الإنترنت: مطلعة من التطبيق نهائيًا"
        info.setTextColor(ContextCompat.getColor(this, R.color.dim))
        info.textSize = 13f
        box.addView(info)

        val cb = CheckBox(this)
        cb.text = "تشغيل راديو LoRa (Meshtastic)"
        cb.setTextColor(ContextCompat.getColor(this, R.color.text))
        cb.isChecked = Mesh.lora != null
        cb.setOnCheckedChangeListener { _, checked ->
            if (checked) showLoraDialog() else {
                Mesh.lora?.disconnect()
                Mesh.lora = null
                Mesh.setLoraState("مقفول", false)
                updateStatus()
            }
        }
        box.addView(cb)

        AlertDialog.Builder(this)
            .setTitle("الإعدادات")
            .setView(box)
            .setPositiveButton("تمام", null)
            .show()
    }

    private val loraListener = object : LoraRadio.Listener {
        override fun onLoraState(state: String, connected: Boolean) {
            Mesh.setLoraState(state, connected)
            runOnUiThread { updateStatus() }
        }

        override fun onLoraText(fromNode: Long, text: String) {
            Mesh.onLoraText(fromNode, text, nodeNames[fromNode])
        }

        override fun onNodeName(num: Long, name: String) {
            nodeNames[num] = name
        }
    }

    private fun showLoraDialog() {
        try {
            Mesh.lora?.disconnect()
        } catch (e: Exception) {
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(48, 32, 48, 32)
        val hint = TextView(this)
        hint.text = "بيدور على راديو Meshtastic...\nشغّل الراديو وخليه جنب الموبايل"
        hint.setTextColor(ContextCompat.getColor(this, R.color.dim))
        box.addView(hint)

        val radio = LoraRadio(this, loraListener)
        Mesh.lora = radio

        val dlg = AlertDialog.Builder(this)
            .setTitle("راديو LoRa")
            .setView(box)
            .setNegativeButton("قفل") { _, _ -> radio.stopScan() }
            .create()
        dlg.show()

        radio.scan { name, address ->
            runOnUiThread {
                val b = TextView(this)
                b.text = name + "\n" + address
                b.textSize = 14f
                b.setPadding(12, 22, 12, 22)
                b.setOnClickListener {
                    radio.connect(address)
                    dlg.dismiss()
                }
                box.addView(b)
            }
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("مسح الشات")
            .setMessage("هتمسح الرسايل المحفوظة على الموبايل بس")
            .setPositiveButton("امسح") { _, _ ->
                Store(this).clear()
                messagesBox.removeAllViews()
            }
            .setNegativeButton("لا", null)
            .show()
    }

    private fun about() {
        AlertDialog.Builder(this)
            .setTitle("هارلي أوفلاين")
            .setMessage(
                "رسايل من غير إنترنت.\n\n" +
                    "• بلوتوث LE طويل المدى (Coded PHY) بين الموبايلات، والرسالة بتتنقل من جهاز لجهاز.\n" +
                    "• Wi-Fi Aware بالتوازي على الأجهزة اللي بتدعمه.\n" +
                    "• راديو Meshtastic LoRa اختياري للمسافات الكبيرة.\n" +
                    "• التطبيق مطلّع من الأصل صلاحية الإنترنت، فمستحيل يستخدم النت.\n\n" +
                    "معرّفي: " + myId +
                    "\nرتبتك: " + (if (Mesh.myRank.isEmpty()) "عادي" else Mesh.myRank) +
                    (if (Mesh.isOwner) "\nإنت الأونر على الجهاز ده" else "")
            )
            .setPositiveButton("تمام", null)
            .show()
    }
}
