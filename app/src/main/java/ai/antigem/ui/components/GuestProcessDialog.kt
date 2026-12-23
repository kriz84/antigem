package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.Droidspaces
import ai.antigem.data.local.droidspaces.GuestProcesses
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

/** One read when opened, then only on request. Always discard the previous result on refresh. */
internal class GuestScan {
    var snapshot by mutableStateOf<GuestProcesses?>(null)
    var failed by mutableStateOf(false)
    var request by mutableIntStateOf(0)
        private set

    fun refresh() {
        snapshot = null
        failed = false
        request++
    }
}

@Composable
internal fun rememberGuestScan(guest: Droidspaces.Container, read: suspend (Droidspaces.Container) -> GuestProcesses): GuestScan {
    val scan = remember(guest) { GuestScan() }
    LaunchedEffect(guest, scan.request) {
        try {
            scan.snapshot = read(guest)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            scan.failed = true
        }
    }
    return scan
}

@Composable
internal fun GuestProcessDialog(
    guest: Droidspaces.Container, scan: GuestScan, fallback: List<String> = emptyList(), close: () -> Unit
) {
    val t = L.droidspaces
    val current = scan.snapshot
    var query by remember(guest) { mutableStateOf("") }
    val legacy = current != null && !current.complete && current.entries.size == 1 && fallback.isNotEmpty()
    // Older kernels may not support scoped procfs access. The existing account snapshot is
    // display-only, never used to authorise a stop or shown after a failed identity check.
    val entries = remember(current, fallback) {
        if (legacy) fallback.mapNotNull { line ->
            val pid = line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
            val name = line.substringAfter(' ').trim()
            if (pid > 0 && name.isNotEmpty()) GuestProcesses.Entry(pid, name) else null
        }.distinctBy { it.pid }
        else current?.entries.orEmpty()
    }
    val filtered = remember(entries, query) { entries.filter { it.matches(query.trim()) } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("${t.optProcesses} · ${guest.name}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    scan.failed -> Text(t.stopProcessFailed, color = MaterialTheme.colorScheme.error)
                    current == null -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(t.stopProcessScan)
                    }
                    else -> {
                        if (!current.complete) Text(if (legacy) t.processFallback else t.processPartial,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                            label = { Text(t.processSearch) }, singleLine = true)
                        if (filtered.isEmpty()) Text(t.processEmpty)
                        else key(query, current) {
                            LazyColumn(Modifier.weight(1f, fill = false)) {
                                items(filtered, key = { it.pid }) { process ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                        Text(process.name, Modifier.weight(1f))
                                        Text("PID ${process.pid}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (!legacy) TextButton(onClick = scan::refresh, enabled = scan.failed || current != null) { Text(t.refresh) }
        },
        confirmButton = { TextButton(onClick = close) { Text(L.common.close) } }
    )
}
