package com.johnsaad.libra

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 1.4: the warm dark and paper palette of Asabunko (by Stiven Gjekaj, GPL-3.0), shared with the iOS app.
 * The colours are read through [AsaTheme], so a change of appearance redraws every screen.
 */
object AsaTheme {
    var paper by mutableStateOf(false)
    /** "dark" (default), "paper" or "system". */
    var mode by mutableStateOf("dark")
}
val Bg: Color get() = if (AsaTheme.paper) Color(0xFFF6F0E4) else Color(0xFF17130F)
val Card: Color get() = if (AsaTheme.paper) Color(0xFFFBF7EE) else Color(0xFF211C17)
val CardHigh: Color get() = if (AsaTheme.paper) Color(0xFFEFE6D6) else Color(0xFF2C251F)
val Outline: Color get() = if (AsaTheme.paper) Color(0xFFE2D6C2) else Color(0xFF3A3129)
val Ink: Color get() = if (AsaTheme.paper) Color(0xFF2B231C) else Color(0xFFF3EADF)
val Dim: Color get() = if (AsaTheme.paper) Color(0xFF6A5C4E) else Color(0xFFA89B8C)
val Accent: Color get() = if (AsaTheme.paper) Color(0xFFB8303F) else Color(0xFFEE6271)
val OnAccent: Color get() = if (AsaTheme.paper) Color(0xFFFFF8EE) else Color(0xFF1E0A0E)
val ReaderBg: Color get() = if (AsaTheme.paper) Color(0xFFEDE5D6) else Color(0xFF0F0C0A)
val Brand: List<Color> get() = listOf(Accent, Accent.copy(alpha = 0.6f), Outline)

/** Screens above the tabs: book details, the built-in browser, and the reader (on top). */
object Nav {
    var tab by mutableIntStateOf(0)
    var detail by mutableStateOf<Work?>(null)
    var browser by mutableStateOf<Pair<String, String>?>(null)
    var searchQuery by mutableStateOf("")
    var searchTrigger by mutableIntStateOf(0)
    var webSearch by mutableStateOf<WebSearchRequest?>(null)
    fun show(b: CatalogBook) { detail = Work(b.title, b.author, listOf(b)) }
    fun browse(url: String, name: String = "") { browser = url to name }
    fun search(q: String) { searchQuery = q; tab = 1; searchTrigger++ }
}

object Speech {
    private var tts: TextToSpeech? = null
    var speaking by mutableStateOf(false)
    fun init(a: ComponentActivity) { if (tts == null) tts = TextToSpeech(a.applicationContext) { } }
    fun speak(text: String) {
        val t = tts ?: return
        t.language = if (TextTools.looksArabic(text.take(500))) Locale("ar") else Locale.getDefault()
        val chunks = text.chunked(3500)
        chunks.forEachIndexed { i, c -> t.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "libra$i") }
        speaking = true
    }
    fun stop() { tts?.stop(); speaking = false }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LibraryStore.init(this)
        BookInfoStore.ensure()
        DeepMine.appContext = applicationContext
        Speech.init(this)
        LibraryStore.scope.launch { OnDeviceAI.check() }
        // 1.2: update check at launch (GitHub latest release, "android: X.Y" line) plus a daily background check.
        if (Updates.enabled) {
            try { Updates.schedule(applicationContext) } catch (e: Exception) {}
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                LibraryStore.prefStr("update.askedNotify", "") != "1") {
                LibraryStore.setPrefStr("update.askedNotify", "1")
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 12)
            }
            LibraryStore.scope.launch { Updates.check(applicationContext) }
        }
        handle(intent)
        AsaTheme.mode = LibraryStore.prefStr("appearance", "dark")
        setContent {
            val sysDark = androidx.compose.foundation.isSystemInDarkTheme()
            AsaTheme.paper = when (AsaTheme.mode) { "paper" -> true; "system" -> !sysDark; else -> false }
            val scheme = if (AsaTheme.paper)
                androidx.compose.material3.lightColorScheme(primary = Accent, onPrimary = OnAccent, background = Bg, surface = Card, surfaceVariant = CardHigh,
                    secondaryContainer = CardHigh, onSecondaryContainer = Ink, onSurface = Ink, onBackground = Ink, onSurfaceVariant = Dim, outline = Outline, outlineVariant = Outline)
            else darkColorScheme(primary = Accent, onPrimary = OnAccent, background = Bg, surface = Card, surfaceVariant = CardHigh,
                secondaryContainer = CardHigh, onSecondaryContainer = Ink, onSurface = Ink, onBackground = Ink, onSurfaceVariant = Dim, outline = Outline, outlineVariant = Outline)
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect {
                window.statusBarColor = Bg.toArgb(); window.navigationBarColor = Bg.toArgb()
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = AsaTheme.paper; isAppearanceLightNavigationBars = AsaTheme.paper
                }
            }
            MaterialTheme(colorScheme = scheme, typography = KarlaTypography) { App() }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        i ?: return
        when (i.action) {
            Intent.ACTION_VIEW -> i.data?.let { u ->
                if (u.scheme == "http" || u.scheme == "https") LibraryStore.scope.launch { LibraryStore.addByLink(u.toString()) }
                else LibraryStore.scope.launch { LibraryStore.importUri(this@MainActivity, u) }
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION") val s = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (s != null) LibraryStore.scope.launch { LibraryStore.importUri(this@MainActivity, s) }
                else i.getStringExtra(Intent.EXTRA_TEXT)?.let { t ->
                    Regex("https?://\\S+").find(t)?.value?.let { u -> LibraryStore.scope.launch { LibraryStore.addByLink(u) } }
                }
            }
        }
    }
}

@Composable
fun App() {
    val reading = LibraryStore.reading
    Box(Modifier.fillMaxSize().background(Bg)) {
        Scaffold(containerColor = Bg, bottomBar = {
            NavigationBar(containerColor = Bg) {
                val items = listOf("Discover" to Icons.Filled.AutoStories, "Search" to Icons.Filled.Search, "My Shelf" to Icons.Filled.Bookmarks,
                    "Deep mine" to Icons.Filled.ManageSearch, "Settings" to Icons.Filled.Settings)
                items.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = Nav.tab == i, onClick = { Nav.tab = i }, icon = { Icon(icon, label) }, label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = OnAccent, indicatorColor = Accent, unselectedIconColor = Dim, unselectedTextColor = Dim, selectedTextColor = Accent))
                }
            }
        }) { pad ->
            Box(Modifier.padding(pad)) {
                when (Nav.tab) {
                    0 -> DiscoverScreen()
                    1 -> SearchScreen()
                    2 -> ShelfScreen()
                    3 -> MineScreen()
                    else -> SettingsScreen()
                }
            }
        }
        Nav.detail?.let { w ->
            BackHandler { Nav.detail = null }
            DetailScreen(w)
        }
        Nav.webSearch?.let { r ->
            BackHandler { Nav.webSearch = null }
            WebSearchScreen(r) { Nav.webSearch = null }
        }
        Nav.browser?.let { (u, n) ->
            BackHandler(enabled = false) {}
            BrowserScreen(u, n) { Nav.browser = null }
        }
        // 1.4: catalogs, Suwayomi, stats and About (above the tabs; the book reader stays on top).
        AsaNavHost()
        if (reading != null) {
            // Back closes the reader (panels and sheets inside it handle Back first).
            BackHandler { LibraryStore.reading = null; Speech.stop() }
            androidx.compose.runtime.key(reading.nonce) { ReaderScreen(reading) { LibraryStore.reading = null; Speech.stop() } }
        }
        Updates.available?.let { r -> if (reading == null) UpdateBanner(r, Modifier.align(Alignment.TopCenter)) }
        LibraryStore.lastError?.let { msg ->
            AlertDialog(onDismissRequest = { LibraryStore.lastError = null }, confirmButton = { TextButton({ LibraryStore.lastError = null }) { Text("OK") } },
                title = { Text("Libra") }, text = { Text(msg) })
        }
    }
    // 1.3: the screen a book was opened from (details, search results, shelf) stays underneath the reader, so closing it returns there.
}

/** "Libra X.Y is available" card: Update (downloads the APK and opens the installer), Later (3 days), Skip this version. */
@Composable
fun UpdateBanner(r: LibraRelease, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var notes by androidx.compose.runtime.remember { mutableStateOf(false) }
    val progress = Updates.progress
    androidx.compose.foundation.layout.Column(modifier.statusBarsPadding().padding(12.dp).fillMaxWidth()
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(Card).padding(14.dp)) {
        Text("Libra ${r.version} is available", color = Ink, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        if (r.notes.isNotEmpty()) Text(if (notes) r.notes else r.notes.lines().firstOrNull { it.isNotBlank() }?.take(140) ?: "", color = Dim, fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp).clickable { notes = !notes })
        if (progress != null) androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), color = Ink)
        else androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            TextButton({ Updates.skip() }) { Text("Skip", color = Dim) }
            TextButton({ Updates.remindLater() }) { Text("Later", color = Dim) }
            TextButton({ LibraryStore.scope.launch { Updates.install(ctx, r) } }) { Text(if (r.apk != null) "Update" else "See release", color = Ink) }
        }
    }
}
