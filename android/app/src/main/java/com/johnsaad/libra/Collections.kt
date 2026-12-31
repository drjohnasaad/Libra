package com.johnsaad.libra

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder

private val looseJson = Json { ignoreUnknownKeys = true; isLenient = true }
private inline fun <reified T> asset(name: String, fallback: T): T =
    try { looseJson.decodeFromString<T>(LibraApp.ctx.assets.open(name).bufferedReader().readText()) } catch (e: Exception) { fallback }

// MARK: curated sections (Shared/sections.json)

@Serializable data class SectionQuery(val type: String, val q: String? = null, val host: String? = null, val titles: List<String>? = null, val topic: String? = null,
                                      val search: String? = null, val languages: String? = null, val rows: Int? = null)
@Serializable data class SectionRow(val titleAr: String, val titleEn: String, val islamic: Boolean = false, val lang: String = "", val queries: List<SectionQuery>)
@Serializable data class SectionLink(val site: String, val url: String)
@Serializable data class LibraSection(val id: String, val titleAr: String, val titleEn: String, val featured: Boolean? = null, val rows: List<SectionRow>, val links: List<SectionLink>? = null)
@Serializable data class SectionsFile(val sections: List<LibraSection> = emptyList())

object Sections {
    val all: List<LibraSection> by lazy { asset("sections.json", SectionsFile()).sections }
    fun visibleRows(s: LibraSection) = s.rows.filter { (!it.islamic || ContentFilter.showIslamic) && (it.lang.isEmpty() || LangFilter.active.isEmpty() || it.lang in LangFilter.active) }
    suspend fun run(q: SectionQuery): List<CatalogBook> = when (q.type) {
        "hindawi" -> RegistryAdapters.hindawi(q.q ?: "")
        "wikisource" -> (q.titles ?: emptyList()).map { Catalogs.wikisourceBook(it, q.host ?: "ar", "ويكي مصدر") }
        "gutenberg" -> Catalogs.gutenberg(search = q.search ?: "", topic = q.topic ?: "", languages = q.languages ?: "")
        "ia" -> Catalogs.internetArchive(q.q ?: "", q.rows ?: 24)
        "standardebooks" -> Catalogs.standardEbooks(q.q ?: "")
        "storyweaver" -> RegistryAdapters.storyweaver(q.q ?: "")
        "wdl" -> WorldLibraries.loc(q.q ?: "", true)
        else -> emptyList()
    }
}

@Composable
fun ShimmerTile() {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.05f, 0.14f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(Modifier.width(110.dp).height(165.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = a)))
}

@Composable
fun StreamedRow(title: String, key: String, load: List<suspend () -> List<CatalogBook>>) {
    val books = remember(key, LangFilter.revision, LangFilter.bypass) { mutableStateListOf<CatalogBook>() }
    var loading by remember(key, LangFilter.revision, LangFilter.bypass) { mutableStateOf(true) }
    LaunchedEffect(key, LangFilter.revision, LangFilter.bypass) {
        coroutineScope {
            load.map { f -> launch {
                val r = withTimeoutOrNull(15000) { try { f() } catch (e: Exception) { emptyList() } } ?: emptyList()
                val seen = books.map { it.id }.toMutableSet()
                books.addAll(r.filter { keepBook(it) && seen.add(it.id) })
            } }.forEach { it.join() }
        }
        loading = false
    }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp) else if (books.isNotEmpty()) Text("${books.size}", color = Dim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (books.isEmpty() && loading) items(4) { ShimmerTile() }
            items(books, key = { it.id }) { BookTile(it) }
            if (books.isEmpty() && !loading) item { Text("Nothing found in the chosen languages.", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(12.dp)) }
        }
    }
}

@Composable
fun SectionRowView(r: SectionRow) = StreamedRow(if (r.titleAr == r.titleEn) r.titleEn else "${r.titleAr} · ${r.titleEn}", r.titleEn, r.queries.map { q -> suspend { Sections.run(q) } })

@Composable
fun SectionScreen(s: LibraSection, onClose: () -> Unit) {
    Panel(s.titleAr + " · " + s.titleEn, onClose) {
        LazyColumn {
            item { LanguageChip {} }
            items(Sections.visibleRows(s), key = { it.titleEn }) { SectionRowView(it) }
            s.links?.takeIf { it.isNotEmpty() }?.let { links ->
                item { Text("More on the web · المزيد", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(16.dp)) }
                items(links) { l -> Box(Modifier.padding(horizontal = 16.dp)) { SourceRow(l.site, try { URI(l.url).host ?: "" } catch (e: Exception) { "" }) { Nav.browse(l.url, l.site) } } }
            }
        }
    }
}

/** Discover: the collections grid (opens a full-screen collection). */
@Composable
fun CollectionsGrid(open: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Collections · مجموعات", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        val cards = Sections.all.filter { it.featured != true }.map { Triple(it.id, it.titleAr, it.titleEn) } +
            listOf(Triple("pope", "كتب البابا شنودة الثالث", "Pope Shenouda III"), Triple("fair", "كتب معرض الكتاب", "Book Fair books"), Triple("comics", "كوميكس وروايات الجيب", "Comics & Pocket novels"))
        cards.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 5.dp)) {
                row.forEach { (id, ar, en) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.04f))))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)).clickable { open(id) }.padding(14.dp)) {
                        Text(ar, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(en, color = Dim, fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

object Collections { var open by mutableStateOf<String?>(null) }

@Composable
fun CollectionHost() {
    val id = Collections.open ?: return
    BackHandler { Collections.open = null }
    when (id) {
        "pope" -> PopeShenoudaScreen { Collections.open = null }
        "fair" -> BookFairScreen { Collections.open = null }
        "comics" -> ComicsScreen { Collections.open = null }
        else -> Sections.all.firstOrNull { it.id == id }?.let { SectionScreen(it) { Collections.open = null } }
    }
}

// MARK: metadata catalogs (copyrighted works: links only)

@Serializable data class CatLink(val site: String, val url: String, val kind: String? = null, val lang: String? = null, val verified: Boolean? = null)
@Serializable data class PSBook(val id: String, val title: String, val titleEn: String? = null, val category: String, val year: String = "", val sources: List<CatLink> = emptyList(), val note: String? = null)
@Serializable data class PSFile(val books: List<PSBook> = emptyList(), val searchSites: List<CatLink> = emptyList())
@Serializable data class FairBook(val title: String, val author: String = "", val publisher: String = "", val category: String = "", val source: String = "")
@Serializable data class FairYear(val year: String, val books: List<FairBook>)
@Serializable data class Fair(val id: String, val name: String, val years: List<FairYear>, val upcoming: String? = null)
@Serializable data class FairsFile(val fairs: List<Fair> = emptyList(), val stores: List<CatLink> = emptyList())
@Serializable data class ComicIssue(val n: Int, val title: String, val series: String)
@Serializable data class ComicSeries(val id: String, val name: String, val nameEn: String, val author: String = "", val publisher: String = "", val years: String = "",
                                     val line: String = "", val genre: String = "", val wiki: String = "", val issues: List<ComicIssue> = emptyList(), val data: String = "")
@Serializable data class PDComic(val site: String, val url: String, val search: String? = null, val note: String? = null, val iaQuery: String? = null)
@Serializable data class ComicsFile(val stores: List<CatLink> = emptyList(), val series: List<ComicSeries> = emptyList(), val pdComics: List<PDComic> = emptyList())

object Catalogs2 {
    val pope by lazy { asset("pope_shenouda.json", PSFile()) }
    val fairs by lazy { asset("book_fairs.json", FairsFile()) }
    val comics by lazy { asset("comics.json", ComicsFile()) }
    val popeOrder = listOf("روحيات", "لاهوت وعقيدة", "تأملات في الكتاب المقدس", "مناسبات كنسية", "صلوات ومزامير", "شخصيات الكتاب المقدس", "شخصيات كنسية",
        "الخدمة والرعاية", "أسئلة وأجوبة", "مقالات ومحاضرات", "قصص", "مسابقات", "شعر")
    fun host(u: String) = try { URI(u).host ?: "" } catch (e: Exception) { "" }
    fun fill(t: String, q: String) = t.replace("{q}", URLEncoder.encode(q, "UTF-8").replace("+", "%20"))
}

data class MetaBook(val title: String, val subtitle: String, val author: String, val links: List<CatLink>, val search: List<CatLink>)

@Composable
fun MetaBookScreen(m: MetaBook, onClose: () -> Unit) {
    BackHandler { onClose() }
    Panel(m.title, onClose) {
        CompositionLocalProvider(LocalLayoutDirection provides if (TextTools.looksArabic(m.title)) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            LazyColumn(Modifier.padding(horizontal = 16.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        GeneratedCover(m.title, m.author, Modifier.width(90.dp).height(135.dp).clip(RoundedCornerShape(6.dp)))
                        Column(Modifier.padding(horizontal = 14.dp)) {
                            Text(m.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            if (m.author.isNotEmpty()) Text(m.author, color = Dim)
                            if (m.subtitle.isNotEmpty()) Text(m.subtitle, color = Dim, fontSize = 12.sp)
                            if (m.links.isNotEmpty()) Text("موجود في ${m.links.size} ${if (m.links.size == 1) "مصدر" else "مصادر"} · Found in ${m.links.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (m.links.isNotEmpty()) item { Text("Read · اقرأ", color = Dim, modifier = Modifier.padding(vertical = 6.dp)) }
                items(m.links) { l -> SourceRow(l.site, Catalogs2.host(l.url), (if (l.lang == "en") "English · " else "") + if (l.verified == true) "Link checked" else "Open page") { Nav.browse(l.url, l.site) } }
                item { Text("Search on · ابحث في", color = Dim, modifier = Modifier.padding(vertical = 6.dp)) }
                items(m.search) { s -> SourceRow(s.site, Catalogs2.host(s.url), trailing = Icons.Filled.Search) { Nav.browse(Catalogs2.fill(s.url, m.title), s.site) } }
                item { BuySection(m.title, m.author, null) }
            }
        }
    }
}

@Composable
fun PopeShenoudaScreen(onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<PSBook?>(null) }
    val data = Catalogs2.pope
    Panel("كتب البابا شنودة الثالث", onClose) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            LazyColumn(Modifier.padding(horizontal = 16.dp)) {
                item {
                    Text("فهرس كتب قداسة البابا شنودة الثالث مع روابط المواقع التي تنشرها. الكتب محفوظة الحقوق؛ يفتح ليبرا صفحة الكتاب في موقعه ولا ينسخ النص.", color = Dim, fontSize = 12.sp)
                    Text("${data.books.size} عنوانًا · ${data.books.count { b -> b.sources.any { it.verified == true } }} برابط مُتحقق منه", color = Dim, fontSize = 11.sp)
                    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text("ابحث في كتب البابا شنودة") })
                }
                val n = TextTools.normalize(q)
                for (cat in Catalogs2.popeOrder) {
                    val list = data.books.filter { it.category == cat && (q.isEmpty() || TextTools.normalize(it.title + " " + (it.titleEn ?: "")).contains(n)) }
                    if (list.isEmpty()) continue
                    item { Text(cat, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)) }
                    items(list, key = { it.id }) { b ->
                        Row(Modifier.fillMaxWidth().clickable { sel = b }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            GeneratedCover(b.title, "البابا شنودة الثالث", Modifier.width(38.dp).height(56.dp).clip(RoundedCornerShape(4.dp)))
                            Column(Modifier.padding(horizontal = 10.dp)) {
                                Text(b.title, color = Color.White)
                                b.titleEn?.takeIf { it != b.title }?.let { Text(it, color = Dim, fontSize = 12.sp) }
                                Text((if (b.sources.isEmpty()) "" else "موجود في ${b.sources.size} ${if (b.sources.size == 1) "مصدر" else "مصادر"}") + (if (b.year.isEmpty()) "" else " · ${b.year}"), color = Dim, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    sel?.let { b -> MetaBookScreen(MetaBook(b.title, listOfNotNull(b.titleEn, b.year.ifEmpty { null }, b.category).joinToString(" · "), "البابا شنودة الثالث", b.sources, data.searchSites)) { sel = null } }
}

@Composable
fun BookFairScreen(onClose: () -> Unit) {
    val f = Catalogs2.fairs
    var fair by remember { mutableStateOf(f.fairs.firstOrNull()?.id ?: "") }
    val cur = f.fairs.firstOrNull { it.id == fair }
    var year by remember { mutableStateOf(cur?.years?.lastOrNull()?.year ?: "") }
    var q by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<FairBook?>(null) }
    Panel("كتب معرض الكتاب", onClose) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            LazyColumn(Modifier.padding(horizontal = 16.dp)) {
                item {
                    if (f.fairs.size > 1) LazyRow { items(f.fairs) { x -> FilterChip(fair == x.id, { fair = x.id }, label = { Text(x.name) }) } }
                    Text(cur?.name ?: "", color = Color.White, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(cur?.years?.map { it.year } ?: emptyList()) { y -> FilterChip(year == y, { year = y }, label = { Text(y) }) } }
                    cur?.upcoming?.let { Text(it, color = Dim, fontSize = 12.sp) }
                    Text("قوائم الأكثر مبيعًا من التغطية الصحفية. الكتب محفوظة الحقوق: روابط المتاجر فقط، بلا تنزيل.", color = Dim, fontSize = 11.sp)
                    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, placeholder = { Text("ابحث في كتب المعرض") })
                }
                val n = TextTools.normalize(q)
                val books = cur?.years?.firstOrNull { it.year == year }?.books?.filter { q.isEmpty() || TextTools.normalize(it.title + " " + it.author).contains(n) } ?: emptyList()
                for (cat in books.map { it.category }.distinct().sorted()) {
                    item { Text(cat, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                    items(books.filter { it.category == cat }) { b ->
                        Row(Modifier.fillMaxWidth().clickable { sel = b }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            GeneratedCover(b.title, b.author, Modifier.width(38.dp).height(56.dp).clip(RoundedCornerShape(4.dp)))
                            Column(Modifier.padding(horizontal = 10.dp)) { Text(b.title, color = Color.White); Text(listOf(b.author, b.publisher).filter { it.isNotEmpty() }.joinToString(" · "), color = Dim, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
    sel?.let { b -> MetaBookScreen(MetaBook(b.title, listOf(b.publisher, "معرض $year").filter { it.isNotEmpty() }.joinToString(" · "), b.author,
        listOf(CatLink("Source list (news)", b.source)), f.stores)) { sel = null } }
}

@Composable
fun ComicsScreen(onClose: () -> Unit) {
    val c = Catalogs2.comics
    var series by remember { mutableStateOf<ComicSeries?>(null) }
    var issue by remember { mutableStateOf<ComicIssue?>(null) }
    Panel("كوميكس وروايات الجيب", onClose) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            LazyColumn(Modifier.padding(horizontal = 16.dp)) {
                item { Text("هذه السلاسل محفوظة الحقوق؛ النسخ المصورة المنتشرة على المنتديات غير مصرح بها، لذلك لا يوفر ليبرا تنزيلها. اشترِها من المتاجر الرسمية.", color = Dim, fontSize = 12.sp) }
                items(c.series, key = { it.id }) { s ->
                    Row(Modifier.fillMaxWidth().clickable { series = s }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GeneratedCover(s.name, s.author, Modifier.width(42.dp).height(62.dp).clip(RoundedCornerShape(4.dp)))
                        Column(Modifier.padding(horizontal = 10.dp)) {
                            Text(s.name, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(listOf(s.author, s.publisher, s.years).filter { it.isNotEmpty() }.joinToString(" · "), color = Dim, fontSize = 12.sp)
                            if (s.issues.isNotEmpty()) Text("${s.issues.size} عددًا", color = Dim, fontSize = 11.sp)
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
                c.pdComics.firstOrNull { it.iaQuery != null }?.iaQuery?.let { q -> item { StreamedRow("Public-domain comics · كوميكس الملكية العامة", "pdcomics", listOf(suspend { Catalogs.internetArchive(q, 30) })) } }
                items(c.pdComics) { p -> SourceRow(p.site, Catalogs2.host(p.url), p.note ?: "") { Nav.browse(p.url, p.site) } }
            }
        }
    }
    series?.let { s ->
        BackHandler { series = null }
        Panel(s.name, { series = null }) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LazyColumn(Modifier.padding(horizontal = 16.dp)) {
                    item {
                        Text(s.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold); Text(s.nameEn, color = Dim, fontSize = 12.sp)
                        Text(listOf(s.author, s.publisher, s.years, s.genre).filter { it.isNotEmpty() }.joinToString(" · "), color = Dim)
                        Text("البيانات: " + s.data, color = Dim, fontSize = 11.sp)
                        if (s.wiki.isNotEmpty()) SourceRow("ويكيبيديا", "ar.wikipedia.org") { Nav.browse(s.wiki, "Wikipedia") }
                        BuySection(s.name, s.author, null)
                        Text("المتاجر", color = Dim, modifier = Modifier.padding(vertical = 6.dp))
                    }
                    items(c.stores) { st -> SourceRow(st.site, Catalogs2.host(st.url), trailing = Icons.Filled.ShoppingCart) { Nav.browse(Catalogs2.fill(st.url, s.name), st.site) } }
                    for (g in s.issues.map { it.series }.distinct()) {
                        item { Text(g, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
                        items(s.issues.filter { it.series == g }) { i ->
                            Row(Modifier.fillMaxWidth().clickable { issue = i }.padding(vertical = 8.dp)) { Text("${i.n}", color = Dim, modifier = Modifier.width(34.dp)); Text(i.title, color = Color.White) }
                        }
                    }
                }
            }
        }
    }
    issue?.let { i -> series?.let { s -> MetaBookScreen(MetaBook("${s.name} ${i.n}: ${i.title}", s.publisher, s.author, emptyList(), c.stores)) { issue = null } } }
}
