package com.johnsaad.libra

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

// MARK: - 1.3 Paper feel

object Paper {
    /** Fine grain + a few fibres, drawn once and tiled. */
    val texture: Bitmap by lazy {
        val s = 192
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = Random(7)
        repeat(5200) {
            p.color = if (r.nextBoolean()) android.graphics.Color.argb((60 + r.nextInt(170)), 0, 0, 0) else android.graphics.Color.argb((60 + r.nextInt(170)), 255, 255, 255)
            val x = r.nextFloat() * s; val y = r.nextFloat() * s; val z = 0.5f + r.nextFloat()
            c.drawRect(x, y, x + z, y + z, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.6f
        repeat(26) {
            p.color = android.graphics.Color.argb(40 + r.nextInt(50), 0, 0, 0)
            val x = r.nextFloat() * s; val y = r.nextFloat() * s
            val path = android.graphics.Path().apply { moveTo(x, y); quadTo(x + r.nextFloat() * 16 - 8, y + r.nextFloat() * 16 - 8, x + r.nextFloat() * 28 - 14, y + r.nextFloat() * 28 - 14) }
            c.drawPath(path, p)
        }
        b
    }
    fun isDark(argb: Long): Boolean { val c = argb.toInt(); return (android.graphics.Color.red(c) * 0.3 + android.graphics.Color.green(c) * 0.59 + android.graphics.Color.blue(c) * 0.11) < 115 }
    fun textureAlpha(themeKey: String, bg: Long): Float = when (themeKey) {
        "paper", "calm", "focus" -> if (isDark(bg)) 0.05f else 0.09f
        "quiet" -> 0.05f
        else -> if (isDark(bg)) 0.035f else 0.045f
    }
    /** Theme colour + tiled grain, as a View background. */
    fun background(bg: Long, themeKey: String, grain: Boolean): android.graphics.drawable.Drawable {
        val base = android.graphics.drawable.ColorDrawable(bg.toInt())
        if (!grain) return base
        val tex = android.graphics.drawable.BitmapDrawable(LibraApp.ctx.resources, texture).apply {
            setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = (255 * textureAlpha(themeKey, bg)).toInt()
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(base, tex))
    }
    /** Shadow along the spine: dark at the binding, fading into the page. */
    fun gutter(onLeft: Boolean, dark: Boolean): GradientDrawable {
        val a = if (dark) 0x59 else 0x21
        return GradientDrawable(if (onLeft) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.RIGHT_LEFT,
            intArrayOf(a shl 24, (a * 35 / 100) shl 24, 0))
    }
}

/** Soft paper rustle synthesised once (filtered noise with a quick swell and decay); quiet, plays over other audio. */
object PageSound {
    private val pcm: ShortArray by lazy {
        val rate = 22050; val n = (rate * 0.26).toInt()
        val out = ShortArray(n)
        var lp = 0.0; var hp = 0.0; var prev = 0.0
        val r = Random(3)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            lp += 0.32 * (r.nextDouble() * 2 - 1 - lp)
            hp = 0.94 * (hp + lp - prev); prev = lp
            val env = minOf(1.0, t / 0.035) * exp(-t * 13) * (0.75 + 0.25 * sin(t * 90))
            out[i] = ((hp * env * 0.9).coerceIn(-1.0, 1.0) * 32767 * 0.5).toInt().toShort()
        }
        out
    }
    fun play() {
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(22050).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
            t.write(pcm, 0, pcm.size)
            t.setVolume(0.35f)
            t.play()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ try { t.release() } catch (_: Exception) {} }, 600)
        } catch (_: Exception) {}
    }
}

/** Lock brightness: keep the screen on and hold the reader's brightness while a book is open; both undone on close. */
object ReaderWindow {
    fun apply(activity: Activity?, s: ReaderStyle) {
        val w = activity?.window ?: return
        if (s.lockBrightness) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        s.brightness?.let { b -> w.attributes = w.attributes.apply { screenBrightness = b } }
    }
    fun release(activity: Activity?) {
        val w = activity?.window ?: return
        w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }
}

// MARK: - 1.3 Drawers: from the left edge (finger moving right) → Contents; from the right edge (finger moving left) → Library.

data class DrawerRow(val id: String, val title: String, val subtitle: String = "", val level: Int = 0, val current: Boolean = false, val color: Color? = null, val onClick: () -> Unit)

/**
 * Edge zones sit a little in from the screen edge (about 20–48 dp), so Android's own Back swipe at the very edge still works,
 * and page turns that start further in are unaffected. The buttons in the controls open the same drawers.
 */
@Composable
fun ReaderDrawers(left: Boolean, right: Boolean, onLeft: (Boolean) -> Unit, onRight: (Boolean) -> Unit, edgesEnabled: Boolean,
                  leftContent: @Composable () -> Unit, rightContent: @Composable () -> Unit) {
    val view = LocalView.current
    val cfg = LocalConfiguration.current
    val w = minOf(380, (cfg.screenWidthDp * 0.86f).toInt()).dp
    if (left || right) BackHandler { onLeft(false); onRight(false) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize()) {
            if (edgesEnabled && !left && !right) {
                Row(Modifier.fillMaxSize().padding(vertical = 96.dp)) {
                    Spacer(Modifier.width(20.dp))
                    Box(Modifier.width(28.dp).fillMaxHeight().pointerInput(Unit) {
                        var sum = 0f
                        detectHorizontalDragGestures(onDragStart = { sum = 0f }) { ch, dx -> sum += dx; if (sum > 60) { ch.consume(); sum = -10000f; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onLeft(true) } }
                    })
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.width(28.dp).fillMaxHeight().pointerInput(Unit) {
                        var sum = 0f
                        detectHorizontalDragGestures(onDragStart = { sum = 0f }) { ch, dx -> sum += dx; if (sum < -60) { ch.consume(); sum = 10000f; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onRight(true) } }
                    })
                    Spacer(Modifier.width(20.dp))
                }
            }
            AnimatedVisibility(left || right, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { onLeft(false); onRight(false) })
            }
            AnimatedVisibility(left, Modifier.align(Alignment.CenterStart), enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
                Box(Modifier.width(w).fillMaxHeight().background(Color(0xFF17171A)).statusBarsPadding().navigationBarsPadding()
                    .pointerInput(Unit) { var sum = 0f; detectHorizontalDragGestures(onDragStart = { sum = 0f }) { _, dx -> sum += dx; if (sum < -80) onLeft(false) } }) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { leftContent() }
                }
            }
            AnimatedVisibility(right, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
                Box(Modifier.width(w).fillMaxHeight().background(Color(0xFF17171A)).statusBarsPadding().navigationBarsPadding()
                    .pointerInput(Unit) { var sum = 0f; detectHorizontalDragGestures(onDragStart = { sum = 0f }) { _, dx -> sum += dx; if (sum > 80) onRight(false) } }) {
                    rightContent()
                }
            }
        }
    }
}

@Composable
fun ContentsDrawer(title: String, toc: List<DrawerRow>, bookmarks: List<DrawerRow>, highlights: List<DrawerRow>, onClose: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, toc.indexOfFirst { it.current } - 3))
    val other = rememberLazyListState()
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, modifier = Modifier.weight(1f))
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Dim) }
        }
        TabRow(tab, containerColor = Color.Transparent, contentColor = Color.White) {
            listOf("Contents", "Bookmarks", "Highlights").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, fontSize = 13.sp) }) }
        }
        val rows = when (tab) { 0 -> toc; 1 -> bookmarks; else -> highlights }
        LazyColumn(state = if (tab == 0) list else other, modifier = Modifier.fillMaxSize()) {
            if (rows.isEmpty()) item {
                Text(when (tab) { 0 -> "This book has no table of contents."; 1 -> "No bookmarks yet. Tap the bookmark at the top of the page."; else -> "No highlights yet. Select text and choose Highlight." },
                    color = Dim, modifier = Modifier.padding(16.dp))
            }
            items(rows, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp)).background(if (r.current) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable { r.onClick() }.padding(start = (10 + r.level * 14).dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    r.color?.let { Box(Modifier.width(4.dp).height(36.dp).background(it)); Spacer(Modifier.width(8.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(r.title, color = if (r.current) Color.White else Color.White.copy(alpha = 0.85f), fontWeight = if (r.current) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = if (tab == 2) 4 else 2, overflow = TextOverflow.Ellipsis, style = TextStyle(textDirection = TextDirection.Content), modifier = Modifier.fillMaxWidth())
                        if (r.subtitle.isNotEmpty()) Text(r.subtitle, color = Dim, fontSize = 11.sp, maxLines = 1)
                    }
                    if (r.current) Icon(Icons.Filled.MenuBook, null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
fun LibraryDrawer(book: LibraryBook, onOpen: (LibraryBook) -> Unit, onCatalog: (CatalogBook) -> Unit, onClose: () -> Unit) {
    val similar = remember(book.id) { mutableStateListOf<CatalogBook>() }
    var loading by remember(book.id) { mutableStateOf(true) }
    LaunchedEffect(book.id) {
        val i = BookInfoStore.infos[book.id]
        val seed = Similar.Seed(book.title, book.author, i?.subjects ?: emptyList(), LangFilter.code(book.language))
        val raw = mutableListOf<CatalogBook>()
        val subs = Similar.clean(seed.subjects)
        coroutineScope {
            val jobs = mutableListOf<suspend () -> List<CatalogBook>>()
            subs.take(2).forEach { s -> jobs.add { Similar.olSubject(s) }; jobs.add { Catalogs.gutenberg(topic = s) } }
            jobs.add { Similar.wikidata(seed.title, seed.language) }
            if (seed.author.isNotEmpty()) jobs.add { Similar.olAuthor(seed.author) }
            jobs.map { f -> launch {
                val r = (withTimeoutOrNull(12000) { try { f() } catch (e: Exception) { emptyList() } } ?: emptyList()).filter { keepBook(it) }
                raw += r
                val ranked = Similar.rank(raw, seed).take(20)
                similar.clear(); similar.addAll(ranked)
            } }.forEach { it.join() }
        }
        loading = false
    }
    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Library · المكتبة", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            IconButton(onClose) { Icon(Icons.Filled.Close, "Close", tint = Dim) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Similar books · كتب مشابهة", color = Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
        }
        Spacer(Modifier.height(8.dp))
        if (similar.isEmpty() && !loading) Text("No similar books found yet.", color = Dim, fontSize = 12.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(similar, key = { it.id }) { c ->
                Column(Modifier.width(92.dp).clickable { onCatalog(c) }) {
                    Cover(c.title, c.author, c.coverUrl ?: BookInfoStore.info(c.id)?.cover, 92.dp)
                    Text(c.title, color = Color.White, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val recent = LibraryStore.recentlyOpened.filter { it.id != book.id }.take(8)
        if (recent.isNotEmpty()) {
            Text("Recently opened · فُتحت مؤخرًا", color = Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
            recent.forEach { b ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(b) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(b.title, b.author, coverOf(b), 40.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(b.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                        Text("${(b.progress * 100).toInt()}% read", color = Dim, fontSize = 12.sp)
                    }
                }
            }
        }
        Text("My Library · مكتبتي", color = Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
        LibraryStore.books.filter { it.id != book.id }.chunked(3).forEach { row ->
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { b ->
                    Column(Modifier.width(92.dp).clickable { onOpen(b) }) {
                        Cover(b.title, b.author, coverOf(b), 92.dp)
                        Text((if (b.favorite) "♥ " else "") + b.title, color = Color.White, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Quick buttons in the reader's bottom controls: Library and Search tabs (closing the book), Contents, Library drawer, Aa. */
@Composable
fun ReaderQuickBar(onLibrary: () -> Unit, onSearch: () -> Unit, onContents: () -> Unit, onDrawer: () -> Unit, onAppearance: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        @Composable fun q(icon: ImageVector, label: String, f: () -> Unit) = Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = f).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(22.dp)); Text(label, color = Color.White, fontSize = 10.sp) }
        q(Icons.Filled.Bookmarks, "Library", onLibrary)
        q(Icons.Filled.Search, "Search", onSearch)
        q(Icons.AutoMirrored.Filled.List, "Contents", onContents)
        q(Icons.Filled.CollectionsBookmark, "Shelf", onDrawer)
        q(Icons.Filled.TextFields, "Aa", onAppearance)
    }
}

/** Leaves the book for one of the main tabs (the tab keeps its own state). */
fun exitReaderTo(tab: Int) { Nav.tab = tab; Speech.stop(); LibraryStore.reading = null }

// MARK: - 1.3 Define & Translate (Wiktionary, cached on the phone; ML Kit on-device translation)

@Serializable data class WordSense(val text: String, val examples: List<String> = emptyList())
@Serializable data class WordEntry(val pos: String, val language: String, val senses: List<WordSense>)
@Serializable data class WordResult(
    val word: String, val isArabic: Boolean, val entries: List<WordEntry> = emptyList(), val etymology: String = "", val pronunciation: String = "",
    val arabicHeader: String = "", val arabicMeanings: List<String> = emptyList(), val arabicOrigin: String = "", val arabicRoot: String = "",
    val enTitle: String? = null, val arTitle: String? = null, val offline: Boolean = false,
) { val hasAnything get() = entries.isNotEmpty() || etymology.isNotEmpty() || arabicMeanings.isNotEmpty() || arabicOrigin.isNotEmpty() }

object WordLookup {
    private const val UA = "Libra/1.3 (https://github.com/drjohnasaad/Libra; free e-book reader)"
    private val http by lazy { okhttp3.OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(12)).build() }
    private val cacheDir get() = File(LibraApp.ctx.cacheDir, "wordlookup").also { it.mkdirs() }

    fun clean(s: String): String = s.trim().trim { it.isWhitespace() || !it.isLetterOrDigit() && it != '-' && it != '\'' }.split(Regex("\\s+")).take(4).joinToString(" ")
    fun isWordLike(s: String): Boolean { val c = clean(s); return c.isNotEmpty() && c.split(" ").size <= 4 && c.length <= 60 }
    fun stripDiacritics(s: String) = s.replace(Regex("[\\u064B-\\u0652\\u0640\\u0670]"), "")

    private class Offline : Exception()
    private fun get(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "application/json").build()
        return try { http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null } }
        catch (e: java.net.UnknownHostException) { throw Offline() } catch (e: java.net.ConnectException) { throw Offline() }
        catch (e: java.net.SocketTimeoutException) { throw Offline() } catch (e: java.io.InterruptedIOException) { throw Offline() } catch (e: Exception) { null }
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun plain(html: String) = TextTools.decodeEntities(html.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

    suspend fun lookup(raw: String): WordResult = withContext(Dispatchers.IO) {
        val w = clean(raw)
        val arabic = TextTools.looksArabic(w)
        val cache = File(cacheDir, Integer.toHexString(w.hashCode()) + "_" + w.length + ".json")
        try { Formats.json.decodeFromString<WordResult>(cache.readText()).takeIf { it.hasAnything && it.word == w }?.let { return@withContext it } } catch (_: Exception) {}
        var offline = 0
        var entries = emptyList<WordEntry>(); var enTitle: String? = null
        for (t in (if (arabic) listOf(w, stripDiacritics(w)) else listOf(w, w.lowercase())).distinct()) {
            try { val e = enDefinitions(t, arabic); if (e.isNotEmpty()) { entries = e; enTitle = t; break } } catch (_: Offline) { offline++ }
        }
        var etym = ""; var pron = ""
        (enTitle ?: if (arabic) null else w.lowercase())?.let { t ->
            try {
                extract("en.wiktionary.org", t)?.let { x ->
                    val block = languageBlock(x, if (arabic) listOf("Arabic") else listOf("English")) ?: languageBlock(x, null) ?: x
                    etym = section(block, "Etymology")
                    pron = section(block, "Pronunciation").lines().firstOrNull { it.contains("IPA") || it.contains("/") } ?: ""
                }
            } catch (_: Offline) { offline++ }
        }
        var header = ""; var meanings = emptyList<String>(); var origin = ""; var root = ""; var arTitle: String? = null
        if (arabic) {
            val cands = mutableListOf(w); if (w.startsWith("ال") && w.length > 3) cands += w.drop(2)
            loop@ for (c in cands) for (title in try { arTitles(c) } catch (_: Offline) { offline++; listOf(c) }) {
                val x = try { extract("ar.wiktionary.org", title) } catch (_: Offline) { offline++; null } ?: continue
                val block = languageBlock(x, listOf("عربية", "العربية")) ?: continue
                val m = section(block, "المعاني").lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (m.isEmpty()) continue
                val first = m.first()
                if (listOf("اسم", "فعل", "صفة", "حرف", "الجمع").any { first.contains(it) }) { header = first; meanings = m.drop(1).take(30) } else meanings = m.take(30)
                origin = section(block, "الأصل"); root = section(block, "الجذر"); arTitle = title
                break@loop
            }
        }
        var r = WordResult(w, arabic, entries, etym, pron, header, meanings, origin, root, enTitle, arTitle)
        if (!r.hasAnything && offline > 0) r = r.copy(offline = true)
        if (r.hasAnything) try { cache.writeText(Formats.json.encodeToString(r)) } catch (_: Exception) {}
        r
    }

    private fun enDefinitions(word: String, arabic: Boolean): List<WordEntry> {
        val body = get("https://en.wiktionary.org/api/rest_v1/page/definition/${enc(word)}?redirect=true") ?: return emptyList()
        val o = try { JSONObject(body) } catch (e: Exception) { return emptyList() }
        val keys = o.keys().asSequence().toList()
        val order = if (arabic) listOf("ar", "arz", "apc", "acm") else listOf("en") + keys.filter { it != "en" }.sorted()
        val out = mutableListOf<WordEntry>()
        for (k in order) {
            val arr = o.optJSONArray(k) ?: continue
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val defs = it.optJSONArray("definitions") ?: continue
                val senses = mutableListOf<WordSense>()
                for (j in 0 until defs.length()) {
                    val d = defs.optJSONObject(j) ?: continue
                    val t = plain(d.optString("definition")); if (t.isEmpty()) continue
                    val exs = d.optJSONArray("examples")?.let { e -> (0 until e.length()).map { plain(e.optString(it)) }.filter { it.isNotEmpty() }.take(2) } ?: emptyList()
                    senses += WordSense(t, exs)
                }
                if (senses.isNotEmpty()) out += WordEntry(it.optString("partOfSpeech"), it.optString("language", k), senses.take(8))
            }
            if (out.isNotEmpty() && (arabic || k == "en")) break
            if (out.size >= 3) break
        }
        return out
    }

    private fun extract(host: String, title: String): String? {
        val body = get("https://$host/w/api.php?action=query&prop=extracts&explaintext=1&redirects=1&format=json&formatversion=2&titles=${enc(title)}") ?: return null
        return try { JSONObject(body).getJSONObject("query").getJSONArray("pages").getJSONObject(0).optString("extract").takeIf { it.length > 20 } } catch (e: Exception) { null }
    }

    private fun arTitles(w: String): List<String> {
        val out = mutableListOf(w)
        val body = get("https://ar.wiktionary.org/w/api.php?action=query&list=search&srlimit=6&format=json&srsearch=${enc(w)}") ?: return out
        try {
            val s = JSONObject(body).getJSONObject("query").getJSONArray("search")
            val titles = (0 until s.length()).map { s.getJSONObject(it).optString("title") }
            val base = stripDiacritics(w)
            out += titles.filter { stripDiacritics(it) == base && it != w }
            if (out.size == 1) titles.firstOrNull()?.let { out += it }
        } catch (_: Exception) {}
        return out
    }

    fun languageBlock(text: String, names: List<String>?): String? {
        val lines = text.lines(); var start = -1
        for ((i, l) in lines.withIndex()) {
            val t = l.trim()
            if (!(t.startsWith("== ") && t.endsWith(" ==")) || t.startsWith("===")) continue
            if (start >= 0) return lines.subList(start, i).joinToString("\n")
            val name = t.trim('=', ' ')
            if (names == null || name in names) start = i + 1
        }
        return if (start >= 0) lines.drop(start).joinToString("\n") else null
    }
    fun section(block: String, starting: String): String {
        val out = mutableListOf<String>(); var inside = false
        for (l in block.lines()) {
            val t = l.trim()
            if (t.startsWith("==") && t.endsWith("==")) { if (inside) break; if (t.trim('=', ' ').startsWith(starting)) inside = true; continue }
            if (inside && t.isNotEmpty()) out += t
        }
        return out.joinToString("\n")
    }
}

@Composable
fun WordLookupSheet(text: String, onSaveNote: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    val word = remember(text) { WordLookup.clean(text) }
    val arabic = remember(word) { TextTools.looksArabic(word) }
    var result by remember(word) { mutableStateOf<WordResult?>(null) }
    var target by remember(word) { mutableStateOf(if (arabic) "en" else "ar") }
    var translation by remember { mutableStateOf<String?>(null) }
    var trError by remember { mutableStateOf<String?>(null) }
    var trWorking by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    LaunchedEffect(word) { result = WordLookup.lookup(word) }
    LaunchedEffect(word, target) {
        translation = null; trError = null
        if ((target == "ar") == arabic) return@LaunchedEffect
        trWorking = true
        Translator.translate(word, if (arabic) "ar" else (Translator.identify(word).ifEmpty { "en" }), target) { }.onSuccess { translation = it }.onFailure { trError = it.message }
        trWorking = false
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF17171A)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(word, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                style = TextStyle(textDirection = TextDirection.Content), modifier = Modifier.fillMaxWidth())
            result?.pronunciation?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Dim, fontSize = 12.sp) }
            InfoCard("Translation · ترجمة") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(target == "en", { target = "en" }, label = { Text("English") })
                    FilterChip(target == "ar", { target = "ar" }, label = { Text("العربية") })
                }
                when {
                    (target == "ar") == arabic -> Text(if (arabic) "Same language: the Arabic meanings are below." else "Same language: the English meanings are below.", color = Dim, fontSize = 13.sp)
                    trWorking -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color.White)
                    translation != null -> Text(translation!!, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        style = TextStyle(textDirection = TextDirection.Content), modifier = Modifier.fillMaxWidth())
                    trError != null -> Text(trError!!, color = Color(0xFFFF8A80), fontSize = 13.sp)
                }
                if (translation != null && onSaveNote != null) TextButton({ onSaveNote(translation!!); onDismiss() }) { Text("Save as note", color = Color.White) }
            }
            val r = result
            if (r == null) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp); Text("  Looking up meaning, origin and examples…", color = Dim)
            } else {
                if (r.offline) Text("No internet connection. Definitions and word origins come from Wiktionary online; on-device translation still works once its language is downloaded.", color = Dim)
                else if (!r.hasAnything) Text("No dictionary entry found for “$word”. Try the base form of the word.", color = Dim)
                if (r.arabicMeanings.isNotEmpty()) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    InfoCard("المعنى · Arabic dictionary") {
                        if (r.arabicHeader.isNotEmpty()) Text(r.arabicHeader, color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.SemiBold)
                        r.arabicMeanings.forEach { Text(it, color = Color.White, fontSize = 16.sp, modifier = Modifier.fillMaxWidth()) }
                        if (r.arabicOrigin.isNotEmpty()) Text("الأصل: " + r.arabicOrigin, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                        if (r.arabicRoot.isNotEmpty()) Text("الجذر: " + r.arabicRoot, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                    }
                }
                r.entries.forEach { e ->
                    InfoCard(if (e.pos.isEmpty()) e.language else "${e.pos} · ${e.language}") {
                        e.senses.forEachIndexed { i, s ->
                            Text("${i + 1}. ${s.text}", color = Color.White, fontSize = 15.sp)
                            s.examples.forEach { Text("“$it”", color = Dim, fontSize = 13.sp, fontStyle = FontStyle.Italic) }
                        }
                    }
                }
                if (r.etymology.isNotEmpty()) InfoCard("Origin · الأصل") { Text(r.etymology, color = Color.White, fontSize = 14.sp) }
                r.enTitle?.let { t -> TextButton({ uri.openUri("https://en.wiktionary.org/wiki/" + URLEncoder.encode(t, "UTF-8").replace("+", "%20")) }) { Text("Wiktionary: $t", color = Color.White) } }
                r.arTitle?.let { t -> TextButton({ uri.openUri("https://ar.wiktionary.org/wiki/" + URLEncoder.encode(t, "UTF-8").replace("+", "%20")) }) { Text("ويكاموس: $t", color = Color.White) } }
                if (r.hasAnything) Text("Definitions from Wiktionary (CC BY-SA 4.0), saved on this phone for next time. Translation by Google ML Kit on this phone.", color = Dim, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.07f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

// MARK: - 1.3 Stable reader window (part of the clipped-page fix)

/** While a book is open the window draws behind the status and navigation bars, so hiding/showing them (tap for controls)
 *  no longer changes the page size mid-turn. Restored when the reader closes. */
@Composable
fun ReaderImmersive() {
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val w = activity?.window
        if (w != null) androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
        onDispose {
            if (w != null) {
                androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, true)
            }
        }
    }
}

/** Status-bar and navigation-bar heights whether the bars are showing or hidden (largest seen), in px. */
@Composable
fun rememberStableBarInsets(): Pair<Int, Int> {
    val view = LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density)
    val bottom = WindowInsets.navigationBars.getBottom(density)
    val ign = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.let {
        runCatching { it.getInsetsIgnoringVisibility(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()) }.getOrNull()
    }
    val t = maxOf(top, ign?.top ?: 0); val b = maxOf(bottom, ign?.bottom ?: 0)
    var maxTop by remember { mutableIntStateOf(0) }
    var maxBottom by remember { mutableIntStateOf(0) }
    SideEffect { if (t > maxTop) maxTop = t; if (b > maxBottom) maxBottom = b }
    return maxOf(maxTop, t) to maxOf(maxBottom, b)
}
