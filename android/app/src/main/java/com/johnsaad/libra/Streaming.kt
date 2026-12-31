package com.johnsaad.libra

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

/** Runs [block] off the main thread with a hard deadline; the caller never waits longer than [ms] (blocking I/O is left to finish alone). */
suspend fun <T> timed(ms: Long, block: suspend () -> T): T? {
    val d = LibraryStore.scope.async(Dispatchers.IO) { try { block() } catch (e: Exception) { null } }
    return withTimeoutOrNull(ms) { d.await() } ?: run { d.cancel(); null }
}

/** Background link checks: at most 6 at a time. */
val checkGate = Semaphore(6)

/** Progress of a streamed search: one chip per source (spinner → count, ✕ on failure / timeout), Stop. */
class SearchProgress {
    enum class State { RUNNING, DONE, FAILED, STOPPED }
    data class Source(val id: String, val label: String, val state: State = State.RUNNING, val count: Int = 0)

    val sources = mutableStateListOf<Source>()
    var job: Job? = null
    val running: Boolean get() = sources.any { it.state == State.RUNNING }
    val finished: Int get() = sources.count { it.state != State.RUNNING }
    val fraction: Float get() = if (sources.isEmpty()) 0f else finished.toFloat() / sources.size

    fun start(list: List<Pair<String, String>>) { job?.cancel(); sources.clear(); list.forEach { sources.add(Source(it.first, it.second)) } }
    fun add(id: String, label: String) { if (sources.none { it.id == id }) sources.add(Source(id, label)) }
    fun isRunning(id: String) = sources.firstOrNull { it.id == id }?.state == State.RUNNING
    fun done(id: String, n: Int) = set(id) { it.copy(state = State.DONE, count = n) }
    fun fail(id: String) = set(id) { it.copy(state = State.FAILED) }
    private fun set(id: String, f: (Source) -> Source) {
        val i = sources.indexOfFirst { it.id == id }
        if (i >= 0 && sources[i].state == State.RUNNING) sources[i] = f(sources[i])
    }
    fun stop() { job?.cancel(); for (i in sources.indices) if (sources[i].state == State.RUNNING) sources[i] = sources[i].copy(state = State.STOPPED) }
    fun reset() { job?.cancel(); sources.clear() }
}

@Composable
fun SearchProgressBar(p: SearchProgress, results: Int, extra: String = "", modifier: Modifier = Modifier) {
    if (p.sources.isEmpty()) return
    val frac by animateFloatAsState(p.fraction, label = "progress")
    Column(modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)), color = Color.White, trackColor = Card)
            if (p.running) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton({ p.stop() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(30.dp)) {
                    Icon(Icons.Filled.Stop, null, Modifier.size(16.dp)); Text(" Stop", fontSize = 12.sp)
                }
            }
        }
        var s = "${(p.fraction * 100).toInt()}% · ${p.finished} of ${p.sources.size} sources · $results result${if (results == 1) "" else "s"}"
        if (extra.isNotEmpty()) s += " · $extra"
        Text(s, color = Dim, fontSize = 12.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(p.sources, key = { it.id }) { src ->
                Row(Modifier.clip(RoundedCornerShape(50)).background(Card).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    when (src.state) {
                        SearchProgress.State.RUNNING -> CircularProgressIndicator(Modifier.size(10.dp), color = Color.White, strokeWidth = 1.5.dp)
                        SearchProgress.State.DONE -> Text("${src.count}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        SearchProgress.State.FAILED -> Icon(Icons.Filled.Close, null, tint = Dim, modifier = Modifier.size(11.dp))
                        SearchProgress.State.STOPPED -> Icon(Icons.Filled.Pause, null, tint = Dim, modifier = Modifier.size(11.dp))
                    }
                    Text(" " + src.label, color = if (src.state == SearchProgress.State.FAILED) Dim else Color.White, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }
}
