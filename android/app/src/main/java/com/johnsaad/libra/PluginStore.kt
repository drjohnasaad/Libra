// Libra 1.5: plugin repositories and installed plugins on Android, behind the legal-sources guard.
// Follows the source lists of Asabunko by Stiven Gjekaj (GPL-3.0-or-later). Copyright (C) 2026 John Saad.
package com.johnsaad.libra

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object PluginStore {
    enum class Format(val label: String) { LNREADER("LNReader"), AIDOKU("Aidoku"), PAPERBACK("Paperback") }
    data class Repo(val id: String, val url: String, val format: Format?, val name: String?)
    data class Listing(val sourceId: String, val name: String, val lang: String, val version: String, val code: String, val novels: Boolean,
                       val adult: Boolean, val format: Format, val site: String?) { val key get() = format.name.lowercase() + "/" + sourceId }
    data class Installed(val key: String, val sourceId: String, val name: String, val version: String, val format: Format, val repo: String,
                         val site: String?, val allowed: Boolean, val reason: String, val novels: Boolean)

    val knownRepos = listOf(
        "LNReader plugins" to "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json",
        "Aidoku Community sources (iPhone only)" to "https://aidoku-community.github.io/sources/index.min.json",
        "Paperback (Inkdex) 0.9 extensions" to "https://inkdex.github.io/extensions/0.9/stable/versioning.json",
    )

    val repos = mutableStateListOf<Repo>()
    val installed = mutableStateListOf<Installed>()
    val listings = mutableStateMapOf<String, List<Listing>>()
    val busy = mutableStateListOf<String>()
    var message by mutableStateOf<String?>(null)

    private val loaded = ConcurrentHashMap<String, PluginSource>()
    private lateinit var app: Context
    private lateinit var dir: File
    private val main = Handler(Looper.getMainLooper())

    fun init(ctx: Context) {
        app = ctx.applicationContext
        dir = File(ctx.filesDir, "plugins").apply { mkdirs() }
        val text = app.getSharedPreferences("plugins", Context.MODE_PRIVATE).getString("state", null) ?: return
        try {
            val o = JSONObject(text)
            o.optJSONArray("repos")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { r ->
                repos.add(Repo(r.getString("id"), r.getString("url"), r.optString("format").takeIf { it.isNotEmpty() }?.let { Format.valueOf(it) }, r.optString("name").takeIf { it.isNotEmpty() }))
            } }
            o.optJSONArray("installed")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { p ->
                installed.add(Installed(p.getString("key"), p.getString("sourceId"), p.getString("name"), p.getString("version"), Format.valueOf(p.getString("format")),
                    p.getString("repo"), p.optString("site").takeIf { it.isNotEmpty() }, p.getBoolean("allowed"), p.getString("reason"), p.optBoolean("novels")))
            } }
        } catch (_: Exception) {}
    }

    private fun save() {
        val o = JSONObject()
        o.put("repos", JSONArray().apply { repos.forEach { r -> put(JSONObject().put("id", r.id).put("url", r.url).put("format", r.format?.name ?: "").put("name", r.name ?: "")) } })
        o.put("installed", JSONArray().apply { installed.forEach { p -> put(JSONObject().put("key", p.key).put("sourceId", p.sourceId).put("name", p.name).put("version", p.version)
            .put("format", p.format.name).put("repo", p.repo).put("site", p.site ?: "").put("allowed", p.allowed).put("reason", p.reason).put("novels", p.novels)) } })
        app.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().putString("state", o.toString()).apply()
    }

    private fun codeFile(key: String) = File(dir, key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".js")
    fun plugin(key: String) = installed.firstOrNull { it.key == key }
    val allowedPlugins get() = installed.filter { it.allowed }
    fun listing(r: Repo) = listings[r.id] ?: emptyList()

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        Net.client.newCall(Request.Builder().url(url).header("User-Agent", Net.UA).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("$url answered ${r.code}")
            r.body?.string() ?: ""
        }
    }

    // MARK: Repositories

    suspend fun addRepo(text: String) {
        val t = text.trim()
        val url = if (t.contains("://")) t else "https://$t"
        if (PluginGuard.hostOf(url) == null) { message = "That is not a web address."; return }
        PluginGuard.pirateMatch(url)?.let { message = "Refused: the address is on Libra's pirate-site list ($it)."; return }
        if (repos.any { it.url == url }) { message = "That list is already added."; return }
        val r = Repo(UUID.randomUUID().toString(), url, null, knownRepos.firstOrNull { it.second == url }?.first)
        repos.add(r); save()
        refresh(r)
    }

    fun removeRepo(r: Repo) { repos.removeAll { it.id == r.id }; listings.remove(r.id); save() }

    suspend fun refreshAll() { repos.toList().forEach { refresh(it) } }

    suspend fun refresh(repo: Repo) {
        val k = "repo-" + repo.id
        busy.add(k)
        try {
            val text = get(repo.url)
            val format = repo.format ?: detect(repo.url, text) ?: run { message = "Libra cannot read this list. It must be an LNReader, Aidoku or Paperback 0.9 repository."; return }
            listings[repo.id] = withContext(Dispatchers.Default) { parse(format, text, repo.url) }
            val i = repos.indexOfFirst { it.id == repo.id }
            if (i >= 0) repos[i] = repo.copy(format = format, name = repo.name ?: PluginGuard.hostOf(repo.url))
            save()
        } catch (e: Exception) { message = "The list did not load: ${e.message}" } finally { busy.remove(k) }
    }

    private fun detect(url: String, text: String): Format? {
        val path = try { URI(url).path.lowercase() } catch (e: Exception) { "" }
        if (path.endsWith("plugins.min.json") || path.endsWith("plugins.json")) return Format.LNREADER
        if (path.endsWith("versioning.json")) return Format.PAPERBACK
        if (path.endsWith("index.min.json") || path.endsWith("index.json")) return Format.AIDOKU
        val t = text.trimStart()
        return try {
            if (t.startsWith("[")) { val f = JSONArray(t).optJSONObject(0); if (f?.has("site") == true || f?.optString("url")?.endsWith(".js") == true) Format.LNREADER else Format.AIDOKU }
            else { val o = JSONObject(t); if (o.has("builtWith") || (o.has("repository") && o.has("sources"))) Format.PAPERBACK else if (o.has("sources")) Format.AIDOKU else null }
        } catch (e: Exception) { null }
    }

    private fun parse(format: Format, text: String, url: String): List<Listing> {
        val base = URI(url)
        fun objects(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        return when (format) {
            Format.LNREADER -> objects(JSONArray(text)).mapNotNull { o ->
                val code = o.optString("url").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Listing(o.getString("id"), o.optString("name"), o.optString("lang").trim('\u200E', '\u200F', ' '), o.optString("version"), code, true, false, format, o.optString("site").takeIf { it.isNotEmpty() })
            }
            Format.AIDOKU -> {
                val t = text.trimStart()
                val items = if (t.startsWith("[")) objects(JSONArray(t)) else objects(JSONObject(t).optJSONArray("sources"))
                items.mapNotNull { o ->
                    val dl = o.optString("downloadURL").ifEmpty { o.optString("file").takeIf { it.isNotEmpty() }?.let { "sources/$it" } ?: return@mapNotNull null }
                    val langs = o.optJSONArray("languages")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOfNotNull(o.optString("lang").takeIf { it.isNotEmpty() })
                    Listing(o.getString("id"), o.optString("name"), if (langs.size > 1) "Multi" else langs.firstOrNull() ?: "", o.opt("version")?.toString() ?: "",
                        base.resolve(dl).toString(), (o.optString("id") + " " + o.optString("name")).lowercase().contains("novel"), o.optInt("contentRating", o.optInt("nsfw")) >= 2,
                        format, o.optString("baseURL").takeIf { it.isNotEmpty() })
                }
            }
            Format.PAPERBACK -> {
                val folder = if (url.endsWith("versioning.json")) url.removeSuffix("versioning.json") else if (url.endsWith("/")) url else "$url/"
                objects(JSONObject(text).optJSONArray("sources")).mapNotNull { o ->
                    val caps = o.opt("capabilities")
                    val mask = when (caps) { is JSONArray -> (0 until caps.length()).fold(0) { m, i -> m or caps.optInt(i) }; is Number -> caps.toInt(); else -> 65 }
                    if (mask and 1 == 0 || mask and 64 == 0) return@mapNotNull null
                    Listing(o.getString("id"), o.optString("name"), o.optString("language"), o.optString("version"), folder + o.getString("id") + "/index.js",
                        false, o.optString("contentRating") == "ADULT", format, null)
                }
            }
        }
    }

    fun preCheck(l: Listing): PluginGuard.Verdict? {
        val site = l.site ?: return null
        if (l.sourceId in PluginGuard.selfHosted) return PluginGuard.Verdict(true, "your own server only", "")
        return PluginGuard.verdict(site)
    }

    // MARK: Install, update, remove

    fun blockText(reason: String) = "Blocked — not a licensed source: $reason. Libra runs plugins only for sites on its list of legal, licensed sources."

    suspend fun install(l: Listing, repo: Repo) {
        if (l.format == Format.AIDOKU) { message = "Aidoku sources are WebAssembly programs and run in Libra for iPhone only; Libra for Android cannot run them yet."; return }
        busy.add(l.key)
        unload(l.key)
        codeFile(l.key).delete()
        var allowed = false; var reason: String
        try {
            if (!PluginGuard.isCodeHost(l.code)) throw PluginGuard.Refusal(PluginGuard.hostOf(l.code) ?: "", "its code is not on a known code host")
            val code = get(l.code)
            val sites = if (l.format == Format.LNREADER) listOfNotNull(l.site) else emptyList()
            val v = PluginGuard.installVerdict(l.sourceId, sites, PluginGuard.hostsInCode(code))
            allowed = v.allowed
            reason = if (v.allowed) v.reason else blockText(v.reason)
            // A blocked plugin never runs, so its code is not kept.
            if (allowed) codeFile(l.key).writeText(code)
        } catch (e: Exception) {
            reason = blockText((e as? PluginGuard.Refusal)?.reason ?: "it could not be checked: ${e.message}")
        }
        val p = Installed(l.key, l.sourceId, l.name, l.version, l.format, repo.url, l.site, allowed, reason, l.novels)
        installed.removeAll { it.key == p.key }
        installed.add(p)
        installed.sortBy { it.name.lowercase() }
        save()
        busy.remove(l.key)
        message = if (allowed) "${p.name} installed ($reason)." else "${p.name}: Blocked — not a licensed source."
    }

    suspend fun update(p: Installed) {
        val repo = repos.firstOrNull { it.url == p.repo } ?: run { message = "Its repository list was removed; add it again to update."; return }
        refresh(repo)
        val l = listing(repo).firstOrNull { it.key == p.key } ?: run { message = "${p.name} is no longer in its list."; return }
        install(l, repo)
    }

    suspend fun updateAll() { installed.toList().forEach { update(it) } }

    fun hasUpdate(p: Installed): Boolean {
        val repo = repos.firstOrNull { it.url == p.repo } ?: return false
        return listing(repo).firstOrNull { it.key == p.key }?.let { it.version != p.version } ?: false
    }

    fun remove(p: Installed) { unload(p.key); codeFile(p.key).delete(); installed.removeAll { it.key == p.key }; save() }

    private fun unload(key: String) { loaded.remove(key)?.close() }

    // MARK: The guard at run time

    /** Called from the network interceptor on any thread: the plugin is stopped on the main thread. */
    fun blockLater(key: String, r: PluginGuard.Refusal) { main.post { block(key, r) } }

    /** On the first refused request the plugin is stopped, marked Blocked, and its code deleted; it never runs again. */
    fun block(key: String, r: PluginGuard.Refusal) {
        val i = installed.indexOfFirst { it.key == key }
        if (i < 0 || !installed[i].allowed) return
        installed[i] = installed[i].copy(allowed = false, reason = blockText("it contacted ${r.host.ifEmpty { "an address" }}, which is ${r.reason}"))
        unload(key); codeFile(key).delete(); save()
        message = "${installed[i].name} was stopped: it contacted ${r.host}, which is not a licensed source."
    }

    suspend fun source(p: Installed): PluginSource {
        val current = plugin(p.key)
        if (current == null || !current.allowed) throw PluginGuard.Refusal(p.site?.let { PluginGuard.hostOf(it) } ?: "", "the plugin is blocked")
        loaded[p.key]?.let { return it }
        val code = withContext(Dispatchers.IO) { codeFile(p.key).readText() }
        val s = withContext(Dispatchers.IO) {
            when (p.format) {
                Format.LNREADER -> LnReaderSource.load(p.key, code, app)
                Format.PAPERBACK -> PaperbackSource.load(p.key, p.sourceId, code, app)
                Format.AIDOKU -> throw java.io.IOException("Aidoku sources run in Libra for iPhone only.")
            }
        }
        if (plugin(p.key)?.allowed != true) { s.close(); throw PluginGuard.Refusal("", "the plugin was blocked") }
        loaded[p.key] = s
        return s
    }
}
