package com.johnsaad.libra

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Share: the book file (with a readable name), a link, a quote card, highlights as Markdown. */
object Share {
    private const val AUTH = "com.johnsaad.libra.files"
    fun mime(format: String) = when (format.lowercase()) {
        "epub" -> "application/epub+zip"; "pdf" -> "application/pdf"; "mobi", "azw3" -> "application/x-mobipocket-ebook"; "fb2" -> "application/x-fictionbook+xml"
        "cbz" -> "application/vnd.comicbook+zip"; "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; "txt" -> "text/plain"
        "html", "wikisource" -> "text/html"; else -> "application/octet-stream"
    }
    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(90)

    fun file(ctx: Context, b: LibraryBook) {
        val src = LibraryStore.file(b)
        if (!src.exists()) { link(ctx, b.title, b.author, b.origin); return }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val ext = if (b.format == "wikisource") "html" else b.format
        val dst = File(dir, safe(if (b.author.isEmpty()) b.title else "${b.title} - ${b.author}") + "." + ext)
        src.copyTo(dst, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, AUTH, dst)
        val send = Intent(Intent.ACTION_SEND).apply { type = mime(b.format); putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, b.title); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val view = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mime(b.format)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        ctx.startActivity(Intent.createChooser(send, "Share “${b.title}”").putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(Intent.createChooser(view, "Open in…"))))
    }

    fun linkText(title: String, author: String, url: String?): String =
        "📖 $title" + (if (author.isNotEmpty()) " — $author" else "") + (if (!url.isNullOrEmpty() && url.startsWith("http")) "\n$url" else "") + "\n\nFound with Libra · free, legal books"

    fun link(ctx: Context, title: String, author: String, url: String?) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, linkText(title, author, url)) }, "Share link"))
    }

    /** A pretty quote card (Arabic right-to-left handled by StaticLayout's bidi). */
    fun quote(ctx: Context, text: String, book: String, author: String) {
        val w = 1080; val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val hue = (book.hashCode() and 0xff) / 255f * 360f
        val top = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.45f, 0.30f))
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), top, android.graphics.Color.BLACK, Shader.TileMode.CLAMP) })
        val rtl = TextTools.looksArabic(text)
        val serif = try { Typeface.createFromAsset(ctx.assets, if (rtl) "fonts/NotoNaskhArabic.ttf" else "fonts/Literata.ttf") } catch (e: Exception) { Typeface.SERIF }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = if (text.length > 300) 40f else 54f; typeface = serif }
        val mark = TextPaint(tp).apply { textSize = 160f; alpha = 110 }
        c.drawText(if (rtl) "”" else "“", if (rtl) w - 150f else 70f, 230f, mark)
        val layout = StaticLayout.Builder.obtain(text.take(700), 0, text.take(700).length, tp, w - 160)
            .setAlignment(if (rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(8f, 1f).setMaxLines(16).build()
        c.save(); c.translate(80f, 280f); layout.draw(c); c.restore()
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 38f; typeface = Typeface.DEFAULT_BOLD }
        val dim = TextPaint(small).apply { textSize = 32f; typeface = Typeface.DEFAULT; alpha = 190 }
        c.drawText(book.take(48), 80f, h - 170f, small)
        if (author.isNotEmpty()) c.drawText(author.take(56), 80f, h - 120f, dim)
        c.drawText("Libra", w - 180f, h - 70f, TextPaint(dim).apply { alpha = 120 })
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "quote.png"); f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(ctx, AUTH, f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_TEXT, "“$text”\n— $book" + (if (author.isNotEmpty()) ", $author" else ""))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share quote"))
    }

    fun highlights(ctx: Context, b: LibraryBook, titles: List<String> = emptyList()) {
        val sb = StringBuilder("# ${b.title}\n"); if (b.author.isNotEmpty()) sb.append("_${b.author}_\n"); sb.append("\n")
        for (h in b.highlights.sortedWith(compareBy({ it.chapter }, { it.date }))) {
            sb.append("> ${h.text.replace("\n", " ")}\n\n— ${titles.getOrNull(h.chapter)?.ifEmpty { null } ?: "Page/section ${h.chapter + 1}"}\n")
            if (h.note.isNotEmpty()) sb.append("\n**Note:** ${h.note}\n")
            sb.append("\n---\n\n")
        }
        val f = File(File(ctx.cacheDir, "share").apply { mkdirs() }, safe(b.title) + " - highlights.md"); f.writeText(sb.toString())
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"; putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, AUTH, f)); putExtra(Intent.EXTRA_TEXT, sb.toString()); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Export highlights"))
    }
}

// MARK: - Update check (GitHub latest release; body starts with "ios: X.Y" / "android: X.Y")

data class LibraRelease(val version: String, val notes: String, val page: String, val apk: String?)

object Updates {
    var available by androidx.compose.runtime.mutableStateOf<LibraRelease?>(null)
    var progress by androidx.compose.runtime.mutableStateOf<Float?>(null)
    var enabled: Boolean
        get() = LibraryStore.prefStr("checkUpdates", "1") == "1"
        set(v) = LibraryStore.setPrefStr("checkUpdates", if (v) "1" else "0")
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }; val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }

    suspend fun fetch(): LibraRelease? = withContext(Dispatchers.IO) {
        try {
            val rb = Request.Builder().url("https://api.github.com/repos/drjohnasaad/Libra/releases/latest")
                .header("Accept", "application/vnd.github+json").header("User-Agent", "Libra-Android")
            LibraryStore.prefStr("update.etag", "").takeIf { it.isNotEmpty() }?.let { rb.header("If-None-Match", it) }
            val body: String = http.newCall(rb.build()).execute().use { r ->
                when (r.code) {
                    304 -> LibraryStore.prefStr("update.body", "")
                    200 -> { val b = r.body?.string() ?: ""; LibraryStore.setPrefStr("update.body", b); r.header("ETag")?.let { LibraryStore.setPrefStr("update.etag", it) }; b }
                    else -> ""   // rate-limited or offline: try next time
                }
            }
            if (body.isEmpty()) return@withContext null
            val o = JSONObject(body)
            if (o.optBoolean("draft")) return@withContext null
            val text = o.optString("body")
            val v = text.lines().take(6).map { it.trim().lowercase() }.firstOrNull { it.startsWith("android:") }?.removePrefix("android:")?.trim() ?: return@withContext null
            if (!newer(v, BuildConfig.VERSION_NAME)) return@withContext null
            if (LibraryStore.prefStr("update.skip", "") == v) return@withContext null
            if ((LibraryStore.prefStr("update.snooze", "0").toLongOrNull() ?: 0) > System.currentTimeMillis()) return@withContext null
            val assets = o.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) for (i in 0 until assets.length()) { val a = assets.getJSONObject(i); if (a.optString("name").lowercase().endsWith(".apk")) apk = a.optString("browser_download_url") }
            val notes = text.lines().filter { val l = it.trim().lowercase(); !l.startsWith("ios:") && !l.startsWith("android:") }.joinToString("\n").trim()
            LibraRelease(v, notes, o.optString("html_url"), apk)
        } catch (e: Exception) { null }
    }

    suspend fun check(ctx: Context) {
        if (!enabled) return
        val r = fetch() ?: return
        available = r
        notifyOnce(ctx, r)
    }

    fun notifyOnce(ctx: Context, r: LibraRelease) {
        if (LibraryStore.prefStr("update.notified", "") == r.version) return
        LibraryStore.setPrefStr("update.notified", r.version)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("updates", "Libra updates", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, "updates").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Libra ${r.version} is available").setContentText("Tap to see what's new.").setContentIntent(pi).setAutoCancel(true).build()
        try { NotificationManagerCompat.from(ctx).notify(1201, n) } catch (e: SecurityException) {}
    }

    fun remindLater() { LibraryStore.setPrefStr("update.snooze", (System.currentTimeMillis() + 3L * 86400_000).toString()); available = null }
    fun skip() { available?.let { LibraryStore.setPrefStr("update.skip", it.version) }; available = null }

    /** Downloads the APK with progress, then opens the system installer. */
    suspend fun install(ctx: Context, r: LibraRelease) {
        val url = r.apk ?: run { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        val f = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, "Libra-${r.version}.apk")
        val ok = withContext(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(url).header("User-Agent", "Libra-Android").build()).execute().use { resp ->
                    val body = resp.body ?: return@use false
                    val total = body.contentLength().toFloat()
                    f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var read = 0L; val ins = body.byteStream()
                        while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); read += n; if (total > 0) withContext(Dispatchers.Main) { progress = read / total } }
                    }
                    resp.isSuccessful
                }
            } catch (e: Exception) { false }
        }
        progress = null
        if (!ok) { LibraryStore.lastError = "The update couldn't be downloaded."; return }
        val uri = FileProvider.getUriForFile(ctx, "com.johnsaad.libra.files", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun schedule(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("libra-update", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).build())
    }
}

class UpdateWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        if (Updates.enabled) Updates.fetch()?.let { Updates.notifyOnce(applicationContext, it) }
        return Result.success()
    }
}
