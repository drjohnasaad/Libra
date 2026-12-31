// Libra 1.5: one QuickJS context for a plugin, with the web functions that Asabunko's host.js needs (Android).
// The JavaScript (libraries.js, host.js, lnreader.js, paperback.js) is Asabunko's, shared with the iPhone app;
// this runtime follows JSRuntime.swift of Asabunko by Stiven Gjekaj (GPL-3.0-or-later). Modifications (C) 2026 John Saad.
package com.johnsaad.libra

import android.content.Context
import android.text.Html
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class PluginJs(private val pluginId: String, private val ctxApp: Context) {
    // QuickJS runs on the stack of its thread, and the bundled libraries go deep, so the thread gets a large stack.
    private val executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(null, r, "libra-js-$pluginId", 16L shl 20) }
    private lateinit var js: QuickJSContext
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private val next = AtomicInteger(0)
    @Volatile private var closed = false

    companion object {
        @Volatile private var loaded = false
        fun asset(ctx: Context, name: String): String = ctx.assets.open(name).bufferedReader().readText()
        fun charset(label: String): Charset {
            val l = label.trim().trim('"', '\'').lowercase()
            val name = when (l) {
                "gb2312", "gbk", "x-gbk", "chinese", "gb18030" -> "GB18030"
                "shift_jis", "shift-jis", "sjis", "x-sjis", "windows-31j" -> "Shift_JIS"
                "euc-kr", "korean", "windows-949", "ks_c_5601-1987" -> "EUC-KR"
                "big5", "big5-hkscs" -> "Big5"
                "latin1", "iso-8859-1", "windows-1252", "cp1252", "ascii", "us-ascii" -> "windows-1252"
                "", "utf8" -> "UTF-8"
                else -> l
            }
            return try { Charset.forName(name) } catch (e: Exception) { Charsets.UTF_8 }
        }
    }

    private fun <T> onJs(block: () -> T): T = executor.submit<T> { block() }.get(90, TimeUnit.SECONDS)

    /** Starts the context with the bridge, the bundled libraries and host.js. `paperback` adds the natives of Paperback. */
    fun start(paperback: Boolean) {
        onJs {
            if (!loaded) { QuickJSLoader.init(); loaded = true }
            js = QuickJSContext.create()
            js.setMaxStackSize(12 shl 20)
            install(paperback)
            js.evaluate(asset(ctxApp, "plugins/android_bridge.js"), "android_bridge.js")
            if (paperback) js.evaluate("__androidPaperback()", "pb.js")
            js.evaluate(asset(ctxApp, "libraries.js"), "libraries.js")
            js.evaluate(asset(ctxApp, "host.js"), "host.js")
        }
    }

    fun evaluate(code: String, file: String) { onJs { js.evaluate(code, file) } }
    fun evaluateAsset(name: String) { onJs { js.evaluate(asset(ctxApp, name), name) } }

    /** Calls the function whose source is `fn` with JSON arguments; the answer is JSON text. */
    suspend fun invoke(fn: String, vararg args: Any?): String {
        if (closed) throw IOException("The plugin was stopped.")
        val id = next.incrementAndGet()
        val d = CompletableDeferred<String>()
        waiting[id] = d
        val argsJson = JSONArray().apply { args.forEach { put(it ?: JSONObject.NULL) } }.toString()
        executor.execute {
            try { js.evaluate("__androidInvoke($id, ${JSONObject.quote(fn)}, ${JSONObject.quote(argsJson)})", "invoke.js") }
            catch (e: Throwable) { waiting.remove(id)?.completeExceptionally(IOException(e.message ?: "The plugin failed.")) }
        }
        return try { withTimeout(60_000) { d.await() } } finally { waiting.remove(id) }
    }

    fun close() {
        closed = true
        waiting.values.forEach { it.completeExceptionally(IOException("The plugin was stopped.")) }
        executor.execute { try { js.destroy() } catch (_: Throwable) {} }
        executor.shutdown()
    }

    private fun callGlobal(name: String, vararg args: Any?) {
        if (closed) return
        try { js.globalObject.getJSFunction(name)?.let { f -> f.call(*args); f.release() } } catch (_: Throwable) {}
    }

    private fun bytes(v: Any?): ByteArray = when (v) { is ByteArray -> v; is String -> v.toByteArray(); else -> ByteArray(0) }

    private fun install(paperback: Boolean) {
        val a = js.createNewJSObject()
        a.setProperty("fetch", JSCallFunction { p -> fetch((p[0] as Number).toInt(), p[1] as String, p[2] as String, p[3] as String, p.getOrNull(4) as? ByteArray); null })
        a.setProperty("decode", JSCallFunction { p -> String(bytes(p[0]), charset(p.getOrNull(1) as? String ?: "utf-8")) })
        a.setProperty("encode", JSCallFunction { p -> (p[0] as String).toByteArray(charset(p.getOrNull(1) as? String ?: "utf-8")) })
        a.setProperty("timer", JSCallFunction { p ->
            val id = (p[0] as Number).toInt(); val ms = (p[1] as Number).toLong()
            executor.schedule({ callGlobal("__timerFire", id) }, ms, TimeUnit.MILLISECONDS); null
        })
        a.setProperty("log", JSCallFunction { _ -> null })
        a.setProperty("done", JSCallFunction { p ->
            val id = (p[0] as Number).toInt(); val ok = p[1] as? Boolean ?: false; val v = String(bytes(p[2]), Charsets.UTF_8)
            waiting.remove(id)?.let { if (ok) it.complete(v) else it.completeExceptionally(IOException(v)) }; null
        })
        if (paperback) installPaperback(a)
        js.globalObject.setProperty("__android", a)
        a.release()
    }

    /** Every request of the plugin goes through PluginGuard.client, whose interceptor checks each hop. */
    private fun fetch(id: Int, url: String, method: String, headersJson: String, body: ByteArray?) {
        val b = Request.Builder().tag(PluginTag::class.java, PluginTag(pluginId))
        try {
            b.url(url)
            val h = JSONObject(headersJson)
            var type: String? = null
            h.keys().forEach { k -> val v = h.optString(k); if (k.equals("content-type", true)) type = v; b.header(k, v) }
            if (h.keys().asSequence().none { it.equals("user-agent", true) }) b.header("User-Agent", PluginGuard.userAgent)
            val m = method.uppercase()
            val rb = if (m == "GET" || m == "HEAD") null else (body ?: ByteArray(0)).toRequestBody(type?.toMediaTypeOrNull())
            b.method(m, rb)
        } catch (e: Exception) {
            executor.execute { callGlobal("__androidFetchDone", id, "Bad request: ${e.message}", 0, "", "{}", null) }; return
        }
        PluginGuard.client.newCall(b.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                executor.execute { callGlobal("__androidFetchDone", id, e.message ?: "The request failed.", 0, "", "{}", null) }
            }
            override fun onResponse(call: Call, response: Response) {
                val data = try { response.body?.bytes() ?: ByteArray(0) } catch (e: Exception) { ByteArray(0) }
                val hs = JSONObject(); response.headers.names().forEach { n -> hs.put(n.lowercase(), response.headers.values(n).joinToString(", ")) }
                val status = response.code; val final = response.request.url.toString()
                response.close()
                executor.execute { callGlobal("__androidFetchDone", id, null, status, final, hs.toString(), data) }
            }
        })
    }

    // MARK: Paperback natives (as Paperback.swift of Asabunko)

    private val prefs by lazy { ctxApp.getSharedPreferences("plugin." + pluginId.replace('/', '_'), Context.MODE_PRIVATE) }

    private fun installPaperback(a: com.whl.quickjs.wrapper.JSObject) {
        val none = "\u0000"
        a.setProperty("pbUserAgent", JSCallFunction { _ -> PluginGuard.userAgent })
        a.setProperty("pbStateGet", JSCallFunction { p -> prefs.getString((if (p[1] == true) "s." else "p.") + p[0], none) ?: none })
        a.setProperty("pbStateSet", JSCallFunction { p ->
            val k = (if (p[2] == true) "s." else "p.") + p[0]; val v = p[1] as? String
            prefs.edit().apply { if (v == null || v == none) remove(k) else putString(k, v) }.apply(); null
        })
        a.setProperty("pbStateReset", JSCallFunction { _ -> prefs.edit().apply { prefs.all.keys.filter { it.startsWith("p.") }.forEach { remove(it) } }.apply(); null })
        a.setProperty("pbBase64Encode", JSCallFunction { p -> android.util.Base64.encodeToString(bytes(p[0]), android.util.Base64.NO_WRAP) })
        a.setProperty("pbBase64Decode", JSCallFunction { p ->
            var clean = (p[0] as String).filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/')
            while (clean.length % 4 != 0) clean += "="
            val d = try { android.util.Base64.decode(clean, android.util.Base64.DEFAULT) } catch (e: Exception) { null }
            when {
                d == null -> none
                else -> { val t = String(d, Charsets.UTF_8); if (t.toByteArray(Charsets.UTF_8).contentEquals(d)) t else d }
            }
        })
        fun digest(name: String, data: ByteArray): ByteArray = MessageDigest.getInstance(when (name.uppercase()) {
            "MD5" -> "MD5"; "SHA-1" -> "SHA-1"; "SHA-384" -> "SHA-384"; "SHA-512" -> "SHA-512"; else -> "SHA-256"
        }).digest(data)
        a.setProperty("pbDigest", JSCallFunction { p -> digest(p[0] as String, bytes(p[1])) })
        a.setProperty("pbDigestHex", JSCallFunction { p -> digest(p[0] as String, bytes(p[1])).joinToString("") { "%02x".format(it) } })
        a.setProperty("pbAes", JSCallFunction { p ->
            try {
                val name = p[0] as String; val enc = p[1] == true
                val key = SecretKeySpec(bytes(p[2]), "AES"); val iv = bytes(p[3]); val data = bytes(p[4]); val extra = p.getOrNull(5) as? ByteArray
                val mode = if (enc) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
                when (name) {
                    "AES-GCM" -> Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, key, GCMParameterSpec(128, iv)); extra?.let { updateAAD(it) }; doFinal(data) }
                    "AES-CBC" -> Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(mode, key, IvParameterSpec(iv)); doFinal(data) }
                    else -> null
                }
            } catch (e: Exception) { null }
        })
        a.setProperty("pbEntities", JSCallFunction { p ->
            val t = p[0] as String
            if (!t.contains('&')) t else Html.fromHtml(t.replace("<", "&lt;"), Html.FROM_HTML_MODE_LEGACY).toString()
        })
        a.setProperty("pbRandom", JSCallFunction { p -> ByteArray((p[0] as Number).toInt().coerceIn(0, 65536)).also { SecureRandom().nextBytes(it) } })
        a.setProperty("pbUuid", JSCallFunction { _ -> UUID.randomUUID().toString() })
    }
}
