// Libra 1.5: Settings › Plugins and the Browse screens of a plugin (Android). They follow Asabunko's SourcesScreens,
// OnlineSourceScreen and OnlineSeriesScreen (Stiven Gjekaj, GPL-3.0-or-later). Modifications copyright (C) 2026 John Saad.
package com.johnsaad.libra

import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

const val PLUGIN_GUARD_TEXT = "Libra runs a plugin only for legal, licensed sources: the sites of Libra's source registry and a short list of official sites (for example Royal Road, Scribble Hub, Wuxiaworld, WebNovel, Wattpad, official WEBTOON, Tapas, MANGA Plus by Shueisha, Comikey, GlobalComix), or your own Kavita, Komga, Suwayomi or LANraragi server on your network. Every request a plugin makes is checked, including redirects and images. A plugin for any other site is installed as Blocked and never runs. This cannot be turned off."

@Composable
private fun StatusBadge(allowed: Boolean) {
    val c = if (allowed) Accent else Color.Red
    Text(if (allowed) "Allowed" else "Blocked", color = c, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 2.dp))
}

private typealias Color = androidx.compose.ui.graphics.Color

@Composable
private fun PluginMessage() {
    PluginStore.message?.let { m -> AlertDialog({ PluginStore.message = null }, confirmButton = { TextButton({ PluginStore.message = null }) { Text("OK") } }, title = { Text("Plugins") }, text = { Text(m) }) }
}

@Composable
private fun InstalledRow(p: PluginStore.Installed, onClick: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.name, color = Ink, fontWeight = FontWeight.Medium)
            StatusBadge(p.allowed)
            if (PluginStore.hasUpdate(p)) Text("Update", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Text("${p.format.label} · v${p.version}${p.site?.let { " · " + (PluginGuard.hostOf(it) ?: it) } ?: ""}", color = Dim, fontSize = 12.sp)
        Text(if (p.allowed) "Licensed source: ${p.reason}" else p.reason, color = if (p.allowed) Dim else Color.Red, fontSize = 12.sp)
    }
}

/** Settings › Plugins: repositories, installed plugins, updates. */
@Composable
fun PluginsScreen() {
    val scope = rememberCoroutineScope()
    var newRepo by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { if (PluginStore.listings.isEmpty()) PluginStore.refreshAll() }
    PluginMessage()
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Plugins")
        LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("Repositories", color = Dim, fontSize = 13.sp) }
            items(PluginStore.repos.toList()) { r ->
                Row(Modifier.fillMaxWidth().clickable { AsaNav.push(AsaRoute.PluginRepo(r.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(r.name ?: "List", color = Ink, fontWeight = FontWeight.Medium); Spacer(Modifier.width(8.dp))
                            r.format?.let { Text(it.label, color = Dim, fontSize = 11.sp) }
                            if (PluginStore.busy.contains("repo-" + r.id)) { Spacer(Modifier.width(8.dp)); CircularProgressIndicator(Modifier.size(14.dp), color = Accent, strokeWidth = 2.dp) }
                        }
                        Text(r.url, color = Dim, fontSize = 11.sp, maxLines = 1)
                    }
                    IconButton({ PluginStore.removeRepo(r) }) { Icon(Icons.Filled.Delete, "Remove", tint = Dim) }
                }
                HorizontalDivider(color = Outline)
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newRepo, { newRepo = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Paste a repository URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    TextButton({ val t = newRepo; newRepo = ""; scope.launch { PluginStore.addRepo(t) } }, enabled = newRepo.isNotBlank()) { Text("Add") }
                }
            }
            item { Text("Known repositories", color = Dim, fontSize = 13.sp) }
            items(PluginStore.knownRepos) { (name, url) ->
                Row(Modifier.fillMaxWidth().clickable { scope.launch { PluginStore.addRepo(url) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = Ink, modifier = Modifier.weight(1f))
                    Icon(if (PluginStore.repos.any { it.url == url }) Icons.Filled.Check else Icons.Filled.AddCircleOutline, null, tint = Ink)
                }
            }
            item { Spacer(Modifier.height(10.dp)); Text("Installed", color = Dim, fontSize = 13.sp) }
            if (PluginStore.installed.isEmpty()) item { Text("No plugins yet. Open a repository and install one.", color = Dim) }
            items(PluginStore.installed.toList()) { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { InstalledRow(p, if (p.allowed) ({ AsaNav.push(AsaRoute.PluginBrowse(p.key)) }) else null) }
                    IconButton({ PluginStore.remove(p) }) { Icon(Icons.Filled.Delete, "Remove", tint = Dim) }
                }
                HorizontalDivider(color = Outline)
            }
            if (PluginStore.installed.isNotEmpty()) item { TextButton({ scope.launch { PluginStore.refreshAll(); PluginStore.updateAll() } }) { Text("Check for updates", color = Accent) } }
            item { Text(PLUGIN_GUARD_TEXT, color = Dim, fontSize = 12.sp) }
            item { Text("LNReader plugins and Paperback 0.9 extensions run on Android. Aidoku sources (WebAssembly) run in Libra for iPhone only.", color = Dim, fontSize = 12.sp) }
        }
    }
}

/** The plugins of one repository list, with the guard's answer before install. */
@Composable
fun PluginRepoScreen(repoId: String) {
    val scope = rememberCoroutineScope()
    val repo = PluginStore.repos.firstOrNull { it.id == repoId }
    var query by remember { mutableStateOf("") }
    var onlyLicensed by remember { mutableStateOf(true) }
    LaunchedEffect(repoId) { if (repo != null && PluginStore.listing(repo).isEmpty()) PluginStore.refresh(repo) }
    PluginMessage()
    val shown = repo?.let { r -> PluginStore.listing(r).filter { l -> (query.isEmpty() || l.name.contains(query, true)) && (!onlyLicensed || PluginStore.preCheck(l)?.allowed != false) } }
        ?.sortedWith(compareBy({ it.lang }, { it.name.lowercase() })) ?: emptyList()
    Column(Modifier.fillMaxSize()) {
        AsaTopBar(repo?.name ?: "Repository")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, placeholder = { Text("Find a plugin") }, leadingIcon = { Icon(Icons.Filled.Search, null) })
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hide sources that are not licensed", color = Ink, modifier = Modifier.weight(1f)); Switch(onlyLicensed, { onlyLicensed = it })
        }
        if (repo != null && PluginStore.busy.contains("repo-" + repo.id) && shown.isEmpty()) Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
        LazyColumn(contentPadding = PaddingValues(horizontal = 18.dp)) {
            items(shown) { l ->
                val inst = PluginStore.plugin(l.key)
                val pre = PluginStore.preCheck(l)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(l.name, color = Ink, fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(l.lang.ifEmpty { null }, l.site?.let { PluginGuard.hostOf(it) }, "v" + l.version, if (l.novels) "Novels" else "Comics").joinToString(" · "), color = Dim, fontSize = 12.sp)
                        when {
                            l.format == PluginStore.Format.AIDOKU -> Text("Aidoku: runs in Libra for iPhone only.", color = Dim, fontSize = 12.sp)
                            inst != null && !inst.allowed -> Text("Blocked — not a licensed source", color = Color.Red, fontSize = 12.sp)
                            pre != null && !pre.allowed -> Text("Not a licensed source (${pre.reason}). It would install as Blocked.", color = Color.Red, fontSize = 12.sp)
                            pre != null -> Text("Licensed source: ${pre.reason}", color = Dim, fontSize = 12.sp)
                            else -> Text("The code is checked when it is installed.", color = Dim, fontSize = 12.sp)
                        }
                    }
                    when {
                        l.format == PluginStore.Format.AIDOKU -> {}
                        PluginStore.busy.contains(l.key) -> CircularProgressIndicator(Modifier.size(20.dp), color = Accent, strokeWidth = 2.dp)
                        inst != null && inst.version != l.version -> TextButton({ scope.launch { PluginStore.install(l, repo!!) } }) { Text("Update") }
                        inst != null -> StatusBadge(inst.allowed)
                        else -> TextButton({ scope.launch { PluginStore.install(l, repo!!) } }) { Text("Install") }
                    }
                }
                HorizontalDivider(color = Outline)
            }
        }
    }
}

/** The plugins that may run, for the Discover shortcut. */
@Composable
fun PluginsHomeScreen() {
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("Plugins") { IconButton({ AsaNav.push(AsaRoute.Plugins) }) { Icon(Icons.Filled.Settings, "Manage plugins", tint = Ink) } }
        LazyColumn(contentPadding = PaddingValues(18.dp)) {
            if (PluginStore.allowedPlugins.isEmpty()) item { Text("No plugins yet. Add one in Settings › Plugins.", color = Dim) }
            items(PluginStore.allowedPlugins) { p -> InstalledRow(p) { AsaNav.push(AsaRoute.PluginBrowse(p.key)) }; HorizontalDivider(color = Outline) }
            item { TextButton({ AsaNav.push(AsaRoute.Plugins) }) { Text("Manage plugins", color = Accent) } }
        }
    }
}

private fun markHeaders(h: Map<String, String>, key: String) = h + (PluginGuard.HEADER to key)

/** Browse one plugin: Popular, Latest and Search. */
@Composable
fun PluginBrowseScreen(key: String) {
    val scope = rememberCoroutineScope()
    val p = PluginStore.plugin(key)
    var source by remember { mutableStateOf<PluginSource?>(null) }
    var type by remember { mutableStateOf("popular") }
    var items by remember { mutableStateOf<List<PSeries>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    fun load(n: Int) { scope.launch {
        val plugin = PluginStore.plugin(key) ?: return@launch
        if (!plugin.allowed) return@launch
        loading = true; error = null
        try {
            val s = source ?: PluginStore.source(plugin).also { source = it }
            val r = when { query.isNotEmpty() -> s.search(query, n); type == "latest" -> s.latest(n); else -> s.popular(n) }
            items = if (n == 1) r.items else items + r.items; page = n; more = r.hasMore && r.items.isNotEmpty()
        } catch (e: Exception) { error = e.message ?: "The plugin did not answer." }
        loading = false
    } }
    LaunchedEffect(type) { load(1) }
    PluginMessage()
    Column(Modifier.fillMaxSize()) {
        AsaTopBar(p?.name ?: "Plugin")
        if (p != null && !p.allowed) { Text(p.reason, color = Color.Red, modifier = Modifier.padding(18.dp)); return@Column }
        OutlinedTextField(query, { query = it; if (it.isEmpty()) load(1) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, placeholder = { Text("Search ${p?.name ?: ""}") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { load(1) }))
        if (query.isEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(type == "popular", { type = "popular" }, label = { Text("Popular") })
            if (source?.canShowLatest != false) FilterChip(type == "latest", { type = "latest" }, label = { Text("Latest") })
        }
        error?.let { Text(it, color = Accent, modifier = Modifier.padding(16.dp)) }
        LazyVerticalGrid(GridCells.Adaptive(108.dp), contentPadding = PaddingValues(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(items) { s -> RemoteCoverCell(s.title, null, s.cover, markHeaders(source?.imageHeaders ?: emptyMap(), key)) { AsaNav.push(AsaRoute.PluginSeries(key, s)) } }
            if (loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } }
            if (more && !loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PillButton("Load more") { load(page + 1) } } }
        }
    }
}

/** Chapter HTML of a plugin, made safe for Libra's reader: no scripts or frames; images fetched through the guard into the book. */
object PluginHtml {
    suspend fun clean(html: String, key: String): String = withContext(Dispatchers.IO) {
        var s = html
        for (tag in listOf("script", "iframe", "object", "embed", "style", "noscript", "form")) {
            s = s.replace(Regex("(?is)<$tag\\b.*?</$tag>"), "").replace(Regex("(?is)<$tag\\b[^>]*/?>"), "")
        }
        s = s.replace(Regex("(?is)<link\\b[^>]*>"), "").replace(Regex("(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*')"), "")
        var count = 0; var bytes = 0
        Regex("(?is)<img\\b[^>]*>").replace(s) { m ->
            val src = Regex("(?i)src\\s*=\\s*[\"']([^\"']+)[\"']").find(m.value)?.groupValues?.get(1)?.let { if (it.startsWith("//")) "https:$it" else it }
            if (src == null || count >= 30 || bytes > 8_000_000) return@replace ""
            try {
                PluginGuard.client.newCall(Request.Builder().url(src).tag(PluginTag::class.java, PluginTag(key)).build()).execute().use { r ->
                    val d = r.body?.bytes()
                    if (!r.isSuccessful || d == null) "" else {
                        count++; bytes += d.size
                        "<img src=\"data:${r.header("Content-Type") ?: "image/jpeg"};base64,${Base64.encodeToString(d, Base64.NO_WRAP)}\" alt=\"\">"
                    }
                }
            } catch (e: Exception) { "" }
        }
    }
}

/** One series or novel of a plugin, with its chapters from the first to the last. */
@Composable
fun PluginSeriesScreen(key: String, series: PSeries) {
    val scope = rememberCoroutineScope()
    val p = PluginStore.plugin(key)
    var source by remember { mutableStateOf<PluginSource?>(null) }
    var d by remember { mutableStateOf<PDetails?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf<String?>(null) }
    val progressKey = "plugin.progress.$key/${series.id}"
    var last by remember { mutableStateOf(LibraryStore.prefStr(progressKey, "")) }
    LaunchedEffect(Unit) {
        val plugin = p ?: return@LaunchedEffect
        if (!plugin.allowed) return@LaunchedEffect
        try { val s = PluginStore.source(plugin); source = s; d = s.details(series) } catch (e: Exception) { error = e.message }
    }
    fun open(c: PChapter, det: PDetails) {
        LibraryStore.setPrefStr(progressKey, c.id); last = c.id
        val s = source ?: return
        scope.launch {
            val start = det.chapters.indexOf(c)
            val novel = det.isNovel ?: p?.novels ?: false
            if (!novel) {
                val content = try { s.content(c, det.series) } catch (e: Exception) { error = e.message; return@launch }
                when (content) {
                    is PContent.Pages -> { AsaNav.push(AsaRoute.Reader(det.series.title, c.title, PageSet.Remote(content.urls, markHeaders(content.headers, key)), 0) {}); return@launch }
                    is PContent.Html -> {}
                }
            }
            // A novel opens in Libra's own reader: this chapter and the next four become one HTML book on the shelf.
            val origin = "plugin:$key:${series.id}:$start"
            LibraryStore.books.firstOrNull { it.origin == origin }?.let { LibraryStore.open(it); return@launch }
            val parts = mutableListOf<String>()
            for (i in start until minOf(start + 5, det.chapters.size)) {
                val ch = det.chapters[i]
                preparing = "Loading ${ch.title}…"
                try {
                    when (val content = s.content(ch, det.series)) {
                        is PContent.Html -> parts.add("<h1>${TextTools.escape(ch.title)}</h1>\n" + PluginHtml.clean(content.html, key))
                        is PContent.Pages -> break
                    }
                } catch (e: Exception) { if (parts.isEmpty()) { error = e.message; preparing = null; return@launch }; break }
            }
            preparing = null
            if (parts.isEmpty()) return@launch
            val lastCh = det.chapters[start + parts.size - 1]
            val title = if (parts.size > 1) "${det.series.title} · ${c.title} – ${lastCh.title}" else "${det.series.title} · ${c.title}"
            val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>${TextTools.escape(title)}</title></head><body>\n" + parts.joinToString("\n") + "\n</body></html>"
            LibraryStore.addPluginChapters(html, title, det.author ?: "", origin)
        }
    }
    PluginMessage()
    Column(Modifier.fillMaxSize()) {
        AsaTopBar("")
        LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val cover = d?.series?.cover ?: series.cover
                    Box(Modifier.width(120.dp)) { RemoteCoverCell(series.title, null, cover, markHeaders(source?.imageHeaders ?: emptyMap(), key)) {} }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(d?.series?.title ?: series.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        d?.author?.let { Text(it, color = Dim) }
                        d?.status?.let { Text(it, color = Dim, fontSize = 13.sp) }
                        p?.let { Text("From ${it.name} · ${it.reason}", color = Dim, fontSize = 12.sp) }
                    }
                }
            }
            if (p != null && !p.allowed) item { Text(p.reason, color = Color.Red) }
            error?.let { e -> item { Text(e, color = Accent) } }
            preparing?.let { t -> item { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(t, color = Dim) } } }
            d?.let { det ->
                if (det.genres.isNotEmpty()) item { Text(det.genres.joinToString(" · "), color = Dim, fontSize = 13.sp) }
                val next = det.chapters.firstOrNull { it.id == last } ?: det.chapters.firstOrNull()
                next?.let { n -> item { PillButton(if (last.isEmpty()) "Start reading" else "Continue: ${n.title}") { open(n, det) } } }
                det.summary?.let { s -> item { Text(s, color = Ink.copy(alpha = 0.9f), fontSize = 15.sp) } }
                item { Text("${det.chapters.size} chapters", color = Ink, fontWeight = FontWeight.Bold, fontSize = 19.sp) }
                items(det.chapters) { c ->
                    Row(Modifier.fillMaxWidth().clickable { open(c, det) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.title, color = Ink, fontWeight = FontWeight.Medium, maxLines = 2)
                            Text(listOfNotNull(c.date, c.group).joinToString(" · "), color = Dim, fontSize = 12.sp)
                        }
                        if (last == c.id) Icon(Icons.Filled.Bookmark, null, tint = Accent)
                    }
                    HorizontalDivider(color = Outline)
                }
            } ?: run { if (error == null && p?.allowed == true) item { Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) } } }
        }
    }
}
