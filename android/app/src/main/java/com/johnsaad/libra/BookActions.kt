package com.johnsaad.libra

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 1.3: tap opens the book; long-press (with a haptic tick) opens the book menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bookPress(b: LibraryBook, onLongPress: () -> Unit): Modifier {
    val view = LocalView.current
    return this.combinedClickable(onClick = { LibraryStore.open(b) }, onLongClick = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLongPress() })
}

/** Long-press menu on any shelf book: Favourites, Details, Share, Delete download, Remove from Library. */
@Composable
fun BookMenuSheet(b0: LibraryBook, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val b = LibraryStore.book(b0.id) ?: b0
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    val downloaded = LibraryStore.isDownloaded(b)
    val size = remember(b.id, downloaded) { LibraryStore.downloadSize(b) }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Card) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(b.title, b.author, coverOf(b), 64.dp)
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(b.title, color = Ink, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (b.author.isNotEmpty()) Text(b.author, color = Dim, fontSize = 13.sp, maxLines = 1)
                    Text((if (b.favorite) "♥ " else "") + b.format.uppercase() + (if (b.progress > 0) " · ${(b.progress * 100).toInt()}% read" else "") +
                        if (downloaded) " · Downloaded" else " · Not on this phone", color = Dim, fontSize = 12.sp)
                }
            }
            HorizontalDivider(color = Ink.copy(alpha = 0.1f))
            item(if (b.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (b.favorite) "Remove from Favorites" else "Add to Favorites") {
                LibraryStore.toggleFavorite(b); onDismiss()
            }
            item(Icons.Filled.Info, "Details") { Nav.detail = workFrom(b); onDismiss() }
            item(Icons.Filled.Share, "Share") { share = !share }
            if (share) {
                item(Icons.Filled.AttachFile, "    Share file / Open in…") { Share.file(ctx, b); onDismiss() }
                item(Icons.Filled.Link, "    Share link") { Share.link(ctx, b.title, b.author, b.origin); onDismiss() }
                if (b.highlights.isNotEmpty()) item(Icons.Filled.Notes, "    Export highlights & notes") { Share.highlights(ctx, b); onDismiss() }
            }
            // 1.4: Asabunko's comic reader for a PDF, and the reading mode of a comic.
            if (b.format == "pdf") item(if (b.pdfAsComic) Icons.Filled.MenuBook else Icons.Filled.Image, if (b.pdfAsComic) "Read as a book (PDF reader)" else "Read as comic or manga") {
                LibraryStore.update(b.id) { it.copy(pdfAsComic = !it.pdfAsComic) }; onDismiss()
            }
            if (b.format in setOf("cbz", "cbr", "cb7", "cbt", "zip") || b.pdfAsComic) ReadingMode.entries.forEach { m ->
                item(Icons.Filled.SwapHoriz, (if (ReadingMode.of(b.comicMode) == m) "✓ " else "    ") + m.label) { LibraryStore.update(b.id) { it.copy(comicMode = m.key) }; onDismiss() }
            }
            if (downloaded) item(Icons.Filled.CloudOff, "Delete download · ${LibraryStore.sizeText(size)}", danger = true) { confirmDelete = true }
            item(Icons.Filled.Delete, "Remove from Library", danger = true) { confirmRemove = true }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Delete the downloaded file?") },
        text = { Text("Frees ${LibraryStore.sizeText(size)}. “${b.title}” stays in your library with its cover, place, bookmarks and notes. Open it any time to download it again.") },
        confirmButton = { TextButton({ LibraryStore.deleteDownload(b); confirmDelete = false; onDismiss() }) { Text("Delete download", color = Color(0xFFFF8A80)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } })
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text("Remove from Library?") },
        text = { Text("“${b.title}”, its file, bookmarks, highlights and notes are deleted from this phone.") },
        confirmButton = { TextButton({ LibraryStore.remove(b); confirmRemove = false; onDismiss() }) { Text("Remove", color = Color(0xFFFF8A80)) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } })
}

@Composable
private fun item(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) Color(0xFFFF8A80) else Ink)
        Text(label, color = if (danger) Color(0xFFFF8A80) else Ink, modifier = Modifier.padding(start = 16.dp))
    }
}
