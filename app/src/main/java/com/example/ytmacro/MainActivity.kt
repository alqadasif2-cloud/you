package com.example.ytmacro

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var repeatInput: EditText
    private lateinit var nameInput: EditText
    private lateinit var spinner: Spinner

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(10)
        b.layoutParams = lp
        return b
    }

    private fun label(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setPadding(0, dp(16), 0, 0)
        return t
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(20), dp(20), dp(20))

        val title = TextView(this)
        title.text = "YT Macro"
        title.textSize = 26f
        root.addView(title)

        status = TextView(this)
        status.textSize = 15f
        status.setPadding(0, dp(10), 0, dp(10))
        root.addView(status)

        root.addView(button("فتح يوتيوب الرسمي (وتسجيل الدخول بحساب جوجل)") { openYoutube() })
        root.addView(button("1) تفعيل خدمة إمكانية الوصول") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("إظهار / إخفاء زر لقطة الشاشة العائم 📷") {
            needService()?.toggleShot()
        })

        root.addView(label("اسم التسجيل الجديد:"))
        nameInput = EditText(this)
        nameInput.inputType = InputType.TYPE_CLASS_TEXT
        nameInput.hint = "مثال: تسجيل 1"
        root.addView(nameInput)
        root.addView(button("2) بدء التسجيل") { startRecording() })

        root.addView(label("التسجيلات المحفوظة:"))
        spinner = Spinner(this)
        root.addView(spinner)

        root.addView(label("عدد مرات التكرار:"))
        repeatInput = EditText(this)
        repeatInput.inputType = InputType.TYPE_CLASS_NUMBER
        repeatInput.setText("1")
        root.addView(repeatInput)

        root.addView(button("3) تشغيل التسجيل المحدد") { play() })
        root.addView(button("حذف التسجيل المحدد") {
            val n = selectedName()
            if (n != null) {
                MacroStore.delete(this, n)
                refresh()
            }
        })

        val help = TextView(this)
        help.text = "\nالطريقة: فعّل الخدمة ← اكتب اسمًا وابدأ التسجيل ← نفّذ نقراتك في يوتيوب " +
            "← اضغط الزر الأحمر «إيقاف وحفظ» ← اختر التسجيل هنا وحدد التكرار واضغط تشغيل."
        root.addView(help)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun selectedName(): String? {
        val n = spinner.selectedItem as? String
        if (n == null) Toast.makeText(this, "لا يوجد تسجيل محفوظ", Toast.LENGTH_SHORT).show()
        return n
    }

    private fun refresh() {
        val on = MacroService.instance != null
        val names = MacroStore.names(this)
        status.text = (if (on) "الخدمة: مفعّلة ✅" else "الخدمة: غير مفعّلة ❌") +
            "\nعدد التسجيلات: ${names.size}"
        val labels = names.map { it }
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinner.adapter = ad
    }

    private fun openYoutube() {
        val uri = Uri.parse("https://www.youtube.com")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.youtube"))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private fun needService(): MacroService? {
        val s = MacroService.instance
        if (s == null) {
            Toast.makeText(this, "فعّل خدمة YT Macro من إمكانية الوصول أولاً", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        return s
    }

    private fun startRecording() {
        val s = needService() ?: return
        var name = nameInput.text.toString().trim()
        if (name.isEmpty()) name = "تسجيل ${MacroStore.names(this).size + 1}"
        s.startRecord(name)
        openYoutube()
    }

    private fun play() {
        val s = needService() ?: return
        val name = selectedName() ?: return
        val n = repeatInput.text.toString().toIntOrNull() ?: 1
        openYoutube()
        Handler(Looper.getMainLooper()).postDelayed({ s.startPlay(name, n) }, 2500)
    }
}
