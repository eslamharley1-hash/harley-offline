package com.harley.offline

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class DocActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_doc)
        val t = Style.theme(this)
        findViewById<LinearLayout>(R.id.docRoot).setBackgroundColor(t.bg)
        findViewById<LinearLayout>(R.id.docBar).setBackgroundColor(t.bar)

        val title = findViewById<TextView>(R.id.docTitle)
        val body = findViewById<TextView>(R.id.docBody)
        val scroll = findViewById<ScrollView>(R.id.docScroll)

        val which = intent.getStringExtra("doc") ?: "howto"
        if (which == "terms") {
            title.text = "شروط الاستعمال"
            title.setTextColor(t.accent)
            body.text = TERMS
        } else {
            title.text = "طريقة الاستعمال"
            title.setTextColor(t.accent)
            body.text = HOWTO
        }
        body.setTextColor(t.text)
        body.textSize = 14f
        body.setLineSpacing(6f, 1f)
        scroll.setBackgroundColor(t.bg)

        findViewById<TextView>(R.id.docBack).setOnClickListener { finish() }
    }

    companion object {
        val HOWTO = """
طريقة الاستعمال

1) نزّل التطبيق على الموبايلين اللي هتتكلم بينهم.
2) افتحه، اكتب اسمك، واضغط حفظ. أول جهاز يخلّص الإعداد بيبقى هو الأونر على جهازه.
3) اسمح بالصلاحيات: البلوتوث، الأجهزة القريبة، والموقع. أندرويد بيطلب الموقع عشان البلوتوث، والتطبيق مش بيستخدمه في أي حاجة تانية.
4) شغّل البلوتوث والواي فاي في الموبايلين، وسيب التطبيق مفتوح على الاتنين.
5) البحث بيبدأ لوحده. أول ما الجهاز التاني يقرّب، هتلاقي فوق مكتوب «في المدى دلوقتي: 1 جهاز».
6) اكتب رسالتك واضغط «بعت». الرسالة بتظهر عند التاني في نفس اللحظة.
7) تحت كل رسالة بتبعتلها بيظهر «وصلت لـ كام جهاز». اضغط على السطر تشوف مين استلم بالاسم. الريلاي مش بيتحسب، المستلم النهائي بس.
8) لو فيه جهاز تالت في النص، الرسالة بتعدّي عليه وتوصل من غير إنترنت.
9) شاشة اختبار المدى: نوع الوصلة (Coded أو 1M أو NAN)، وRSSI، ومسافة تقديرية، وعدد الحزم. زر «اختبار مستمر» بيبعت حزمة كل 3 ثواني عشان تقيس وانت ماشي في الشارع.
   • RSSI كل ما يكون أقرب للصفر يبقى الإشارة أقوى.
   • المسافة تقديرية، مش مقياس دقيق.
10) الأونر بس هو اللي عنده بند «الرتب» في القائمة: يكتب رتبة لأي جهاز متوصل أو يشيلها، والرتبة بتظهر جنب الاسم عند الكل.
11) المسافة الحقيقية: حوالي 500 متر في الهوا الطلق وانتوا شايفين بعض. بين العمارات أو جوه البيت أقل بكتير. المسافات الكبيرة (10–25 كم) محتاجة راديو LoRa، وده اختياري من الإعدادات.
12) التطبيق مش محتاج إنترنت للرسايل خالص.
        """.trimIndent()

        val TERMS = """
شروط الاستعمال

• التطبيق محلي: الرسايل بتتنقل بين الأجهزة بس. مفيش سيرفر بيخزن حاجة، ومفيش حساب ولا تسجيل.
• مش محتاج إنترنت للرسايل. الإنترنت مسموح بس عشان التحديث، ولو مفيش نت التحديث بيسكت تمامًا.
• استخدمه مع ناس تعرفهم وموافقين إنهم يتكلموا معاك.
• المطور مش مسؤول عن اللي بيبعته المستخدمين.
• التطبيق مقدّم زي ما هو، من غير أي ضمان.
• ممنوع استخدامه في أي حاجة غير قانونية.
        """.trimIndent()
    }
}
