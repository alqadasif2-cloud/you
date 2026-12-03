package com.example.ytmacro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** حركة واحدة: نقرة أو سحب. الإحداثيات نسبية (0..1) لتناسب كل الشاشات. */
data class Stroke(
    val x1: Float, val y1: Float,
    val x2: Float, val y2: Float,
    val dur: Long, val gap: Long
)

class MacroService : AccessibilityService() {

    companion object {
        var instance: MacroService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var capture: View? = null
    private lateinit var capParams: WindowManager.LayoutParams
    private var stopBtn: View? = null

    private val strokes = mutableListOf<Stroke>()
    var recording = false
        private set
    var playing = false
        private set

    private var lastEnd = 0L
    private var sx = 0f
    private var sy = 0f
    private var ex = 0f
    private var ey = 0f
    private var st = 0L

    private var idx = 0
    private var remaining = 0
    private var recName = ""
    private var shotBtn: View? = null
    private var shotLp: WindowManager.LayoutParams? = null
    var shotShown = false
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        hideShot()
        stopAll()
        instance = null
        super.onDestroy()
    }

    private fun screen(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------- التسجيل ----------------

    fun startRecord(name: String) {
        if (recording || playing) return
        strokes.clear()
        recName = name
        recording = true
        lastEnd = SystemClock.uptimeMillis()

        capParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        val v = View(this)
        v.setBackgroundColor(Color.argb(25, 255, 0, 0))
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; ex = sx; ey = sy
                    st = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> { ex = e.rawX; ey = e.rawY }
                MotionEvent.ACTION_UP -> {
                    ex = e.rawX; ey = e.rawY
                    val now = SystemClock.uptimeMillis()
                    val dm = screen()
                    val w = dm.widthPixels.toFloat()
                    val h = dm.heightPixels.toFloat()
                    val s = Stroke(
                        (sx / w).coerceIn(0f, 1f), (sy / h).coerceIn(0f, 1f),
                        (ex / w).coerceIn(0f, 1f), (ey / h).coerceIn(0f, 1f),
                        (now - st).coerceIn(1L, 60000L),
                        (st - lastEnd).coerceAtLeast(0L)
                    )
                    lastEnd = now
                    strokes.add(s)
                    passThrough(s)
                }
            }
            true
        }
        capture = v
        wm.addView(v, capParams)
        refreshShot()
        showStopButton("⏹ إيقاف وحفظ التسجيل")
    }

    private fun setTouchable(t: Boolean) {
        val v = capture ?: return
        try {
            capParams.flags = if (t) {
                capParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                capParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            wm.updateViewLayout(v, capParams)
        } catch (e: Exception) { }
    }

    /** يمرّر الحركة المسجلة إلى التطبيق الذي تحتها (تُنفَّذ بعد رفع الإصبع). */
    private fun passThrough(s: Stroke) {
        setTouchable(false)
        val ok = dispatchGesture(build(s), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { setTouchable(true) }
            override fun onCancelled(g: GestureDescription?) { setTouchable(true) }
        }, null)
        if (!ok) setTouchable(true)
    }

    fun stopRecord() {
        if (!recording) return
        recording = false
        removeViews()
        MacroStore.save(this, recName, strokes)
        toast("تم حفظ «$recName» (${strokes.size} حركة)")
    }

    // ---------------- التشغيل ----------------

    fun startPlay(name: String, repeat: Int) {
        if (playing || recording) return
        strokes.clear()
        strokes.addAll(MacroStore.load(this, name))
        if (strokes.isEmpty()) { toast("لا يوجد تسجيل محفوظ"); return }
        playing = true
        remaining = repeat.coerceAtLeast(1)
        idx = 0
        showStopButton("⏹ إيقاف التشغيل")
        playNext()
    }

    private fun playNext() {
        if (!playing) return
        if (idx >= strokes.size) {
            remaining--
            idx = 0
            if (remaining <= 0) { stopPlay(); return }
            handler.postDelayed({ playNext() }, 800)
            return
        }
        val s = strokes[idx]
        handler.postDelayed({
            if (!playing) return@postDelayed
            val ok = dispatchGesture(build(s), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { idx++; playNext() }
                override fun onCancelled(g: GestureDescription?) { idx++; playNext() }
            }, null)
            if (!ok) { idx++; playNext() }
        }, s.gap)
    }

    fun stopPlay() {
        if (!playing) return
        playing = false
        handler.removeCallbacksAndMessages(null)
        removeViews()
        toast("انتهى التشغيل")
    }

    private fun stopAll() {
        recording = false
        playing = false
        handler.removeCallbacksAndMessages(null)
        removeViews()
    }

    // ---------------- مساعدات ----------------

    private fun build(s: Stroke): GestureDescription {
        val dm = screen()
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val x1 = (s.x1 * w).coerceIn(1f, w - 1)
        val y1 = (s.y1 * h).coerceIn(1f, h - 1)
        val x2 = (s.x2 * w).coerceIn(1f, w - 1)
        val y2 = (s.y2 * h).coerceIn(1f, h - 1)
        val p = Path()
        p.moveTo(x1, y1)
        val swipe = abs(x2 - x1) > 12f || abs(y2 - y1) > 12f
        if (swipe) p.lineTo(x2, y2) else p.lineTo(x1 + 1f, y1)
        val d = if (swipe) s.dur.coerceAtLeast(50L) else s.dur.coerceIn(40L, 60000L)
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, d))
            .build()
    }

    private fun showStopButton(label: String) {
        val tv = TextView(this)
        tv.text = label
        tv.setTextColor(Color.WHITE)
        tv.setBackgroundColor(Color.parseColor("#D32F2F"))
        tv.textSize = 14f
        tv.setPadding(36, 24, 36, 24)
        tv.setOnClickListener {
            if (recording) stopRecord() else if (playing) stopPlay()
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.y = 200
        lp.x = 16
        stopBtn = tv
        wm.addView(tv, lp)
    }

    private fun removeViews() {
        try { capture?.let { wm.removeView(it) } } catch (e: Exception) { }
        try { stopBtn?.let { wm.removeView(it) } } catch (e: Exception) { }
        capture = null
        stopBtn = null
    }

    // ---------------- زر لقطة الشاشة العائم ----------------

    fun toggleShot() {
        if (shotShown) hideShot() else showShot()
    }

    private fun showShot() {
        if (shotBtn != null) return
        val tv = TextView(this)
        tv.text = "📷"
        tv.textSize = 26f
        tv.setTextColor(Color.WHITE)
        tv.gravity = Gravity.CENTER
        tv.setBackgroundColor(Color.parseColor("#AA1565C0"))
        tv.setPadding(28, 18, 28, 18)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 20
        lp.y = 500
        var dx = 0f
        var dy = 0f
        var ox = 0
        var oy = 0
        var moved = false
        tv.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - dx).toInt()
                    val my = (e.rawY - dy).toInt()
                    if (abs(mx) > 12 || abs(my) > 12) moved = true
                    if (moved) {
                        lp.x = ox + mx
                        lp.y = oy + my
                        try { wm.updateViewLayout(tv, lp) } catch (ex: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) takeShot()
            }
            true
        }
        shotBtn = tv
        shotLp = lp
        shotShown = true
        wm.addView(tv, lp)
    }

    private fun hideShot() {
        try { shotBtn?.let { wm.removeView(it) } } catch (e: Exception) { }
        shotBtn = null
        shotLp = null
        shotShown = false
    }

    /** يعيد الزر فوق طبقة التسجيل. */
    private fun refreshShot() {
        if (!shotShown) return
        val tv = shotBtn ?: return
        val lp = shotLp ?: return
        try {
            wm.removeView(tv)
            wm.addView(tv, lp)
        } catch (e: Exception) { }
    }

    private fun takeShot() {
        if (Build.VERSION.SDK_INT < 28) {
            toast("لقطة الشاشة تتطلب أندرويد 9 أو أحدث")
            return
        }
        val btn = shotBtn
        val stop = stopBtn
        val cap = capture
        btn?.visibility = View.INVISIBLE
        stop?.visibility = View.INVISIBLE
        cap?.visibility = View.INVISIBLE
        handler.postDelayed({
            val ok = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (!ok) toast("تعذّر أخذ اللقطة")
            handler.postDelayed({
                btn?.visibility = View.VISIBLE
                stop?.visibility = View.VISIBLE
                cap?.visibility = View.VISIBLE
            }, 1500)
        }, 300)
    }
}
