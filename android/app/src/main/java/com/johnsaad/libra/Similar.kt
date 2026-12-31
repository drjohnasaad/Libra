package com.johnsaad.libra

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

// MARK: Similar books · More by this author · Because you read

object Similar {
    data class Seed(val title: String, val author: String, val subjects: List<String>, val language: String)
    fun clean(s: List<String>): List<String> = s.map { it.substringBefore(" -- ").trim() }.filter { it.length in 3..40 && !it.lowercase().contains("fiction in english") }
        .distinctBy { it.lowercase() }.take(4)

    suspend fun olSubject(subject: String): List<CatalogBook> {
        val slug = URLEncoder.encode(subject.lowercase().replace(" ", "_"), "UTF-8")
        val o = Net.json("https://openlibrary.org/subjects/$slug.json?limit=20") ?: return emptyList()
        val w = o.optJSONArray("works") ?: return emptyList()
        return (0 until w.length()).map { w.getJSONObject(it) }.map { r ->
            val key = r.optString("key")
            val authors = r.optJSONArray("authors")?.let { a -> (0 until minOf(2, a.length())).joinToString(", ") { a.getJSONObject(it).optString("name") } } ?: ""
            val subs = r.optJSONArray("subject")?.let { a -> (0 until minOf(8, a.length())).map { a.getString(it) } } ?: emptyList()
            val ia = if (r.optBoolean("public_scan")) r.optString("ia").takeIf { it.isNotEmpty() } else null
            CatalogBook(id = "ol-$key", title = r.optString("title"), author = authors, source = BookSource.OPEN_LIBRARY, subjects = subs, license = "Open Library record",
                coverUrl = if (r.has("cover_id") && !r.isNull("cover_id")) "https://covers.openlibrary.org/b/id/${r.optInt("cover_id")}-M.jpg" else null,
                pageUrl = "https://openlibrary.org$key", iaIdentifier = ia, readOnlineUrl = if (ia == null) "https://openlibrary.org$key" else null)
        }
    }
    suspend fun olAuthor(author: String): List<CatalogBook> {
        val o = Net.json(Net.url("https://openlibrary.org/search.json", mapOf("author" to author, "limit" to "20", "fields" to "key,title,author_name,cover_i,ia,ebook_access,language,subject"))) ?: return emptyList()
        val d = o.optJSONArray("docs") ?: return emptyList()
        return (0 until d.length()).map { d.getJSONObject(it) }.map { r ->
            val key = r.optString("key")
            val ia = if (r.optString("ebook_access") == "public") r.optJSONArray("ia")?.let { a -> (0 until a.length()).map { a.getString(it) }.firstOrNull { !it.startsWith("bwb_") } } else null
            CatalogBook(id = "ol-$key", title = r.optString("title"), author = r.optJSONArray("author_name")?.optString(0) ?: "", source = BookSource.OPEN_LIBRARY,
                language = LangFilter.code(r.optJSONArray("language")?.optString(0) ?: ""), subjects = r.optJSONArray("subject")?.let { a -> (0 until minOf(8, a.length())).map { a.getString(it) } } ?: emptyList(),
                license = "Open Library record", coverUrl = if (r.has("cover_i")) "https://covers.openlibrary.org/b/id/${r.optInt("cover_i")}-M.jpg" else null,
                pageUrl = "https://openlibrary.org$key", iaIdentifier = ia, readOnlineUrl = if (ia == null) "https://openlibrary.org$key" else null)
        }
    }
    suspend fun google(q: String): List<CatalogBook> {
        val p = mutableMapOf("q" to q, "maxResults" to "20", "printType" to "books")
        if (LangFilter.active.size == 1) p["langRestrict"] = LangFilter.active.first()
        val o = Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", p)) ?: return emptyList()
        val items = o.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map { items.getJSONObject(it) }.mapNotNull { it ->
            val v = it.optJSONObject("volumeInfo") ?: return@mapNotNull null
            val a = it.optJSONObject("accessInfo")
            val files = mutableListOf<BookFile>()
            if (a?.optString("accessViewStatus") == "FULL_PUBLIC_DOMAIN") {
                a.optJSONObject("epub")?.optString("downloadLink")?.takeIf { s -> s.isNotEmpty() }?.let { u -> files.add(BookFile(u, "epub")) }
                a.optJSONObject("pdf")?.optString("downloadLink")?.takeIf { s -> s.isNotEmpty() }?.let { u -> files.add(BookFile(u, "pdf")) }
            }
            CatalogBook(id = "gb-" + it.optString("id"), title = v.optString("title"), author = v.optJSONArray("authors")?.optString(0) ?: "", source = BookSource.GOOGLE_BOOKS,
                coverUrl = v.optJSONObject("imageLinks")?.optString("thumbnail")?.replace("http://", "https://"), language = v.optString("language"),
                subjects = v.optJSONArray("categories")?.let { c -> (0 until c.length()).map { i -> c.getString(i) } } ?: emptyList(), summary = v.optString("description"),
                license = if (files.isEmpty()) "Google Books record" else "Free public-domain e-book (Google Books)", pageUrl = v.optString("infoLink"), files = files,
                readOnlineUrl = if (files.isEmpty()) v.optString("infoLink") else null)
        }
    }
    suspend fun wikidata(title: String, lang: String): List<CatalogBook> {
        val l = lang.ifEmpty { "en" }; val t = title.replace("\"", "").replace("\\", "")
        val sparql = """SELECT DISTINCT ?item ?itemLabel ?authorLabel WHERE { ?w rdfs:label "$t"@$l . ?w wdt:P50 ?a0 . ?w (wdt:P136|wdt:P921|wdt:P135) ?g .
            ?item (wdt:P136|wdt:P921|wdt:P135) ?g ; wdt:P50 ?author . FILTER(?item != ?w) SERVICE wikibase:label { bd:serviceParam wikibase:language "$l,en,ar". } } LIMIT 25"""
        val o = Net.json(Net.url("https://query.wikidata.org/sparql", mapOf("query" to sparql, "format" to "json"))) ?: return emptyList()
        val b = o.optJSONObject("results")?.optJSONArray("bindings") ?: return emptyList()
        return (0 until b.length()).map { b.getJSONObject(it) }.mapNotNull { r ->
            val item = r.optJSONObject("item")?.optString("value") ?: return@mapNotNull null
            val label = r.optJSONObject("itemLabel")?.optString("value") ?: return@mapNotNull null
            if (label.matches(Regex("Q\\d+"))) return@mapNotNull null
            CatalogBook(id = "wd-$item", title = label, author = r.optJSONObject("authorLabel")?.optString("value") ?: "", source = BookSource.REGISTRY, license = "Wikidata", pageUrl = item, readOnlineUrl = item)
        }
    }
    fun rank(list: List<CatalogBook>, seed: Seed): List<CatalogBook> {
        val ss = seed.subjects.map { it.lowercase() }.toSet()
        fun score(b: CatalogBook): Double {
            val subs = b.subjects.map { it.lowercase() }.toSet()
            var s = subs.intersect(ss).size * 2.0
            for (x in subs) for (y in ss) if (x.contains(y) || y.contains(x)) s += 0.5
            BookInfoStore.infos[b.id]?.ratingAverage?.let { s += it / 2 }
            if (b.hasDirect) s += 3
            if (seed.language.isNotEmpty() && LangFilter.codeOf(b) == seed.language) s += 1
            return s
        }
        val out = mutableListOf<CatalogBook>()
        for (b in list.sortedByDescending { score(it) }) if (out.none { Matching.sameWork(it, b) } && !Matching.similar(b.title, seed.title, 0.8)) out.add(b)
        return out
    }
}

@Composable
fun BookRowSimple(title: String, books: List<CatalogBook>, loading: Boolean) {
    if (books.isEmpty() && !loading) return
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (books.isEmpty()) items(3) { ShimmerTile() }
            items(books, key = { it.id }) { BookTile(it) }
        }
    }
}

/** Similar books and More by this author, streamed into two rows. */
@Composable
fun SimilarRows(seed: Similar.Seed) {
    val similar = remember(seed) { mutableStateListOf<CatalogBook>() }
    val byAuthor = remember(seed) { mutableStateListOf<CatalogBook>() }
    var loading by remember(seed) { mutableStateOf(true) }
    LaunchedEffect(seed, LangFilter.revision) {
        val raw = mutableListOf<CatalogBook>()
        val subs = Similar.clean(seed.subjects)
        coroutineScope {
            val jobs = mutableListOf<Pair<Boolean, suspend () -> List<CatalogBook>>>()
            subs.take(3).forEach { s -> jobs += false to { Similar.olSubject(s) }; jobs += false to { Catalogs.gutenberg(topic = s) } }
            subs.firstOrNull()?.let { s -> jobs += false to { Similar.google("subject:\"$s\"") } }
            jobs += false to { Similar.wikidata(seed.title, seed.language) }
            if (seed.author.isNotEmpty()) { jobs += true to { Similar.olAuthor(seed.author) }; jobs += true to { Similar.google("inauthor:\"${seed.author}\"") }; jobs += true to { Catalogs.gutenberg(search = seed.author) } }
            jobs.map { (author, f) -> launch {
                val r = (withTimeoutOrNull(12000) { try { f() } catch (e: Exception) { emptyList() } } ?: emptyList()).filter { keepBook(it) }
                if (author) {
                    val last = Matching.key(seed.author).split(" ").lastOrNull() ?: ""
                    for (b in r) if (Matching.key(b.author).contains(last) && byAuthor.none { Matching.sameWork(it, b) } && !Matching.similar(b.title, seed.title, 0.8)) byAuthor.add(b)
                } else {
                    raw += r
                    val ranked = Similar.rank(raw, seed).filter { b -> byAuthor.none { it.id == b.id } }.take(30)
                    similar.clear(); similar.addAll(ranked)
                }
            } }.forEach { it.join() }
        }
        loading = false
    }
    BookRowSimple("Similar books · كتب مشابهة", similar, loading && similar.isEmpty())
    BookRowSimple("More by this author · المزيد للمؤلف", byAuthor, false)
}

@Composable
fun BecauseYouReadRows() {
    val recent = LibraryStore.books.filter { it.lastOpened != null }.sortedByDescending { it.lastOpened }.take(2)
    for (b in recent) {
        val i = BookInfoStore.infos[b.id]
        Box(Modifier.padding(horizontal = 16.dp)) {
            Column {
                Text("Because you read “${b.title}” · لأنك قرأت", color = Dim, fontSize = 12.sp)
                SimilarRows(Similar.Seed(b.title, b.author, i?.subjects ?: emptyList(), LangFilter.code(b.language)))
            }
        }
    }
}

// MARK: Buy · شراء (prices only from keyless public APIs: Google Books and Apple Books; other stores are links)

data class BuyOption(val store: String, val domain: String, val url: String, val price: Double? = null, val currency: String? = null, val free: Boolean = false, val note: String = "") {
    val label: String get() = when {
        free -> "Free"
        price != null && currency != null -> try { NumberFormat.getCurrencyInstance().apply { this.currency = Currency.getInstance(this@BuyOption.currency) }.format(price) } catch (e: Exception) { "%.2f %s".format(price, currency) }
        else -> "See price"
    }
}

object Buy {
    val country: String get() = Locale.getDefault().country.ifEmpty { "US" }
    suspend fun load(title: String, author: String, isbn: String?): List<BuyOption> {
        val live = mutableListOf<BuyOption>()
        val q = isbn?.let { "isbn:$it" } ?: ("intitle:\"$title\"" + if (author.isNotEmpty()) " inauthor:\"$author\"" else "")
        Net.json(Net.url("https://www.googleapis.com/books/v1/volumes", mapOf("q" to q, "maxResults" to "5", "country" to country)))?.optJSONArray("items")?.let { items ->
            for (i in 0 until items.length()) {
                val it = items.getJSONObject(i); val s = it.optJSONObject("saleInfo") ?: continue
                val link = s.optString("buyLink").ifEmpty { it.optJSONObject("volumeInfo")?.optString("infoLink") ?: "" }; if (link.isEmpty()) continue
                if (s.optString("saleability") == "FREE") { live += BuyOption("Google Play Books", "play.google.com", link, free = true, note = "Free e-book"); break }
                val p = s.optJSONObject("retailPrice") ?: s.optJSONObject("listPrice")
                if (p != null) { live += BuyOption("Google Play Books", "play.google.com", link, p.optDouble("amount"), p.optString("currencyCode"), note = "E-book"); break }
            }
        }
        Net.json(Net.url("https://itunes.apple.com/search", mapOf("term" to (isbn ?: "$title $author"), "media" to "ebook", "limit" to "3", "country" to country)))?.optJSONArray("results")?.optJSONObject(0)?.let { r ->
            val price = if (r.has("price")) r.optDouble("price") else null
            r.optString("trackViewUrl").takeIf { it.isNotEmpty() }?.let { live += BuyOption("Apple Books", "books.apple.com", it, price, r.optString("currency"), free = price == 0.0, note = "E-book") }
        }
        val qq = URLEncoder.encode(isbn ?: "$title $author", "UTF-8")
        val amazon = when (country) { "EG" -> "www.amazon.eg"; "SA" -> "www.amazon.sa"; "AE" -> "www.amazon.ae"; "GB" -> "www.amazon.co.uk"; else -> "www.amazon.com" }
        val links = listOf(
            BuyOption("Amazon", amazon, "https://$amazon/s?k=$qq&i=stripbooks"), BuyOption("Kindle", amazon, "https://$amazon/s?k=$qq&i=digital-text"),
            BuyOption("Kindle Arabic (amazon.sa)", "www.amazon.sa", "https://www.amazon.sa/s?k=$qq&i=digital-text"),
            BuyOption("Kobo", "www.kobo.com", "https://www.kobo.com/search?query=$qq"), BuyOption("Barnes & Noble", "www.barnesandnoble.com", "https://www.barnesandnoble.com/s/$qq"),
            BuyOption("Jamalon · جملون", "jamalon.com", "https://jamalon.com/ar/catalogsearch/result/?q=$qq"), BuyOption("Neel wa Furat · نيل وفرات", "www.neelwafurat.com", "https://www.neelwafurat.com/search.aspx?search=books&keyword=$qq"),
            BuyOption("Kotobna · كتبنا", "www.kotobna.net", "https://www.kotobna.net/search?q=$qq"), BuyOption("Abjjad · أبجد", "www.abjjad.com", "https://www.abjjad.com/search?q=$qq"),
            BuyOption("Open Library · borrow", "openlibrary.org", "https://openlibrary.org/search?q=$qq&mode=ebooks&has_fulltext=true"),
        ).filter { l -> live.none { it.store == l.store } && !(country == "SA" && l.store.startsWith("Kindle Arabic")) }
        return live.sortedBy { if (it.free) -1.0 else it.price ?: 1e9 } + links
    }
}

@Composable
fun BuySection(title: String, author: String, isbn: String?) {
    var opts by remember(title) { mutableStateOf<List<BuyOption>?>(null) }
    var at by remember { mutableStateOf("") }
    LaunchedEffect(title) { opts = Buy.load(title, author, isbn); at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Text("Buy · شراء", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        val o = opts
        if (o == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Color.White)
        else {
            o.forEach { b ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(Card).clickable { Nav.browse(b.url, b.store) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SourceIcon(b.domain, b.store, 22.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) { Text(b.store, color = Color.White); if (b.note.isNotEmpty()) Text(b.note, color = Dim, fontSize = 11.sp) }
                    Text(b.label, color = if (b.price != null || b.free) Color.White else Dim, fontWeight = if (b.price != null || b.free) FontWeight.Bold else FontWeight.Normal)
                    Icon(Icons.Filled.OpenInNew, null, tint = Dim, modifier = Modifier.padding(start = 6.dp).size(18.dp))
                }
            }
            Text("Prices from Google Play Books and Apple Books, as of today $at. Other stores open their own page. No affiliate links; nothing is bought inside Libra.", color = Dim, fontSize = 11.sp)
        }
    }
}
