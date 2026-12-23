package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.Droidspaces
import ai.antigem.data.local.droidspaces.GuestProcesses
import ai.antigem.data.local.droidspaces.GuestServices
import ai.antigem.data.local.droidspaces.GuestWork
import ai.antigem.data.local.droidspaces.GuestWorkTracker
import ai.antigem.data.local.droidspaces.ProjectsShare
import ai.antigem.data.local.droidspaces.forGuest
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun GuestStopDialog(
    client: Droidspaces, guest: Droidspaces.Container, restart: Boolean, connected: Boolean,
    details: Droidspaces.Details?, share: ProjectsShare?, onDismiss: () -> Unit,
    onConfirm: (Set<GuestWork>, GuestProcesses) -> Unit
) {
    val t = L.droidspaces
    val label = if (restart) t.optRestart else t.stop
    val active by GuestWorkTracker.live.active.collectAsState()
    val work = active.forGuest(guest)
    val counts = work.groupingBy { it.kind }.eachCount()
    val agents = work.mapNotNull { it.agent?.binary }.distinct().sorted()
    val scan = rememberGuestScan(guest, client::processes)
    val snapshot = scan.snapshot
    val needsConfirmation = work.isNotEmpty() || snapshot?.needsConfirmation == true
    var showProcesses by remember(guest) { mutableStateOf(false) }
    // A replacement run can have the same title, tab ID and counts as the previous one.
    var accepted by remember(guest, restart, connected, work, snapshot) { mutableStateOf(false) }
    var showServices by remember(guest) { mutableStateOf(false) }
    val services = remember(guest, details, share) {
        if (details?.container == guest && share != null && Droidspaces.setupAccount(details, share) != null)
            GuestServices(details, share) else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${guest.name} · PID ${guest.pid}", style = MaterialTheme.typography.titleSmall)
                Text("${t.optSessions} · ${counts[GuestWork.Kind.TERMINAL] ?: 0}")
                if (agents.isNotEmpty()) Text("${t.stopAgents} · ${agents.joinToString()}")
                counts[GuestWork.Kind.RUN]?.let { Text("${t.stopRuns} · $it") }
                counts[GuestWork.Kind.SERVICE]?.let { Text("${t.stopActions} · $it") }
                counts[GuestWork.Kind.PASSWORD]?.let { Text("${t.sudoSetup} · $it") }
                counts[GuestWork.Kind.INSTALL]?.let {
                    Text("${t.stopInstall} · $it")
                    Text(t.stopInstallHint, color = MaterialTheme.colorScheme.error)
                }
                when {
                    scan.failed -> {
                        Text(t.stopProcessFailed, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = scan::refresh) { Text(t.refresh) }
                    }
                    snapshot == null -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(t.stopProcessScan)
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { showProcesses = true }, modifier = Modifier.weight(1f),
                                enabled = snapshot.entries.isNotEmpty()) {
                                Text(if (snapshot.complete) "${t.optProcesses} · ${snapshot.entries.size}"
                                    else t.optProcesses)
                            }
                            TextButton(onClick = scan::refresh) { Text(t.refresh) }
                        }
                        if (!snapshot.complete) Text(t.stopProcessPartial, color = MaterialTheme.colorScheme.error)
                        else Text(t.stopProcessHint, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (services != null) OutlinedButton(onClick = { showServices = true }) { Text(t.stopServices) }
                if (connected) Text(t.optDisconnect, color = MaterialTheme.colorScheme.error)
                else {
                    Text(t.stopHint)
                    if (snapshot != null && needsConfirmation) Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(accepted, role = Role.Checkbox) { accepted = it },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = accepted, onCheckedChange = null)
                        Text(if (snapshot.needsConfirmation) t.stopConfirmAll else t.stopCheck,
                            Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.common.cancel) } },
        confirmButton = {
            Button(enabled = !connected && snapshot != null && (!needsConfirmation || accepted),
                onClick = { if (snapshot != null) onConfirm(work, snapshot) }) {
                Text(label)
            }
        }
    )
    if (showProcesses) GuestProcessDialog(guest, scan) { showProcesses = false }
    if (showServices && services != null) RunningServices(services) { showServices = false }
}

/** Snapshot on request. Leave the stop dialog usable even if systemd is unresponsive. */
@Composable
private fun RunningServices(services: GuestServices, close: () -> Unit) {
    val t = L.droidspaces
    var names by remember(services) { mutableStateOf<List<String>?>(null) }
    var failed by remember(services) { mutableStateOf(false) }
    LaunchedEffect(services) {
        try {
            names = services.list().filter { it.running }.map { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    AlertDialog(onDismissRequest = close,
        title = { Text(t.stopServiceList) },
        text = {
            val units = names
            Column {
                Text("${services.guest.name} · PID ${services.guest.pid}", style = MaterialTheme.typography.titleSmall)
                when {
                    failed -> Text(t.svcUnavailable)
                    units == null -> Text(t.svcLoad)
                    units.isEmpty() -> Text(t.svcEmpty)
                    else -> LazyColumn { items(units) { Text(it, Modifier.padding(vertical = 4.dp)) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(L.common.close) } })
}
