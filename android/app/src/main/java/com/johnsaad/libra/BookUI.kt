package com.johnsaad.libra

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

object FormatStyle {
    fun color(f: String): Color = when (f.lowercase()) {
        "pdf" -> Color(0xFF9E3D38)
        "epub" -> Color(0xFF3D619E)
        "txt" -> Color(0xFF61616B)
        "html", "htm", "wikisource" -> Color(0xFFA36B2E)
        "fb2" -> Color(0xFF734D9E)
        "mobi", "azw3", "azw", "prc" -> Color(0xFF855C38)
        "cbz", "cbr" -> Color(0xFF9E4278)
        "docx", "doc" -> Color(0xFF4A4F9E)
        "djvu" -> Color(0xFF4D5C70)
        else -> Color(0xFF52525C)
    }
    fun icon(f: String): ImageVector = when (f.lowercase()) {
        "pdf" -> Icons.Filled.PictureAsPdf
        "epub" -> Icons.AutoMirrored.Filled.MenuBook
        "txt" -> Icons.Filled.Notes
        "html", "htm" -> Icons.Filled.Code
        "wikisource" -> Icons.Filled.Public
        "fb2" -> Icons.Filled.AutoStories
        "mobi", "azw3", "azw", "prc" -> Icons.Filled.Book
        "cbz", "cbr" -> Icons.Filled.Image
        "docx", "doc" -> Icons.AutoMirrored.Filled.Article
        else -> Icons.Filled.Description
    }
    fun label(f: String) = if (f.lowercase() == "wikisource") "WIKI" else f.uppercase()
}

/** Small rounded chip with icon + format (+N when a remote book has several formats). */
@Composable
fun FormatBadge(format: String, extra: Int = 0, modifier: Modifier = Modifier) {
    Row(modifier.shadow(2.dp, RoundedCornerShape(5.dp)).clip(RoundedCornerShape(5.dp)).background(FormatStyle.color(format).copy(alpha = 0.93f))
        .border(0.5.dp, Color.Black.copy(alpha = 0.35f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(FormatStyle.icon(format), null, tint = Color.White, modifier = Modifier.size(9.dp))
        Text(" " + FormatStyle.label(format) + if (extra > 0) " +$extra" else "", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

fun Work.badge(): Pair<String, Int>? {
    val all = books.flatMap { it.formatList }.distinct()
    val first = books.firstNotNullOfOrNull { it.bestFile?.format } ?: all.firstOrNull() ?: return null
    return first to maxOf(0, all.size - 1)
}

/** ↓ → progress ring → ✓ Read. */
@Composable
fun DownloadIcon(key: String, have: LibraryBook?, size: Dp = 26.dp, onDownload: () -> Unit) {
    val p = LibraryStore.downloads[key]
    AnimatedContent(targetState = when { have != null -> 2; p != null -> 1; else -> 0 }, label = "dl") { st ->
        when (st) {
            2 -> Icon(Icons.Filled.CheckCircle, "Read", tint = Color.White, modifier = Modifier.size(size).clip(CircleShape).clickable { have?.let { LibraryStore.open(it) } })
            1 -> CircularProgressIndicator(progress = { LibraryStore.downloads[key] ?: 0f }, modifier = Modifier.size(size * 0.85f), color = Color.White, strokeWidth = 3.dp, trackColor = Color.White.copy(alpha = 0.25f))
            else -> Icon(Icons.Filled.Download, "Download", tint = Color.White, modifier = Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { onDownload() }.padding(3.dp))
        }
    }
}

@Composable
fun RatingLine(info: BookInfo?, compact: Boolean = false) {
    val a = info?.ratingAverage; val c = info?.ratingCount
    if (a != null && c != null && c > 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (i in 0 until 5) {
                val icon = when { i + 0.75 <= a -> Icons.Filled.Star; i + 0.25 <= a -> Icons.Filled.StarHalf; else -> Icons.Filled.StarBorder }
                Icon(icon, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(if (compact) 9.dp else 12.dp))
            }
            Text(" " + if (compact) "%.1f".format(a) else info.ratingText, color = Dim, fontSize = if (compact) 10.sp else 12.sp, maxLines = 1)
        }
    } else if (!compact) Text("No ratings yet", color = Dim, fontSize = 12.sp)
}

/** Cover with the format badge in the corner. */
@Composable
fun BadgedCover(title: String, author: String, url: String?, width: Dp = 110.dp, badge: Pair<String, Int>? = null, progress: Double? = null) {
    Box {
        Cover(title, author, url, width, progress)
        if (badge != null && width >= 50.dp) FormatBadge(badge.first, badge.second, Modifier.align(Alignment.TopStart).padding(4.dp))
    }
}

@Composable
fun BookTileV2(b: CatalogBook) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val info = BookInfoStore.info(b.id)
    val have = LibraryStore.has(b)
    Column(Modifier.width(110.dp)) {
        Box(Modifier.clickable { Nav.show(b) }) {
            BadgedCover(b.title, b.author, b.coverUrl ?: info?.cover, 110.dp, have?.let { it.format to 0 } ?: b.badge, have?.progress)
            if (b.hasDirect) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(3.dp)) {
                DownloadIcon(b.id, have, 24.dp) { scope.launch { LibraryStore.download(b, openWhenDone = false) } }
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(Modifier.clickable { Nav.show(b) }) {
            Text(b.title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceIcon(b.sourceDomain, b.sourceName, 12.dp)
                Text(" " + (if (b.source.flag.isEmpty()) "" else b.source.flag + " ") + b.sourceName, fontSize = 11.sp, color = Dim, maxLines = 1)
            }
            RatingLine(info, compact = true)
        }
    }
}
