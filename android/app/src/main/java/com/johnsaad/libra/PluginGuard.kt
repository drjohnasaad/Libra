// Libra 1.5: the legal-sources guard for plugins (Android). Copyright (C) 2026 John Saad. GPL-3.0-or-later.
//
// John's standing rule: no pirate or unlicensed sources. A plugin may run only while every host it contacts is a host of
// Libra's legal source registry (assets sources.json) or of the curated allowlist (assets plugin_allowlist.json), and is
// not on the pirate blocklist. The check is an OkHttp interceptor on every plugin request, every redirect hop and every
// image Coil loads for a plugin. There is deliberately no setting that turns it off.
package com.johnsaad.libra

import android.content.Context
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/** Marks an OkHttp request as a plugin's, so the network interceptor checks each hop. Copied onto redirects by OkHttp. */
class PluginTag(val id: String)

object PluginGuard {
    data class Verdict(val allowed: Boolean, val reason: String, val host: String)
    class Refusal(val host: String, val reason: String) :
        IOException("Blocked by Libra: ${host.ifEmpty { "this address" }} is not a licensed source ($reason).")
    data class Licensed(val host: String, val source: String)

    /** The header that marks an image request (Coil) of a plugin; it is removed before the request leaves the phone. */
    const val HEADER = "X-Libra-Plugin"

    var licensed: List<Licensed> = emptyList(); private set
    var blocklist: List<String> = listOf("libgen", "annas-archive", "z-lib", "zlibrary", "mangadex", "mangakakalot", "manganato", "bato.to", "novelfull", "lightnovelpub"); private set
    var codeHosts: List<String> = listOf("raw.githubusercontent.com", "github.com", "github.io"); private set
    var selfHosted: Set<String> = emptySet(); private set
    private var suffixes: List<String> = listOf(".local", ".lan", ".home.arpa")

    /** Called once at start: reads the two lists from the assets (shared with the iPhone app). */
    fun init(ctx: Context) {
        try {
            val a = JSONObject(ctx.assets.open("plugin_allowlist.json").bufferedReader().readText())
            val reg = JSONObject(ctx.assets.open("sources.json").bufferedReader().readText())
            val exclude = a.getJSONObject("registryExclude").getJSONArray("hosts").let { h -> (0 until h.length()).map { h.getString(it).lowercase() }.toSet() }
            val out = mutableListOf<Licensed>()
            val src = a.getJSONArray("sources")
            for (i in 0 until src.length()) {
                val s = src.getJSONObject(i); val hs = s.getJSONArray("hosts")
                for (j in 0 until hs.length()) out.add(Licensed(hs.getString(j).lowercase(), s.getString("name")))
            }
            val rs = reg.getJSONArray("sources")
            for (i in 0 until rs.length()) {
                val s = rs.getJSONObject(i)
                for (k in listOf("url", "site")) {
                    val h = hostOf(s.optString(k).replace("{q}", "")) ?: continue
                    if (h in exclude) continue
                    out.add(Licensed(h.removePrefix("www."), s.optString("name")))
                }
            }
            licensed = out.distinctBy { it.host }
            val bl = a.getJSONObject("blocklist").getJSONArray("entries")
            val rb = reg.optJSONArray("blocklist")
            blocklist = ((0 until bl.length()).map { bl.getString(it) } + (if (rb == null) emptyList() else (0 until rb.length()).map { rb.getString(it) }) + WebSearch.blocked)
                .map { it.lowercase() }.filter { it.isNotEmpty() }.distinct()
            codeHosts = a.getJSONObject("codeHosts").getJSONArray("hosts").let { h -> (0 until h.length()).map { h.getString(it).lowercase() } }
            selfHosted = a.getJSONObject("selfHosted").getJSONArray("ids").let { h -> (0 until h.length()).map { h.getString(it) }.toSet() }
            suffixes = a.getJSONObject("ownServers").getJSONArray("suffixes").let { h -> (0 until h.length()).map { h.getString(it) } }
        } catch (e: Exception) {
            // With broken lists nothing is licensed, so every plugin request is refused.
            licensed = emptyList()
        }
    }

    fun hostOf(url: String?): String? { if (url == null) return null; return try { URI(url).host?.lowercase() } catch (e: Exception) { null } }
    private fun under(h: String, d: String) = h == d || h.endsWith(".$d")
    fun pirateMatch(text: String): String? { val s = text.lowercase(); return blocklist.firstOrNull { s.contains(it) } }

    fun isOwnServer(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1") return true
        if (suffixes.any { h.endsWith(it) }) return true
        val p = h.split('.')
        if (p.size == 4 && p.all { it.toIntOrNull() != null }) {
            val a = p[0].toInt(); val b = p[1].toInt()
            return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
        }
        if (h.contains(':')) return h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80")
        return false
    }

    fun verdict(url: String?): Verdict {
        val u = try { URI(url ?: "") } catch (e: Exception) { return Verdict(false, "not a web address", "") }
        val scheme = u.scheme?.lowercase(); val host = u.host?.lowercase() ?: ""
        if (scheme != "https" && scheme != "http" || host.isEmpty()) return Verdict(false, "not a web address", host)
        pirateMatch(url!!)?.let { return Verdict(false, "on the pirate-site blocklist ($it)", host) }
        if (isOwnServer(host)) return Verdict(true, "your own server", host)
        licensed.firstOrNull { under(host, it.host) }?.let { return Verdict(true, it.source, host) }
        return Verdict(false, "not on Libra's list of licensed sources", host)
    }

    fun isCodeHost(url: String): Boolean {
        val h = hostOf(url) ?: return false
        if (pirateMatch(url) != null) return false
        return codeHosts.any { under(h, it) } || verdict(url).allowed
    }

    /** The hosts of the web addresses written in plugin code. */
    fun hostsInCode(code: String): List<String> =
        Regex("https?://([A-Za-z0-9.-]+\\.[A-Za-z]{2,})").findAll(code).map { it.groupValues[1].lowercase() }.distinct().toList()

    /** Whether a plugin may be installed and run; the same rules as the iPhone app (PluginGuard.swift). */
    fun installVerdict(id: String, sites: List<String>, codeHosts: List<String>): Verdict {
        sites.forEach { s -> pirateMatch(s)?.let { return Verdict(false, "its site is on the pirate-site blocklist ($it)", hostOf(s) ?: "") } }
        codeHosts.forEach { h -> pirateMatch(h)?.let { return Verdict(false, "its code contacts a pirate site ($it)", h) } }
        if (id in selfHosted) return Verdict(true, "your own server only", "")
        if (sites.isNotEmpty()) {
            sites.forEach { s -> val v = verdict(s); if (!v.allowed) return Verdict(false, "${v.host} is not on Libra's list of licensed sources", v.host) }
            return verdict(sites[0])
        }
        return codeHosts.map { verdict("https://$it/") }.firstOrNull { it.allowed } ?: Verdict(false, "it names no licensed site", codeHosts.firstOrNull() ?: "")
    }

    /** Turns the image header of a plugin into a tag, so the network interceptor checks the request. */
    private val tagger = Interceptor { chain ->
        val r = chain.request()
        val id = r.header(HEADER)
        if (id == null) chain.proceed(r) else chain.proceed(r.newBuilder().removeHeader(HEADER).tag(PluginTag::class.java, PluginTag(id)).build())
    }

    /** Checks every hop (the first request and each redirect) of a plugin's request. */
    private val checker = Interceptor { chain ->
        val r = chain.request()
        val tag = r.tag(PluginTag::class.java)
        if (tag != null) {
            val v = verdict(r.url.toString())
            if (!v.allowed) {
                val refusal = Refusal(v.host, v.reason)
                PluginStore.blockLater(tag.id, refusal)
                throw refusal
            }
        }
        chain.proceed(r)
    }

    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** The client of every plugin request (and of Coil, whose plugin images carry the header). */
    val client: OkHttpClient by lazy {
        Net.client.newBuilder().followRedirects(true).followSslRedirects(true).addInterceptor(tagger).addNetworkInterceptor(checker).build()
    }

    val userAgent get() = UA
}
