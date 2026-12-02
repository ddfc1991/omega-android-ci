package com.omegabot.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import android.util.Log
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.provider.ProviderFactory
import com.openminis.app.provider.openai.OpenAIProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * [omegabot 1.0.7] Debug-only (CI extra `ci_image_demo`) end-to-end check of the image
 * path WITHOUT a real key: a one-shot HTTP server on 127.0.0.1 plays Agnes AI's
 * /v1/images/generations (b64_json answer, wiki.agnes-ai.com format), and the REAL
 * OpenAIProvider.generateImage talks to it (request shape, Agnes quirks, b64 decode).
 * The decoded PNG is written into a seeded chat's attachments dir and the assistant
 * message carries the same `![生成的图片](minis://attachments/…)` markdown the
 * image_generate tool returns — so the gallery shot proves request → parse → save →
 * bubble rendering. Logcat tag OmegaImageCI: "PASS …" / "FAIL …".
 */
object OmegaImageGenDemo {
    private const val TAG = "OmegaImageCI"

    suspend fun run(ctx: Context, createSession: suspend (String) -> String, append: suspend (String, String, String) -> Unit) {
        val png = renderPng()
        val b64 = Base64.encodeToString(png, Base64.NO_WRAP)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        var seenBody = ""
        var seenPath = ""
        val t = thread(name = "omega-image-ci") {
            runCatching {
                server.soTimeout = 30_000
                server.accept().use { sock ->
                    // [1.0.7 fix] Read the request as BYTES: Content-Length counts bytes, and the
                    // Chinese prompt is multi-byte, so a char reader waited for chars that never came
                    // (the client then waited for our reply → the CI step timed out with no log).
                    sock.soTimeout = 20_000
                    val raw = sock.getInputStream()
                    fun line(): String? {
                        val b = java.io.ByteArrayOutputStream()
                        while (true) {
                            val c = raw.read()
                            if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8")
                            if (c == '\n'.code) return b.toString("UTF-8").trimEnd('\r')
                            b.write(c)
                        }
                    }
                    val first = line().orEmpty()
                    seenPath = first.split(' ').getOrNull(1).orEmpty()
                    var len = 0
                    while (true) {
                        val l = line() ?: break
                        if (l.isEmpty()) break
                        if (l.lowercase().startsWith("content-length:")) len = l.substringAfter(':').trim().toInt()
                    }
                    val buf = ByteArray(len)
                    var off = 0
                    while (off < len) { val n = raw.read(buf, off, len - off); if (n < 0) break; off += n }
                    seenBody = String(buf, 0, off, Charsets.UTF_8)
                    val body = JSONObject().put("created", System.currentTimeMillis() / 1000)
                        .put("data", JSONArray().put(JSONObject().put("url", JSONObject.NULL).put("b64_json", b64)
                            .put("revised_prompt", JSONObject.NULL))).toString().toByteArray()
                    val out = sock.getOutputStream()
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    out.write(body); out.flush()
                }
            }.onFailure { Log.w(TAG, "server: ${it.message}") }
            runCatching { server.close() }
        }
        val prompt = "一只在窗台上晒太阳的橘猫，水彩风，柔和午后光线"
        val result = runCatching {
            val inst = ProviderInstance(
                id = "omega-ci-agnes", label = "Agnes AI", providerType = ProviderType.openAI,
                credentialType = ProviderCredential.apiKey, customBaseURL = "http://127.0.0.1:${server.localPort}",
            )
            val model = LLMModel(id = "agnes-image-2.1-flash", displayName = "Agnes Image 2.1 Flash", provider = "Agnes AI")
            val p = ProviderFactory.create(inst, "ci-mock-key", model, ctx, sessionId = null) as OpenAIProvider
            p.generateImage(prompt)
        }
        t.join(5_000)
        val sentOk = runCatching {
            val j = JSONObject(seenBody)
            seenPath.endsWith("/v1/images/generations") && j.optString("model") == "agnes-image-2.1-flash" &&
                j.optBoolean("return_base64") && !j.has("response_format") && j.optString("size") == "1K"
        }.getOrDefault(false)
        val media = result.getOrNull()?.mediaAttachments?.firstOrNull()
        val sid = createSession("生图演示")
        append(sid, "user", part("画一只在窗台上晒太阳的橘猫，水彩风"))
        if (media == null || !sentOk) {
            Log.e(TAG, "FAIL sentOk=$sentOk path=$seenPath body=${seenBody.take(300)} err=${result.exceptionOrNull()?.message}")
            append(sid, "assistant", part("生图自检失败：${result.exceptionOrNull()?.message ?: "请求格式不符"}"))
            return
        }
        val dir = File(ctx.filesDir, "minis-sessions/$sid/attachments").apply { mkdirs() }
        val name = "model-use-agnes-image-2.1-flash-${System.currentTimeMillis() / 1000}-0.png"
        File(dir, name).writeBytes(media.data)
        Log.i(TAG, "PASS path=$seenPath bytes=${media.data.size} mime=${media.mimeType} body=$seenBody".take(400))
        append(sid, "assistant", part("画好了（agnes-image-2.1-flash）：\n\n![生成的图片](minis://attachments/$name)\n\n要不要再出一张 16:9 的壁纸版？"))
    }

    private fun part(s: String) = JSONArray().put(JSONObject().put("type", "text").put("value", s)).toString()

    /** A small procedural "watercolour cat on a sill" so the bubble has a real picture. */
    private fun renderPng(): ByteArray {
        val w = 768; val h = 768
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFFFFD9A8.toInt(), 0xFFF29C6B.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null
        p.color = 0xFFFFF4D6.toInt(); c.drawCircle(560f, 200f, 90f, p)
        p.color = 0xFF8C5A3C.toInt(); c.drawRect(0f, 560f, w.toFloat(), 600f, p)          // sill
        p.color = 0xFF6E4630.toInt(); c.drawRect(0f, 600f, w.toFloat(), h.toFloat(), p)
        p.color = 0xFFFFFFFF.toInt(); p.alpha = 70
        c.drawRect(60f, 60f, 70f, 560f, p); c.drawRect(60f, 300f, 708f, 310f, p); p.alpha = 255
        p.color = 0xFFE8823A.toInt()                                                     // cat body
        c.drawOval(RectF(250f, 400f, 520f, 580f), p)
        c.drawCircle(300f, 400f, 78f, p)                                                 // head
        val ear = Path().apply { moveTo(238f, 370f); lineTo(250f, 290f); lineTo(300f, 340f); close()
            moveTo(312f, 336f); lineTo(360f, 290f); lineTo(370f, 372f); close() }
        c.drawPath(ear, p)
        p.color = 0xFFC9652A.toInt(); p.strokeWidth = 10f; p.style = Paint.Style.STROKE
        c.drawArc(RectF(470f, 470f, 620f, 590f), 200f, 120f, false, p)                    // tail
        p.style = Paint.Style.FILL; p.color = 0xFF3A2A20.toInt()
        c.drawCircle(275f, 395f, 7f, p); c.drawCircle(328f, 395f, 7f, p)
        val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, out); bmp.recycle()
        return out.toByteArray()
    }
}
