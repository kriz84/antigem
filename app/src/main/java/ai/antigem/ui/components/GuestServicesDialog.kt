package ai.antigem.ui.components

import ai.antigem.data.local.LocalPtySession
import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun GuestServicesDialog(services: GuestServices, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val guest = services.guest
    val target = "${services.user.name}@${guest.name} · PID ${guest.pid}"
    GuestServicePanel(target, services::list, services::inspect, { info, action, lines ->
        if (Engine(context).status().projects != services.share)
            throw Droidspaces.Failure(Droidspaces.Problem.WORKSPACE)
        val args = services.prepare(info, action, lines)
        // Keep this one-shot PTY out of the user's tabs, terminal search and agent tools.
        LocalPtySession(
            id = "ds-service-${UUID.randomUUID()}", initialTitle = info.unit.name, context = context,
            guestWork = GuestWork(guest, GuestWork.Kind.SERVICE),
            rawShellArgs = args, preparedForChroot = true, showExitNotice = false
        )
    }, onClose)
}

@Composable
internal fun GuestServicePanel(
    target: String,
    inventory: suspend () -> List<ServiceUnit>,
    inspect: suspend (ServiceUnit) -> ServiceInfo,
    launchTerminal: suspend (ServiceInfo, ServiceAction, Int) -> LocalPtySession?,
    onClose: () -> Unit
) {
    val t = L.droidspaces
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var units by remember { mutableStateOf(emptyList<ServiceUnit>()) }
    var selected by remember { mutableStateOf<ServiceUnit?>(null) }
    var detail by remember { mutableStateOf<ServiceInfo?>(null) }
    var filter by remember { mutableStateOf(ServiceFilter.ALL) }
    var search by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<ServiceAction?>(null) }
    var terminal by remember { mutableStateOf<Pair<String, LocalPtySession>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun perform(label: String, work: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        error = null
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                detail = null
                error = when ((e as? Droidspaces.Failure)?.problem) {
                    Droidspaces.Problem.CHANGED -> t.svcChanged
                    Droidspaces.Problem.DENIED -> t.denied
                    Droidspaces.Problem.TIMEOUT -> t.timeout
                    Droidspaces.Problem.WORKSPACE -> t.workspaceFailed
                    else -> t.svcUnavailable
                }
            } finally {
                busy = null
            }
        }
    }

    suspend fun reload() {
        val name = selected?.name
        val rows = inventory()
        units = rows
        selected = rows.find { it.name == name }
        detail = selected?.let { inspect(it) }
        if (name != null && selected == null) error = t.svcChanged
    }

    fun refresh() = perform(t.svcLoad) { reload() }

    fun back() {
        if (busy != null) return
        if (selected == null) onClose() else {
            selected = null
            detail = null
            if (error != null) refresh()
        }
    }

    LaunchedEffect(target) { refresh() }
    LaunchedEffect(filter, search) { listState.scrollToItem(0) }

    terminal?.let { (title, session) ->
        SudoTerminal(session, serviceTitle = title) {
            terminal = null
            refresh()
        }
        return
    }

    val info = detail
    val action = pending
    if (action != null && info != null) {
        ConfirmService(target, info.unit.name, action, { pending = null }) { lines ->
            pending = null
            perform(t.svcCheck) {
                val session = launchTerminal(info, action, lines)
                if (session != null) terminal = "${action.label()} · ${info.unit.name}\n$target" to session
                else reload()
            }
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 580.dp).fillMaxWidth(.95f).fillMaxHeight(.88f),
            shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back, enabled = busy == null) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, L.common.back)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (selected == null) t.svcTitle else t.svcDetails, style = MaterialTheme.typography.titleLarge)
                        Text(target, style = MaterialTheme.typography.bodyMedium)
                    }
                    IconButton(onClick = ::refresh, enabled = busy == null) {
                        Icon(Icons.Outlined.Refresh, t.svcRefreshHint)
                    }
                }
                HorizontalDivider()
                when {
                    busy != null -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(busy.orEmpty())
                    }
                    error != null -> {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = ::refresh) { Text(L.common.retry) }
                    }
                    info != null -> ServiceProperties(info) { pending = it }
                    else -> {
                        val matching = remember(units, search) { units.filter { it.matches(ServiceFilter.ALL, search.trim()) } }
                        val rows = remember(matching, filter) { matching.filter { it.matches(filter) } }
                        OutlinedTextField(search, { search = it }, singleLine = true,
                            label = { Text(t.svcSearch) }, modifier = Modifier.fillMaxWidth(),
                            leadingIcon = { Icon(Icons.Outlined.Search, null) },
                            trailingIcon = {
                                if (search.isNotEmpty()) IconButton(onClick = { search = "" }) {
                                    Icon(Icons.Outlined.Close, L.common.clear)
                                }
                            })
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ServiceFilter.entries, key = { it.name }) { item ->
                                val count = remember(item, matching) { matching.count { it.matches(item) } }
                                FilterChip(selected = filter == item, onClick = { filter = item },
                                    label = { Text("${item.label()} · $count") })
                            }
                        }
                        if (rows.isEmpty()) Text(t.svcEmpty)
                        LazyColumn(Modifier.weight(1f), state = listState) {
                            items(rows, key = { it.name }) { row ->
                                ServiceRow(row) {
                                    selected = row
                                    perform(t.svcLoad) { detail = inspect(row) }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(unit: ServiceUnit, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 70.dp).clickable(onClick = select).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(unit.shortName, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            if (unit.description.isNotBlank()) Text(unit.description, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val policy = if (unit.enabled || unit.file == "disabled")
                "${L.droidspaces.svcBoot} · ${unit.fileLabel()}" else unit.fileLabel()
            Text(policy, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ServiceState(unit)
        Icon(Icons.Outlined.ChevronRight, null, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ServiceState(unit: ServiceUnit) {
    val colors = MaterialTheme.colorScheme
    val bg = when {
        unit.failed -> colors.errorContainer
        unit.running -> colors.primaryContainer
        else -> colors.surfaceVariant
    }
    Surface(shape = RoundedCornerShape(12.dp), color = bg) {
        Text(unit.runtimeLabel(), Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ServiceProperties(info: ServiceInfo, choose: (ServiceAction) -> Unit) {
    val t = L.droidspaces
    val unit = info.unit
    val props = info.properties
    val actions = ServiceAction.entries.filter(info::permits)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(unit.name, style = MaterialTheme.typography.titleMedium)
                if (unit.description.isNotBlank()) Text(unit.description, style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                Text("${t.svcState} · " + listOf(unit.active.ifEmpty { unit.runtimeLabel() }, unit.sub)
                    .filter(String::isNotBlank).joinToString(" / "))
                Text("${t.svcBoot} · ${unit.fileLabel()}")
                val pid = props["MainPID"]?.toLongOrNull()?.takeIf { it > 0 }
                val memory = props["MemoryCurrent"]?.toLongOrNull()?.takeIf { it >= 0 }
                if (pid != null || memory != null) Text(listOfNotNull(pid?.let { "PID $it" },
                    memory?.let { "RAM %.1f MiB".format(it / 1048576.0) }).joinToString(" · "))
            }
        }
        if (unit.template) Text(t.svcIsTemplate)
        else {
            val width = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            if (ServiceAction.JOURNAL in actions) {
                FilledTonalButton(onClick = { choose(ServiceAction.JOURNAL) }, modifier = width) {
                    Icon(Icons.Outlined.List, null)
                    Text(t.svcJournal, Modifier.padding(start = 8.dp))
                }
            }
            val run = actions.filter { it in listOf(ServiceAction.START, ServiceAction.STOP,
                ServiceAction.RESTART, ServiceAction.RELOAD, ServiceAction.RESET_FAILED) }
            for (pair in run.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (action in pair) OutlinedButton(onClick = { choose(action) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(action.label()) }
                }
            }
            for (action in actions.filter { it == ServiceAction.ENABLE || it == ServiceAction.DISABLE }) {
                OutlinedButton(onClick = { choose(action) }, modifier = width) { Text(action.label()) }
            }
            if (unit.static || unit.file == "enabled-runtime") Text(t.svcNoBoot, style = MaterialTheme.typography.bodySmall)
            for (action in actions.filter { it == ServiceAction.MASK || it == ServiceAction.UNMASK }) {
                TextButton(onClick = { choose(action) }, modifier = width) {
                    Text(action.label(), color = if (action == ServiceAction.MASK)
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
            HorizontalDivider()
            Text(t.svcOther, style = MaterialTheme.typography.titleMedium)
            for ((key, label) in listOf("Result" to t.svcResult, "ActiveEnterTimestamp" to t.svcSince,
                "Restart" to t.svcPolicy, "FragmentPath" to t.svcFile, "TriggeredBy" to t.svcTriggers,
                "Requires" to t.svcRequires, "Wants" to t.svcWants)) {
                val value = props[key]?.takeIf { it.isNotBlank() } ?: continue
                Column {
                    Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ConfirmService(
    target: String, name: String, action: ServiceAction, dismiss: () -> Unit, confirm: (Int) -> Unit
) {
    val t = L.droidspaces
    var lines by remember { mutableIntStateOf(100) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(action.label()) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(target)
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(action.explain())
            if (action == ServiceAction.JOURNAL) {
                Text(t.svcLines)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (limit in GuestServices.journalSizes)
                        FilterChip(lines == limit, { lines = limit }, label = { Text(limit.toString()) })
                }
            }
            Text(t.svcSudo, style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        Button(onClick = { confirm(lines) }) { Text(t.svcOpen) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(L.common.cancel) } })
}

private fun ServiceFilter.label() = with(L.droidspaces) {
    when (this@label) {
        ServiceFilter.ALL -> svcAll
        ServiceFilter.RUNNING -> running
        ServiceFilter.FAILED -> svcFailed
        ServiceFilter.ENABLED -> svcEnabled
        ServiceFilter.DISABLED -> svcDisabled
        ServiceFilter.STATIC -> svcStatic
        ServiceFilter.MASKED -> svcMasked
    }
}

private fun ServiceUnit.runtimeLabel() = when {
    template -> L.droidspaces.svcTemplate
    failed -> L.droidspaces.svcFailed
    running -> L.droidspaces.running
    active == "active" -> L.droidspaces.svcActive
    active.isEmpty() || active == "inactive" -> L.droidspaces.svcInactive
    else -> active
}

private fun ServiceUnit.fileLabel() = when {
    masked -> L.droidspaces.svcMasked
    file == "enabled-runtime" -> L.droidspaces.svcRuntime
    enabled -> L.droidspaces.svcEnabled
    file == "disabled" -> L.droidspaces.svcDisabled
    file == "static" -> L.droidspaces.svcStatic
    else -> file.ifEmpty { L.droidspaces.svcUnknown }
}

private fun ServiceAction.label() = with(L.droidspaces) {
    when (this@label) {
        ServiceAction.START -> L.common.start
        ServiceAction.STOP -> L.common.stop
        ServiceAction.RESTART -> L.common.restart
        ServiceAction.RELOAD -> svcReload
        ServiceAction.ENABLE -> svcEnable
        ServiceAction.DISABLE -> svcDisable
        ServiceAction.MASK -> svcMask
        ServiceAction.UNMASK -> svcUnmask
        ServiceAction.RESET_FAILED -> svcReset
        ServiceAction.JOURNAL -> svcJournal
    }
}

private fun ServiceAction.explain() = with(L.droidspaces) {
    when (this@explain) {
        ServiceAction.START -> svcStartHint
        ServiceAction.STOP -> svcStopHint
        ServiceAction.RESTART -> svcRestartHint
        ServiceAction.RELOAD -> svcReloadHint
        ServiceAction.ENABLE -> svcEnableHint
        ServiceAction.DISABLE -> svcDisableHint
        ServiceAction.MASK -> svcMaskHint
        ServiceAction.UNMASK -> svcUnmaskHint
        ServiceAction.RESET_FAILED -> svcResetHint
        ServiceAction.JOURNAL -> svcJournalHint
    }
}
