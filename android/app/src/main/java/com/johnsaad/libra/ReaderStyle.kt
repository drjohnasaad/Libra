package com.johnsaad.libra

import android.app.Activity
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** Apple Books–style reading settings (global). */
@Serializable
data class ReaderStyle(
    val sizeIndex: Int = 4, val theme: String = "original", val matchSurroundings: Boolean = true, val font: String = "original",
    val bold: Boolean = false, val lineSpacing: Float = 1f, val charSpacing: Float = 0f, val wordSpacing: Float = 0f, val margins: Float = 1f,
    val justify: Boolean = true, val multipleColumns: Boolean = true, val turn: String = "curl", val brightness: Float? = null,
    // 1.3
    val lockBrightness: Boolean = false, val pageSound: Boolean = false, val paperTexture: Boolean = true,
) {
    val sizePercent get() = SIZES[sizeIndex.coerceIn(0, SIZES.size - 1)]
    fun save() = LibraryStore.setPrefStr("readerStyle.v12", Formats.json.encodeToString(this))
    companion object {
        val SIZES = listOf(75, 85, 92, 100, 108, 116, 125, 135, 148, 162, 180, 200)
        fun load(): ReaderStyle = try { Formats.json.decodeFromString(serializer(), LibraryStore.prefStr("readerStyle.v12", "{}")) } catch (e: Exception) { ReaderStyle() }
        /** Bundled OFL fonts (assets/fonts) standing in for Apple Books' faces; Arabic: Noto Naskh Arabic and Amiri. */
        val FONTS = listOf("original" to "Original", "literata" to "Literata", "sourceserif" to "Source Serif", "lora" to "Lora", "garamond" to "EB Garamond",
            "serif" to "Noto Serif", "sans" to "Roboto (sans)")
        val ARABIC_FONTS = listOf("original" to "Original", "naskh" to "Noto Naskh Arabic", "amiri" to "Amiri", "sans" to "Roboto")
        val FILES = mapOf("literata" to "Literata.ttf", "sourceserif" to "SourceSerif4.ttf", "lora" to "Lora.ttf", "garamond" to "EBGaramond.ttf",
            "naskh" to "NotoNaskhArabic.ttf", "amiri" to "Amiri-Regular.ttf")
        fun composeFont(key: String): FontFamily = when (key) {
            "literata" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/Literata.ttf")))
            "sourceserif" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/SourceSerif4.ttf")))
            "lora" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/Lora.ttf")))
            "garamond" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/EBGaramond.ttf")))
            "naskh" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/NotoNaskhArabic.ttf")))
            "amiri" -> FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromAsset(LibraApp.ctx.assets, "fonts/Amiri-Regular.ttf")))
            "sans" -> FontFamily.SansSerif
            else -> FontFamily.Serif
        }
    }
}

/** Apple Books' six themes (Original, Quiet, Paper, Bold, Calm, Focus) with dark variants for "Match surroundings". */
data class ReaderTheme(val key: String, val name: String, val bg: Long, val fg: Long, val dim: Long, val link: Long, val bold: Boolean = false, val font: String? = null) {
    fun css(v: Long) = String.format("#%06X", v and 0xFFFFFF)
    companion object {
        val ALL = listOf("original", "quiet", "paper", "bold", "calm", "focus")
        fun make(key: String, dark: Boolean): ReaderTheme = when {
            key == "quiet" -> ReaderTheme(key, "Quiet", 0xFF4A4A4D, 0xFFD3D3D6, 0xFFA0A0A4, 0xFFE6E6E9)
            key == "paper" && !dark -> ReaderTheme(key, "Paper", 0xFFEFEDE8, 0xFF2B2A28, 0xFF8A8780, 0xFF3A3936)
            key == "paper" -> ReaderTheme(key, "Paper", 0xFF1E1E1D, 0xFFE2E0DB, 0xFF8C8A86, 0xFFF0EEE9)
            key == "bold" && !dark -> ReaderTheme(key, "Bold", 0xFFFFFFFF, 0xFF000000, 0xFF8E8E93, 0xFF000000, bold = true)
            key == "bold" -> ReaderTheme(key, "Bold", 0xFF000000, 0xFFFFFFFF, 0xFF8E8E93, 0xFFFFFFFF, bold = true)
            key == "calm" && !dark -> ReaderTheme(key, "Calm", 0xFFF3E7D1, 0xFF4E3B28, 0xFF9C8667, 0xFF6B4F33)
            key == "calm" -> ReaderTheme(key, "Calm", 0xFF2A241D, 0xFFE6D8C2, 0xFF9B8B74, 0xFFF0E3CE)
            key == "focus" && !dark -> ReaderTheme(key, "Focus", 0xFFFBF5E6, 0xFF1F1C16, 0xFF8F8877, 0xFF2E2A22, font = "sourceserif")
            key == "focus" -> ReaderTheme(key, "Focus", 0xFF191712, 0xFFEFE6D0, 0xFF8E8676, 0xFFF7EEDA, font = "sourceserif")
            dark -> ReaderTheme("original", "Original", 0xFF000000, 0xFFE8E8EA, 0xFF8E8E93, 0xFFFFFFFF)
            else -> ReaderTheme("original", "Original", 0xFFFFFFFF, 0xFF000000, 0xFF8E8E93, 0xFF1A1A1A)
        }
    }
}

object ReaderCSS {
    fun systemDark(): Boolean = (LibraApp.ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    fun theme(s: ReaderStyle) = ReaderTheme.make(s.theme, s.matchSurroundings && systemDark())

    fun css(s: ReaderStyle, rtl: Boolean, paged: Boolean): String {
        val t = theme(s)
        val fontKey = if (s.font == "original") t.font else s.font
        val faces = ReaderStyle.FILES.entries.joinToString("") { (k, f) -> "@font-face{font-family:'libra-$k';src:url('file:///android_asset/fonts/$f');}" } +
            "@font-face{font-family:'libra-amiri';font-weight:bold;src:url('file:///android_asset/fonts/Amiri-Bold.ttf');}"
        val family = when (fontKey) {
            null, "original" -> ""
            "serif" -> "font-family:'Noto Serif',serif !important;"
            "sans" -> "font-family:sans-serif !important;"
            else -> "font-family:'libra-$fontKey',${if (rtl) "'libra-naskh'," else ""}serif !important;"
        }
        val weight = if (s.bold || t.bold) "font-weight:600 !important;" else ""
        val lh = String.format(java.util.Locale.US, "%.2f", 1.45f * s.lineSpacing)
        val align = if (s.justify) "text-align:justify;hyphens:auto;" else ""
        var out = faces +
            "html{-webkit-text-size-adjust:none;background:${if (paged) "transparent" else t.css(t.bg)} !important;margin:0 !important;padding:0 !important;border:0 !important;}" +
            "body{max-width:none !important;min-width:0 !important;box-sizing:border-box !important;background:transparent !important;color:${t.css(t.fg)} !important;font-size:${s.sizePercent}% !important;line-height:$lh !important;" +
            "letter-spacing:${s.charSpacing}em;word-spacing:${s.wordSpacing}em;$family$weight${if (rtl) "direction:rtl;" else ""}margin:0 !important;overflow-wrap:break-word;}" +
            "p,li,dd,blockquote{$align line-height:$lh !important;}" +
            "p,div,span,li,td,h1,h2,h3,h4,h5,h6,blockquote,em,i,b,strong,small,dd,dt{color:inherit !important;background-color:transparent !important;$family$weight}" +
            "a{color:${t.css(t.link)} !important;} img,svg,video{max-width:100% !important;height:auto !important;} pre{white-space:pre-wrap;}" +
            "mark.libra-hl{background:#ffd54a66;color:inherit;} mark.libra-find{background:#7fb2ff88;color:inherit;}"
        out += if (paged) "html,body{height:100vh !important;overflow:hidden !important;}" +
            "body{padding:0 !important;column-width:100vw !important;column-gap:0 !important;column-fill:auto !important;width:100vw !important;}" +
            "img,svg,video{max-height:92vh !important;object-fit:contain;break-inside:avoid;} h1,h2,h3{break-after:avoid;}"
        else "body{padding:22px 20px 120px 20px !important;}"
        return out
    }
}

@Composable
fun ThemesSheet(style: ReaderStyle, onChange: (ReaderStyle) -> Unit, isPdf: Boolean = false, rtl: Boolean = false, onDismiss: () -> Unit) {
    val activity = LocalContext.current as? Activity
    var customize by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(style.brightness ?: activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.6f) }
    fun set(s: ReaderStyle) { s.save(); onChange(s) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF1C1C1E)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (customize) "Customize" else "Themes & Settings", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (!customize) {
                BrightnessControls(style, brightness, { brightness = it }) { set(it) }
                if (!isPdf) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.1f)), verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ if (style.sizeIndex > 0) set(style.copy(sizeIndex = style.sizeIndex - 1)) }, Modifier.weight(1f)) { Text("A", color = Color.White, fontSize = 15.sp) }
                        Box(Modifier.width(1.dp).height(24.dp).background(Color.White.copy(alpha = 0.25f)))
                        TextButton({ if (style.sizeIndex < ReaderStyle.SIZES.size - 1) set(style.copy(sizeIndex = style.sizeIndex + 1)) }, Modifier.weight(1f)) { Text("A", color = Color.White, fontSize = 24.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ReaderStyle.SIZES.indices.forEach { i -> Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= style.sizeIndex) Color.White else Color.White.copy(alpha = 0.2f))) }
                    }
                    StylePreview(style, rtl)
                }
                Text("Themes", color = Dim, fontSize = 13.sp)
                val dark = style.matchSurroundings && ReaderCSS.systemDark()
                ReaderTheme.ALL.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            val t = ReaderTheme.make(k, dark)
                            val sel = style.theme == k
                            Column(Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(12.dp)).background(Color(t.bg))
                                .border(if (sel) 3.dp else 1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                                .clickable { set(style.copy(theme = k)) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Aa", color = Color(t.fg), fontSize = 24.sp, fontFamily = ReaderStyle.composeFont(t.font ?: "serif"), fontWeight = if (t.bold) FontWeight.Bold else FontWeight.Normal)
                                Text(t.name, color = Color(t.fg), fontSize = 11.sp)
                            }
                        }
                    }
                }
                if (!isPdf) {
                    Text("Font", color = Dim, fontSize = 13.sp)
                    val t = ReaderCSS.theme(style)
                    val fonts = (if (rtl) ReaderStyle.ARABIC_FONTS + ReaderStyle.FONTS else ReaderStyle.FONTS + ReaderStyle.ARABIC_FONTS).distinctBy { it.first }
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        state = androidx.compose.foundation.lazy.rememberLazyListState(maxOf(0, fonts.indexOfFirst { it.first == style.font }))) {
                        items(fonts.size) { i ->
                            val (k, n) = fonts[i]
                            val sel = style.font == k
                            val fam = ReaderStyle.composeFont(if (k == "original") (t.font ?: "serif") else k)
                            Column(Modifier.width(112.dp).height(88.dp).clip(RoundedCornerShape(12.dp)).background(Color(t.bg))
                                .border(if (sel) 3.dp else 1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                                .clickable { set(style.copy(font = k)) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Aa أب", color = Color(t.fg), fontSize = 22.sp, fontFamily = fam)
                                Text(n, color = Color(t.fg), fontSize = 12.sp, fontFamily = fam, maxLines = 1)
                                Text("Book · كتاب", color = Color(t.dim), fontSize = 11.sp, fontFamily = fam)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Match surroundings", color = Color.White); Text("Themes turn dark when the phone is in dark mode", color = Dim, fontSize = 12.sp) }
                    Switch(style.matchSurroundings, { set(style.copy(matchSurroundings = it)) }, colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color.White))
                }
                Text("Page turn", color = Dim, fontSize = 13.sp)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("curl" to "Curl", "slide" to "Slide", "fade" to "Fade", "scroll" to "Scroll").forEachIndexed { i, (k, l) ->
                        SegmentedButton(style.turn == k, { set(style.copy(turn = k)) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(l, fontSize = 12.sp) }
                    }
                }
                if (!isPdf) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Paper texture", color = Color.White); Text("A faint paper grain and a shadow at the spine", color = Dim, fontSize = 12.sp) }
                    Switch(style.paperTexture, { set(style.copy(paperTexture = it)) }, colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color.White))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Page-turn sound", color = Color.White); Text("A soft paper sound when a page turns", color = Dim, fontSize = 12.sp) }
                    Switch(style.pageSound, { set(style.copy(pageSound = it)); if (it) PageSound.play() }, colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color.White))
                }
                if (!isPdf) OutlinedButton({ customize = true }, Modifier.fillMaxWidth()) { Icon(Icons.Filled.Tune, null); Text("  Customize: spacing, margins, bold") }
            } else {
                Text("Font", color = Dim, fontSize = 13.sp)
                (if (rtl) ReaderStyle.ARABIC_FONTS else ReaderStyle.FONTS + ReaderStyle.ARABIC_FONTS.drop(1).take(2)).forEach { (k, n) ->
                    Row(Modifier.fillMaxWidth().clickable { set(style.copy(font = k)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(n, color = Color.White, fontSize = 18.sp, fontFamily = ReaderStyle.composeFont(k), modifier = Modifier.weight(1f))
                        if (style.font == k) Icon(Icons.Filled.Check, null, tint = Color.White)
                    }
                }
                @Composable fun toggle(label: String, v: Boolean, f: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = Color.White, modifier = Modifier.weight(1f)); Switch(v, f, colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color.White))
                }
                @Composable fun slider(label: String, v: Float, r: ClosedFloatingPointRange<Float>, f: (Float) -> Unit) = Column {
                    Text(label, color = Color.White, fontSize = 14.sp)
                    Slider(v, f, valueRange = r, colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White))
                }
                toggle("Bold text", style.bold) { set(style.copy(bold = it)) }
                slider("Line spacing", style.lineSpacing, 0.8f..1.6f) { set(style.copy(lineSpacing = it)) }
                slider("Character spacing", style.charSpacing, 0f..0.12f) { set(style.copy(charSpacing = it)) }
                slider("Word spacing", style.wordSpacing, 0f..0.5f) { set(style.copy(wordSpacing = it)) }
                slider("Margins", style.margins, 0.4f..2f) { set(style.copy(margins = it)) }
                toggle("Justify text", style.justify) { set(style.copy(justify = it)) }
                toggle("Allow multiple columns", style.multipleColumns) { set(style.copy(multipleColumns = it)) }
                TextButton({ set(ReaderStyle(theme = style.theme, sizeIndex = style.sizeIndex, turn = style.turn)) }) { Text("Reset to publisher defaults", color = Color.White) }
                TextButton({ customize = false }) { Text("Back", color = Color.White) }
            }
        }
    }
}

/** Brightness slider and "Lock brightness" (screen stays on and keeps this brightness while reading). */
@Composable
fun BrightnessControls(style: ReaderStyle, brightness: Float, onBrightness: (Float) -> Unit, set: (ReaderStyle) -> Unit) {
    val activity = LocalContext.current as? Activity
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.BrightnessLow, null, tint = Color.White.copy(alpha = 0.7f))
            Slider(brightness, { v -> onBrightness(v); activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = v } }; set(style.copy(brightness = v)) },
                Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0.03f..1f, colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White))
            Icon(Icons.Filled.BrightnessHigh, null, tint = Color.White)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (style.lockBrightness) Icons.Filled.Lock else Icons.Filled.LockOpen, null, tint = Color.White)
            Column(Modifier.weight(1f).padding(start = 10.dp)) { Text("Lock brightness", color = Color.White); Text("Screen stays on at this brightness while reading", color = Dim, fontSize = 12.sp) }
            Switch(style.lockBrightness, { v ->
                val n = style.copy(lockBrightness = v, brightness = if (v) brightness else style.brightness)
                set(n); ReaderWindow.apply(activity, n)
            }, colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Color.White))
        }
    }
}

/** Live preview: a small page in the chosen theme, font, size and spacing (the book behind the sheet changes too). */
@Composable
fun StylePreview(style: ReaderStyle, rtl: Boolean) {
    val t = ReaderCSS.theme(style)
    val size = 15f * style.sizePercent / 100f
    val fam = ReaderStyle.composeFont(if (style.font == "original") (t.font ?: "serif") else style.font)
    val dir = if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides dir) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(t.bg))
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp)).padding(horizontal = (10 + 8 * style.margins).dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy((6 * style.lineSpacing).dp)) {
            Text(if (rtl) "الفصل الأول" else "Chapter One", color = Color(t.dim), fontSize = (size * 0.8f).sp, fontFamily = fam)
            Text(if (rtl) "في البدء كانت الكلمة، وكان الكتاب رفيق الطريق." else "It was the best of times; the book lay open, its pages warm in the lamplight.",
                color = Color(t.fg), fontSize = size.sp, fontFamily = fam, lineHeight = (size * 1.45f * style.lineSpacing).sp,
                letterSpacing = (style.charSpacing * size).sp, fontWeight = if (style.bold || t.bold) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = if (style.justify) androidx.compose.ui.text.style.TextAlign.Justify else androidx.compose.ui.text.style.TextAlign.Start)
            Text("كتاب · Libra", color = Color(t.dim), fontSize = (size * 0.85f).sp, fontFamily = fam)
        }
    }
}
