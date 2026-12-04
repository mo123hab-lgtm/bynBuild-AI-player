package com.gameai.game_ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class FatalError(msg: String) : Exception(msg)

class GameAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: GameAccessibilityService? = null
        @Volatile var running = false
        private val logs = ArrayList<String>()
        fun log(m: String) = synchronized(logs) {
            logs.add(m)
            if (logs.size > 150) logs.removeAt(0)
        }
        fun snapshot(): List<String> = synchronized(logs) { ArrayList(logs) }
        fun clearLogs() = synchronized(logs) { logs.clear() }
    }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private var worker: Thread? = null
    @Volatile private var gen = 0

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean {
        stopAgent(null); instance = null
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        stopAgent(null); instance = null
        super.onDestroy()
    }

    fun startAgent(provider: String, key: String, model: String, goal: String, intervalMs: Long) {
        if (running) return
        running = true
        clearLogs()
        val my = ++gen
        showOverlay()
        worker = Thread { loop(my, provider, key, model, goal, intervalMs) }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stopAgent(msg: String?) {
        gen++
        running = false
        worker?.interrupt()
        hideOverlay()
        if (msg != null) log("⏹ $msg")
    }

    private fun alive(my: Int) = running && my == gen

    private fun loop(my: Int, provider: String, key: String, model: String, goal: String, intervalMs: Long) {
        try {
            log("⏳ سيبدأ بعد 6 ثوانٍ، افتح اللعبة الآن")
            Thread.sleep(6000)
            log("▶️ بدأ التشغيل")
            val history = ArrayList<String>()
            var errors = 0
            while (alive(my)) {
                try {
                    val bmp = screenshot() ?: throw Exception("تعذر التقاط الشاشة (قد تكون اللعبة تمنع التصوير)")
                    val w = bmp.width
                    val h = bmp.height
                    val b64 = encode(bmp)
                    bmp.recycle()
                    val reply = ask(provider, key, model, prompt(goal, history), b64)
                    if (!alive(my)) break
                    val json = parse(reply)
                    val thought = json.optString("thought")
                    log("🧠 $thought")
                    history.add(thought)
                    if (history.size > 6) history.removeAt(0)
                    val acts = json.optJSONArray("actions") ?: JSONArray()
                    for (i in 0 until minOf(acts.length(), 3)) {
                        if (!alive(my)) break
                        perform(acts.getJSONObject(i), w, h)
                    }
                    errors = 0
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: FatalError) {
                    log("❌ ${e.message}")
                    break
                } catch (e: IOException) {
                    errors++
                    log("⚠️ لا يوجد اتصال بالإنترنت أو الخادم لا يستجيب")
                    Thread.sleep(3000)
                } catch (e: Exception) {
                    errors++
                    log("⚠️ ${e.message}")
                    Thread.sleep(2500)
                }
                if (errors >= 8) {
                    log("❌ توقف بسبب تكرار الأخطاء")
                    break
                }
                Thread.sleep(intervalMs)
            }
        } catch (e: InterruptedException) {
        } finally {
            if (my == gen) {
                running = false
                hideOverlay()
                log("⏹ توقف")
            }
        }
    }

    private fun prompt(goal: String, history: List<String>): String =
        "You are playing a mobile game on an Android phone for the user, like a real human player. " +
        "You receive a screenshot every step.\nUSER GOAL: $goal\n" +
        "Recent steps: ${if (history.isEmpty()) "none" else history.joinToString(" | ")}\n" +
        "Reply with ONLY one JSON object: {\"thought\":\"short reason in Arabic\",\"actions\":[...]}\n" +
        "Action types: {\"type\":\"tap\",\"x\":0.5,\"y\":0.5} | {\"type\":\"hold\",\"x\":..,\"y\":..,\"ms\":800} | " +
        "{\"type\":\"swipe\",\"x1\":..,\"y1\":..,\"x2\":..,\"y2\":..,\"ms\":300} | {\"type\":\"wait\",\"ms\":500}\n" +
        "Coordinates are normalized 0..1 relative to the screenshot (0,0 = top-left). Max 3 actions per step. " +
        "Aim at the center of the target. Use wait if nothing needs doing (loading, animation). " +
        "Never tap purchase, payment, login, or permission buttons."

    private fun screenshot(): Bitmap? {
        var out: Bitmap? = null
        val latch = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    out = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                } finally {
                    r.hardwareBuffer.close()
                }
                latch.countDown()
            }
            override fun onFailure(errorCode: Int) { latch.countDown() }
        })
        latch.await(6, TimeUnit.SECONDS)
        return out
    }

    private fun encode(src: Bitmap): String {
        val scale = 1024f / maxOf(src.width, src.height)
        val b = if (scale < 1f)
            Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
        else src
        val bo = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 70, bo)
        if (b !== src) b.recycle()
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
    }

    private fun ask(provider: String, key: String, model: String, prompt: String, b64: String): String {
        val claude = provider == "claude"
        val url = if (claude) "https://api.anthropic.com/v1/messages"
        else "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val body = if (claude) {
            JSONObject().put("model", model).put("max_tokens", 500).put(
                "messages", JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "content", JSONArray()
                            .put(JSONObject().put("type", "image").put("source",
                                JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
                            .put(JSONObject().put("type", "text").put("text", prompt))
                    )
                )
            )
        } else {
            JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(JSONObject().put("inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", b64))))))
                .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (claude) {
                c.setRequestProperty("x-api-key", key)
                c.setRequestProperty("anthropic-version", "2023-06-01")
            } else c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 429) throw Exception("تجاوزت حد الاستخدام (429)، سأعيد المحاولة")
            if (code in 400..499) throw FatalError("خطأ $code: ${errMsg(text)}")
            if (code != 200) throw IOException("HTTP $code")
            return try {
                val j = JSONObject(text)
                if (claude) j.getJSONArray("content").getJSONObject(0).getString("text")
                else j.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    .getJSONArray("parts").getJSONObject(0).getString("text")
            } catch (e: Exception) {
                throw Exception("رد غير متوقع من الخادم")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun errMsg(t: String): String = try {
        JSONObject(t).getJSONObject("error").getString("message").take(160)
    } catch (e: Exception) { t.take(160) }

    private fun parse(reply: String): JSONObject {
        val s = reply.indexOf('{')
        val e = reply.lastIndexOf('}')
        if (s < 0 || e <= s) throw Exception("رد غير مفهوم من الذكاء الاصطناعي")
        return JSONObject(reply.substring(s, e + 1))
    }

    private fun perform(a: JSONObject, w: Int, h: Int) {
        fun px(v: Double, max: Int, jitter: Boolean): Float {
            val j = if (jitter) Random.nextFloat() * 6f - 3f else 0f
            return (v.coerceIn(0.0, 1.0).toFloat() * max + j).coerceIn(0f, (max - 1).toFloat())
        }
        when (a.optString("type")) {
            "tap" -> {
                val x = px(a.getDouble("x"), w, true)
                val y = px(a.getDouble("y"), h, true)
                gesture(x, y, x, y, Random.nextLong(40, 90))
                log("👆 نقرة (${x.toInt()}, ${y.toInt()})")
            }
            "hold" -> {
                val x = px(a.getDouble("x"), w, true)
                val y = px(a.getDouble("y"), h, true)
                gesture(x, y, x, y, a.optLong("ms", 800).coerceIn(100, 5000))
                log("✋ ضغط مطوّل")
            }
            "swipe" -> {
                gesture(
                    px(a.getDouble("x1"), w, true), px(a.getDouble("y1"), h, true),
                    px(a.getDouble("x2"), w, true), px(a.getDouble("y2"), h, true),
                    a.optLong("ms", 300).coerceIn(100, 3000)
                )
                log("👉 سحب")
            }
            "wait" -> Thread.sleep(a.optLong("ms", 500).coerceIn(50, 5000))
        }
        Thread.sleep(Random.nextLong(80, 200))
    }

    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val p = Path().apply {
            moveTo(x1, y1)
            if (x1 != x2 || y1 != y2) lineTo(x2, y2)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
        val latch = CountDownLatch(1)
        val ok = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (!ok) throw Exception("تعذر تنفيذ اللمسة")
        latch.await(ms + 2000, TimeUnit.MILLISECONDS)
    }

    private fun showOverlay() {
        main.post {
            if (overlay == null) {
                try {
                    val tv = TextView(this).apply {
                        text = "⏹ إيقاف"
                        setTextColor(Color.WHITE)
                        textSize = 13f
                        setPadding(28, 14, 28, 14)
                        setBackgroundColor(0xCCD32F2F.toInt())
                        setOnClickListener { stopAgent("تم الإيقاف من الزر") }
                    }
                    val lp = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.END
                        y = 120
                    }
                    (getSystemService(WINDOW_SERVICE) as WindowManager).addView(tv, lp)
                    overlay = tv
                } catch (e: Exception) {
                    log("تعذر إظهار زر الإيقاف")
                }
            }
        }
    }

    private fun hideOverlay() {
        main.post {
            overlay?.let {
                try {
                    (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
                } catch (e: Exception) {
                }
            }
            overlay = null
        }
    }
}
