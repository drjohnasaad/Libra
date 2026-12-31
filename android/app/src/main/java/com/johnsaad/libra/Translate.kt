package com.johnsaad.libra

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/** On-device translation with ML Kit (models download once, then work offline). No cloud APIs or keys. */
object Translator {
    suspend fun identify(text: String): String = suspendCancellableCoroutine { c ->
        LanguageIdentification.getClient().identifyLanguage(text.take(500))
            .addOnSuccessListener { c.resume(if (it == "und") "" else it) }.addOnFailureListener { c.resume("") }
    }
    suspend fun translate(text: String, from: String, to: String, onDownloading: (Boolean) -> Unit): Result<String> {
        val src = TranslateLanguage.fromLanguageTag(from) ?: return Result.failure(Exception("Language $from isn't supported for offline translation"))
        val dst = TranslateLanguage.fromLanguageTag(to) ?: return Result.failure(Exception("Language $to isn't supported"))
        val client = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        onDownloading(true)
        val ready = suspendCancellableCoroutine<Boolean> { c ->
            client.downloadModelIfNeeded(DownloadConditions.Builder().build()).addOnSuccessListener { c.resume(true) }.addOnFailureListener { c.resume(false) }
        }
        onDownloading(false)
        if (!ready) { client.close(); return Result.failure(Exception("Couldn't download the translation model. Check the connection and try again.")) }
        val out = StringBuilder()
        // Translate paragraph by paragraph (the on-device model works best on shorter pieces).
        for (para in text.split(Regex("\\n{2,}")).filter { it.isNotBlank() }) {
            val r = suspendCancellableCoroutine<String?> { c -> client.translate(para).addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resume(null) } }
            if (r == null) { client.close(); return Result.failure(Exception("Translation failed")) }
            if (out.isNotEmpty()) out.append("\n\n")
            out.append(r)
        }
        client.close()
        return Result.success(out.toString())
    }
    val languages: List<String> get() = TranslateLanguage.getAllLanguages().sortedBy { Locale(it).getDisplayLanguage(Locale.ENGLISH) }
    fun name(code: String) = Locale(code).getDisplayLanguage(Locale.ENGLISH).ifEmpty { code } + Locale(code).getDisplayLanguage(Locale(code)).let { if (it.isNotEmpty() && it != Locale(code).getDisplayLanguage(Locale.ENGLISH)) " · $it" else "" }
}

@Composable
fun TranslateSheet(text: String, onSaveNote: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var from by remember { mutableStateOf("") }
    val phone = Locale.getDefault().language
    var to by remember { mutableStateOf(LibraryStore.prefStr("translate.to", phone)) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var pickFrom by remember { mutableStateOf(false) }
    var pickTo by remember { mutableStateOf(false) }
    LaunchedEffect(text) { from = Translator.identify(text).ifEmpty { "en" }; if (from == to) to = if (from == "ar") "en" else "ar" }
    LaunchedEffect(from, to) {
        if (from.isEmpty()) return@LaunchedEffect
        working = true; error = null; result = null
        Translator.translate(text, from, to) { downloading = it }.onSuccess { result = it }.onFailure { error = it.message }
        working = false
        LibraryStore.setPrefStr("translate.to", to)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF1C1C1E)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Translate", color = Color.White, fontSize = 18.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box { OutlinedButton({ pickFrom = true }) { Text(if (from.isEmpty()) "Detecting…" else Translator.name(from), maxLines = 1) }
                    DropdownMenu(pickFrom, { pickFrom = false }) { Translator.languages.forEach { l -> DropdownMenuItem(text = { Text(Translator.name(l)) }, onClick = { from = l; pickFrom = false }) } } }
                TextButton({ val f = from; from = to; to = f }) { Text("⇄", color = Color.White, fontSize = 18.sp) }
                Box { OutlinedButton({ pickTo = true }) { Text(Translator.name(to), maxLines = 1) }
                    DropdownMenu(pickTo, { pickTo = false }) { Translator.languages.forEach { l -> DropdownMenuItem(text = { Text(Translator.name(l)) }, onClick = { to = l; pickTo = false }) } } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip({ to = "ar" }, label = { Text("→ العربية") })
                AssistChip({ to = "en" }, label = { Text("→ English") })
                if (phone != "ar" && phone != "en") AssistChip({ to = phone }, label = { Text("→ ${Translator.name(phone)}") })
            }
            Text(text.take(600), color = Dim, fontSize = 13.sp, style = TextStyle(textDirection = TextDirection.Content))
            HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
            when {
                downloading -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp); Text("  Downloading the language model (first time only)…", color = Dim, fontSize = 13.sp) }
                working -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color.White)
                error != null -> Text(error!!, color = Color(0xFFFF8A80))
                result != null -> Text(result!!, color = Color.White, fontSize = 16.sp, style = TextStyle(textDirection = TextDirection.Content),
                    textAlign = if (to == "ar" || to == "fa" || to == "he" || to == "ur") TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth())
            }
            result?.let { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("translation", r)) }) { Text("Copy") }
                    if (onSaveNote != null) OutlinedButton({ onSaveNote(r); onDismiss() }) { Text("Save as note") }
                }
            }
            Text("Translated on your phone with Google ML Kit; nothing is sent to a server.", color = Dim, fontSize = 11.sp)
        }
    }
}
