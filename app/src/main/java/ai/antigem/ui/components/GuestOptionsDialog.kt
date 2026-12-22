package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun GuestOptionsDialog(
    guest: Droidspaces.Container, details: Droidspaces.Details?, share: ProjectsShare?, onClose: () -> Unit
) {
    val context = LocalContext.current
    val controller = remember(context, guest, share) { GuestController(context, guest, share) }
    var exporting by remember(guest) { mutableStateOf<GuestOptions?>(null) }
    exporting?.let { state ->
        GuestExportDialog(guest, share, state) { exporting = null }
    }
    val services = remember(guest, details, share) {
        if (details != null && details.container == guest && share != null &&
            Droidspaces.setupAccount(details, share) != null) GuestServices(details, share) else null
    }
    GuestOptionsPanel(guest, share?.source, { controller.inspect() }, { opts ->
        if (details == null) null else Droidspaces().vitals(details, share, opts)
    }, controller::apply, onClose, onExport = { exporting = it }, services = if (services == null) null else { close ->
        GuestServicesDialog(services, close)
    })
}

private enum class Section { HOME, SYSTEM, RESOURCES, NAT, TYPE, FOLDERS, STORAGE, PROCESSES }

@Composable
internal fun GuestOptionsPanel(
    guest: Droidspaces.Container,
    projects: String?,
    inspect: suspend () -> GuestOptions,
    observe: suspend (GuestOptions) -> GuestVitals?,
    apply: suspend (GuestAction, GuestOptions, GuestSettings, String, Int?) -> Unit,
    onClose: () -> Unit,
    services: (@Composable (close: () -> Unit) -> Unit)? = null,
    onExport: ((GuestOptions) -> Unit)? = null
) {
    val t = L.droidspaces
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(Section.HOME) }
    var showServices by remember(guest) { mutableStateOf(false) }
    var state by remember { mutableStateOf<GuestOptions?>(null) }
    var live by remember { mutableStateOf<GuestVitals?>(null) }
    var pending by remember { mutableStateOf<GuestAction?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<GuestSettings?>(null) }
    val running = guest.pid != null

    fun update(action: GuestAction? = null, name: String = "", gib: Int? = null) {
        if (working != null) return
        val before = state
        val settings = draft
        pending = null
        success = null
        failure = null
        working = when (action) {
            GuestAction.BACKUP, GuestAction.RESTORE -> t.optWorking
            GuestAction.STORAGE -> t.storageWorking
            GuestAction.CONVERT -> t.optTypeBusy
            GuestAction.ROLLBACK -> t.optWorking
            else -> t.loading
        }
        scope.launch {
            try {
                if (action != null) {
                    apply(action, requireNotNull(before), requireNotNull(settings), name, gib)
                    success = when (action) {
                        GuestAction.SAVE -> t.optSaved
                        GuestAction.BACKUP -> t.optBackedUp
                        GuestAction.RESTORE -> t.optRestored
                        GuestAction.DISCARD -> t.optDiscarded
                        GuestAction.STORAGE -> t.storageChanged
                        GuestAction.CONVERT -> t.optTypeChanged
                        GuestAction.ROLLBACK -> t.optRolledBack
                        GuestAction.DROPCOPY -> t.optDropped
                    }
                }
                val current = inspect()
                state = current
                draft = current.settings
                live = try {
                    observe(current)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A rejected mapping can be corrected in place. A failed refresh
                // must never leave the old confirmation enabled.
                val reason = (e as? OptionFailure)?.reason
                if (action != GuestAction.SAVE || reason !in listOf("address", "port")) {
                    state = null
                    live = null
                    draft = null
                }
                failure = when (reason) {
                    "address" -> t.optAddressTaken
                    "port" -> t.optPortTaken
                    "network" -> t.optNetworkUnknown
                    "gateway" -> t.gatewayInvalid
                    "gatewayPinned" -> t.gatewayPinned
                    "ipv6ports" -> t.port6Unavailable
                    "mount" -> t.mountFailure
                    "invalid" -> t.optInvalid
                    "changed" -> t.changed
                    "damaged" -> if (action == GuestAction.STORAGE || before?.storageCopy == true) t.storageVerify else t.optDamaged
                    "busy" -> t.optBusy
                    "space" -> if (action == GuestAction.STORAGE) t.storageFailed else t.optSpace
                    "unsupported" -> t.optUnsupported
                    "account" -> t.optConflict
                    else -> when ((e as? Droidspaces.Failure)?.problem) {
                        Droidspaces.Problem.WORKSPACE -> t.workspaceFailed
                        Droidspaces.Problem.CHANGED -> t.changed
                        Droidspaces.Problem.TIMEOUT -> t.timeout
                        Droidspaces.Problem.DENIED -> t.denied
                        else -> t.optFailed
                    }
                }
            } finally {
                working = null
            }
        }
    }

    fun navigate(next: Section) {
        draft = state?.settings
        success = null
        failure = null
        section = next
    }

    fun back() {
        if (working != null) return
        if (section == Section.HOME) onClose() else navigate(Section.HOME)
    }

    LaunchedEffect(guest) { update() }
    if (showServices && running && services != null) {
        services { showServices = false; update() }
        return
    }
    val current = state
    val edit = draft
    val action = pending
    if (action != null && current != null && edit != null) {
        ConfirmOptions(guest, current, edit, action, { pending = null }) { name, gib -> update(action, name, gib) }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val limit = LocalConfiguration.current.screenHeightDp.dp * .87f
        Surface(Modifier.widthIn(max = 540.dp).fillMaxWidth(.94f).heightIn(max = limit), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back, enabled = working == null) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, L.common.back)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(when (section) {
                            Section.HOME -> t.containerOptions
                            Section.SYSTEM -> t.optSystem
                            Section.RESOURCES -> t.setupResources
                            Section.NAT -> if (guest.router) t.routerWan else t.optNatTitle
                            Section.TYPE -> t.optType
                            Section.FOLDERS -> t.optFolders
                            Section.STORAGE -> t.storageTitle
                            Section.PROCESSES -> t.optProcesses
                        }, style = MaterialTheme.typography.titleLarge)
                        Text("${guest.name} · ${if (running) t.running else t.stopped}",
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { update() }, enabled = working == null && (current == null || current.settings == edit)) {
                        Icon(Icons.Outlined.Refresh, L.common.refresh)
                    }
                }
                HorizontalDivider()
                success?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val task = working
                if (task != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(task)
                } else if (current != null && edit != null) {
                    val editable = !running && (section in listOf(Section.SYSTEM, Section.RESOURCES, Section.FOLDERS) ||
                        section == Section.NAT && current.canNetwork && edit.network == "nat")
                    key(section) {
                        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            when (section) {
                                Section.HOME -> OptionsOverview(guest, current, live, ::navigate,
                                    if (running && services != null) ({ showServices = true }) else null)
                                Section.SYSTEM -> SystemOptions(current, edit, running) { draft = it }
                                Section.RESOURCES -> {
                                    Text(if (running) t.optOffline else t.optNext, color = MaterialTheme.colorScheme.primary)
                                    ResourceFields(current, edit, running, live) {
                                        failure = null
                                        success = null
                                        draft = it
                                    }
                                }
                                Section.NAT -> NatOptions(current, edit, running) {
                                    failure = null
                                    success = null
                                    draft = it
                                }
                                Section.TYPE -> TypeOptions(current, running) { pending = it }
                                Section.FOLDERS -> FolderOptions(current, edit, running, projects,
                                    "/home/${guest.managed?.id}/projects", live) { draft = it }
                                Section.STORAGE -> {
                                    StorageOptions(current, running) { pending = it }
                                    HorizontalDivider()
                                    ImageOptions(current, running) { pending = it }
                                    if (onExport != null) {
                                        HorizontalDivider()
                                        Text(t.archiveSource, style = MaterialTheme.typography.titleMedium)
                                        Text(t.archiveHint, style = MaterialTheme.typography.bodySmall)
                                        OutlinedButton(onClick = { onExport(current) }, enabled = !running && working == null,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                            Icon(Icons.Outlined.FileUpload, null)
                                            Text(t.archiveExport, Modifier.padding(start = 8.dp))
                                        }
                                    }
                                }
                                Section.PROCESSES -> {
                                    Text(t.optProcessesHint, style = MaterialTheme.typography.bodySmall)
                                    val procs = live?.processes.orEmpty()
                                    if (procs.isEmpty()) Text(t.optNoVitals)
                                    else for (proc in procs) Metric(proc.substringAfter(' ').trim(), proc.substringBefore(' '))
                                }
                            }
                        }
                    }
                    if (editable) {
                        Button(onClick = { pending = GuestAction.SAVE }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            enabled = edit != current.settings && edit.valid(current)) { Text(L.common.save) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionsOverview(guest: Droidspaces.Container, state: GuestOptions, live: GuestVitals?,
                            navigate: (Section) -> Unit, openServices: (() -> Unit)?) {
    val t = L.droidspaces
    val settings = state.settings
    val running = guest.pid != null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${guest.system?.label} · ${if (guest.router) "procd" else "systemd"} · ${settings.networkLabel()}", style = MaterialTheme.typography.titleMedium)
            Text(if (state.isolated) t.unprivileged else t.privilegedType, style = MaterialTheme.typography.bodySmall)
            if (!running && state.image > 0) {
                HorizontalDivider()
                Metric(t.optUsage, storage(state.allocated))
                Metric(t.optCapacity, storage(state.image))
            }
            if (running) {
                HorizontalDivider()
                if (live == null) Text(t.optNoVitals) else {
                    Metric("PID ${guest.pid}", live.initState ?: "—")
                    Metric(t.optSince, live.uptime)
                    if (state.router) {
                        RouterLink("WAN · eth0", live.wan)
                        RouterLink("LAN · eth1", live.lan)
                    } else {
                        Metric(t.optAddress, live.ip)
                        if (settings.network == "gateway") Metric(t.gatewayTitle, live.gatewayIp.orEmpty())
                    }
                    live.ramKb?.let { Metric("RAM", storage(it * 1024)) }
                    live.limitKb?.let { Metric(t.optLimit, if (it == 0L) t.optUnlimited else storage(it * 1024)) }
                    live.cpuPermill?.let { Metric("CPU", "%.1f %%".format(it / 10.0)) }
                    live.freeKb?.let { Metric(t.optLinuxFree, storage(it * 1024)) }
                }
            }
        }
    }
    if (state.router) {
        Text(t.routerTopology)
        Text("${t.routerClients} · " + state.clients.joinToString().ifEmpty { "0" },
            style = MaterialTheme.typography.titleSmall)
    }
    if (openServices != null) MenuRow(Icons.Outlined.Settings, t.svcTitle, t.svcHint, openServices)
    MenuRow(Icons.Outlined.Tune, t.optSystem, "${settings.hostname} · ${settings.networkLabel()}") { navigate(Section.SYSTEM) }
    MenuRow(Icons.Outlined.Memory, t.setupResources,
        if (state.resources.custom) t.resCustom else settings.resourceSummary()) { navigate(Section.RESOURCES) }
    if (settings.network == "nat") MenuRow(Icons.Outlined.SwapHoriz, if (state.router) t.routerWan else t.optNatTitle, when {
        !state.canNetwork -> t.optNetLocked
        else -> settings.natSummary(state.router)
    }) { navigate(Section.NAT) }
    if (!state.router) MenuRow(Icons.Outlined.Security, t.optType, when (if (state.storageCopy) "" else state.typeCopy) {
        "previous" -> t.optPrevious
        "partial" -> t.optPartial
        else -> state.typeLabel()
    }) { navigate(Section.TYPE) }
    if (!state.router) MenuRow(Icons.Outlined.Folder, t.optFolders, (listOf("~/projects") +
        settings.shares.map { GuestSettings.mount(it) } + settings.mounts.map { it.target }).joinToString(" · ")) { navigate(Section.FOLDERS) }
    MenuRow(Icons.Outlined.Backup, t.storageTitle, when {
        state.storageCopy -> if (state.typeCopy == "previous") t.optPrevious else t.optPartial
        state.image == 0L -> t.directory
        else -> "ext4 · ${storage(state.image)}"
    }) { navigate(Section.STORAGE) }
    if (running && !state.router) MenuRow(Icons.Outlined.Memory, t.optProcesses, "PID · systemd") { navigate(Section.PROCESSES) }
    Text(if (state.router) t.routerIsolation else t.packagePath, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, hint: String, click: () -> Unit) {
    OutlinedCard(onClick = click, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Text(hint, style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Outlined.ChevronRight, null)
        }
    }
}

@Composable
private fun RouterLink(label: String, link: GuestVitals.Link?) {
    Column(Modifier.fillMaxWidth()) {
        Metric(label, link?.ipv4.orEmpty())
        link?.ipv6?.let {
            Text("IPv6 · $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.labelLarge)
    }
}

internal fun storage(bytes: Long): String = if (bytes >= 1L shl 30) "%.2f GiB".format(bytes / 1073741824.0)
    else "%.1f MiB".format(bytes / 1048576.0)

private fun GuestOptions.typeLabel() = if (isolated) L.droidspaces.unprivileged else L.droidspaces.privilegedType
private fun GuestOptions.convertLabel() = if (isolated) L.droidspaces.optToShared else L.droidspaces.optToPrivate
private fun GuestOptions.dropLabel() = if (typeCopy == "previous") L.droidspaces.optDropPrevious else L.droidspaces.optDropPartial
internal fun GuestSettings.networkLabel() = when (network) {
    "gateway" -> "${L.droidspaces.gatewayTitle} · $gateway"
    "none" -> L.droidspaces.optNetNone
    else -> "NAT"
}

@Composable
private fun TypeOptions(state: GuestOptions, running: Boolean, choose: (GuestAction) -> Unit) {
    val t = L.droidspaces
    val width = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Text(state.typeLabel(), style = MaterialTheme.typography.titleMedium)
    Text(t.optTypePrivate)
    Text(t.optTypeShared, color = MaterialTheme.colorScheme.error)
    Text(t.optTypeAccount, style = MaterialTheme.typography.bodyMedium)
    if (running) Text(t.optOffline, color = MaterialTheme.colorScheme.primary)
    HorizontalDivider()
    if (state.typeCopy.isNotEmpty()) {
        if (state.storageCopy) Text(t.storageSlot) else RecoveryOptions(state, running, choose)
        return
    }
    if (state.image <= 0L || !state.canConvert) {
        Text(t.optTypeBlocked)
        return
    }
    Text(t.optTypeHint)
    Text(t.optTypeSave, style = MaterialTheme.typography.bodyMedium)
    Metric(t.optUsage, storage(state.allocated))
    Metric(t.optFree, storage(state.free))
    if (!state.enoughForCopy) Text(t.optSpace, color = MaterialTheme.colorScheme.error)
    if (!running) Button(onClick = { choose(GuestAction.CONVERT) }, modifier = width,
        enabled = state.enoughForCopy) { Text(state.convertLabel()) }
}

@Composable
private fun NetworkOptions(state: GuestOptions, edit: GuestSettings, running: Boolean, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    val enabled = state.canNetwork && !running
    Text(t.optNetMode, style = MaterialTheme.typography.titleMedium)
    val modes = if (state.router) listOf("nat" to t.routerWan)
        else listOf("nat" to t.optNetNat, "gateway" to t.gatewayTitle, "none" to t.optNetNone)
    for ((mode, title) in modes) {
        val selected = edit.network == mode
        val selectable = enabled && (mode == "nat" || edit.forwards.isEmpty() && edit.upstreams.isEmpty() &&
            state.settings.forwards.isEmpty() && state.settings.upstreams.isEmpty()) &&
            (mode != "gateway" || state.hasBridge && state.routers.isNotEmpty())
        OutlinedCard(modifier = Modifier.fillMaxWidth(), enabled = selectable, onClick = {
            if (!selected) change(edit.withNetwork(mode, state))
        }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = selected, onClick = null, enabled = selectable)
                Text(title)
            }
        }
    }
    if (edit.network == "gateway") {
        Text(t.gatewayOrder, color = MaterialTheme.colorScheme.primary)
        if (edit.gateway.isNotEmpty() && edit.gateway !in state.routers)
            Text("${edit.gateway} · ${t.gatewayInvalid}", color = MaterialTheme.colorScheme.error)
        for (router in state.routers) {
            val selected = edit.gateway == router
            OutlinedCard(onClick = { change(edit.copy(gateway = router)) }, enabled = enabled,
                modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected = selected, onClick = null, enabled = enabled)
                    Text(router, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    } else if (!state.router && (!state.hasBridge || state.routers.isEmpty())) {
        Text(if (!state.hasBridge) t.gatewayBridge else t.gatewayInstall, style = MaterialTheme.typography.bodySmall)
    }
    if (!state.canNetwork) Text(t.optNetLocked)
    if (!running && edit.forwards.isNotEmpty()) Text(t.optNatRemoveFirst)
    if (!running && edit.upstreams.isNotEmpty()) Text(t.uplinkClearFirst)
    Text(when {
        state.router -> t.routerTopology
        edit.network == "gateway" -> t.gatewayHint
        edit.network == "none" -> t.optNetNoneHint
        else -> t.optNetNatHint
    }, style = MaterialTheme.typography.bodyMedium)
    val ipv6 = edit.network == "none" || state.hasIpv6
    val changeIPv6 = enabled && ipv6 && (!edit.hasIPv6Forwards || edit.disableIpv6)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
        .toggleable(value = !edit.disableIpv6, enabled = changeIPv6, role = Role.Switch,
            onValueChange = { change(edit.copy(disableIpv6 = !it)) }),
        verticalAlignment = Alignment.CenterVertically) {
        Text(t.optIpv6, Modifier.weight(1f))
        Switch(checked = !edit.disableIpv6 && ipv6, onCheckedChange = null, enabled = changeIPv6)
    }
    if (!ipv6) Text(t.optNoIpv6)
    if (!running && edit.hasIPv6Forwards && !edit.disableIpv6) Text(t.port6RemoveFirst)
}

@Composable
private fun SystemOptions(state: GuestOptions, edit: GuestSettings, running: Boolean, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    Text(if (running) t.optOffline else t.optNext, color = MaterialTheme.colorScheme.primary)
    OutlinedTextField(edit.hostname, { change(edit.copy(hostname = it)) },
        readOnly = running, modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(t.optHostname) }, isError = !GuestSettings.host.matches(edit.hostname),
        supportingText = { Text(t.optHostHint) })
    NetworkFields(state, edit, running, change)
}

@Composable
internal fun NetworkFields(state: GuestOptions, edit: GuestSettings, running: Boolean, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    NetworkOptions(state, edit, running, change)
    if (edit.network == "nat") OutlinedTextField(edit.dns, { change(edit.copy(dns = it.split(',').joinToString(",") { part -> part.trim() })) },
        readOnly = running, modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(t.optDns) }, placeholder = { Text(t.optDefault) },
        isError = !GuestSettings.validDns(edit.dns), supportingText = { Text(t.optDnsHint) })
}

@Composable
internal fun FolderOptions(
    state: GuestOptions, edit: GuestSettings, running: Boolean, projects: String?,
    target: String, live: GuestVitals?, installing: Boolean = false, change: (GuestSettings) -> Unit
) {
    val t = L.droidspaces
    if (!installing) Text(if (running) t.optOffline else t.optNext, color = MaterialTheme.colorScheme.primary)
    Text(target, style = MaterialTheme.typography.titleMedium)
    projects?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Text(t.optProjectHint)
    if (running) Access(live, target)
    HorizontalDivider()
    Text("Android · ${t.optReadOnly}", style = MaterialTheme.typography.titleMedium)
    Text(t.optAndroidHint, style = MaterialTheme.typography.bodySmall)
    if (edit.shares.isEmpty() && edit.mounts.isEmpty()) Text(t.optNoFolders)
    for (folder in GuestSettings.folders) {
        val checked = folder in edit.shares
        val path = GuestSettings.mount(folder)
        val available = folder in state.available
        val overlaps = edit.mounts.any { it.conflictsWith(folder) }
        if (!checked && (!available || running)) continue
        if (running) {
            Text(path, style = MaterialTheme.typography.titleSmall)
            Access(live, path)
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .toggleable(checked, enabled = !overlaps, role = Role.Checkbox) { change(edit.withFolder(folder, it)) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Checkbox(checked, onCheckedChange = null, enabled = !overlaps)
                Column(Modifier.weight(1f)) {
                    Text(path)
                    Text(if (folder == "sdcard") "/storage/emulated/0" else "/storage/emulated/0/$folder",
                        style = MaterialTheme.typography.bodySmall)
                    if (overlaps) Text(t.mountPresetConflict, style = MaterialTheme.typography.bodySmall)
                    if (!available) Text(t.optUnavailable, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (!running || edit.mounts.isNotEmpty()) CustomMounts(state, edit, running, live, change)
}

@Composable
internal fun Access(live: GuestVitals?, path: String) {
    val t = L.droidspaces
    val value = when (live?.access?.get(path)) {
        "rw" -> t.optReadWrite
        "ro" -> t.optReadOnly
        "absent" -> t.optMissing
        "denied" -> t.optNoRead
        else -> null
    }
    if (value == null) Text(t.optNoVitals) else Metric(t.optAccess, value)
}

@Composable
private fun RecoveryOptions(state: GuestOptions, running: Boolean, choose: (GuestAction) -> Unit) {
    val t = L.droidspaces
    val width = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val undo = state.typeCopy == "previous"
    Text(if (undo) t.optPrevious else t.optPartial, style = MaterialTheme.typography.titleMedium)
    if (state.copyDirectory) Text(t.directory) else Metric(t.optUsage, storage(state.copySize))
    if (state.copyBackup) Text(t.optCopyBackup)
    Text(if (undo) t.optRollbackHint else t.optPartialHint)
    if (running) return
    if (undo) OutlinedButton(onClick = { choose(GuestAction.ROLLBACK) }, modifier = width) { Text(t.optRollback) }
    TextButton(onClick = { choose(GuestAction.DROPCOPY) }, modifier = width) {
        Text(state.dropLabel(), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun StorageOptions(state: GuestOptions, running: Boolean, choose: (GuestAction) -> Unit) {
    val t = L.droidspaces
    Metric(t.optFree, storage(state.free))
    if (state.image > 0L) {
        Metric(t.optUsage, storage(state.allocated))
        Metric(t.optCapacity, storage(state.image))
        LinearProgressIndicator(progress = { (state.allocated.toFloat() / state.image).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth())
    } else Text(t.directory, style = MaterialTheme.typography.titleMedium)
    if (running) Text(t.optOffline, color = MaterialTheme.colorScheme.primary)
    when {
        state.storageCopy -> RecoveryOptions(state, running, choose)
        state.typeCopy.isNotEmpty() -> Text(t.storageTypeSlot)
        !state.canStore -> Text(t.storageBlocked)
        state.free < (512L shl 20) -> Text(t.optSpace, color = MaterialTheme.colorScheme.error)
        !running -> {
            Text(t.storageHint, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { choose(GuestAction.STORAGE) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(Icons.Outlined.Storage, null)
                Text(t.storageChange, Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun ImageOptions(state: GuestOptions, running: Boolean, choose: (GuestAction) -> Unit) {
    val t = L.droidspaces
    Text(t.optBackup, style = MaterialTheme.typography.titleMedium)
    if (state.image <= 0L) {
        Text(t.optNoImage)
        return
    }
    val exists = state.saved > 0L
    if (exists) {
        Text(t.optLast, style = MaterialTheme.typography.titleMedium)
        Text(DateFormat.getDateTimeInstance().format(Date(state.saved * 1000)))
        Metric(t.optUsage, storage(state.backup))
    } else Text(t.optNoBackup, style = MaterialTheme.typography.titleMedium)
    Text(t.optBackupHint)
    if (running) return
    val width = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Button(modifier = width, onClick = { choose(GuestAction.BACKUP) }) { Text(if (exists) t.optReplace else t.optCreate) }
    if (exists) {
        OutlinedButton(modifier = width, onClick = { choose(GuestAction.RESTORE) }) { Text(t.optRestore) }
        TextButton(modifier = width, onClick = { choose(GuestAction.DISCARD) }) {
            Text(t.optDiscard, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ConfirmOptions(
    guest: Droidspaces.Container, state: GuestOptions, edit: GuestSettings, action: GuestAction,
    dismiss: () -> Unit, confirm: (String, Int?) -> Unit
) {
    val t = L.droidspaces
    val label = when (action) {
        GuestAction.BACKUP -> if (state.saved > 0L) t.optReplace else t.optCreate
        GuestAction.RESTORE -> t.optRestore
        GuestAction.DISCARD -> t.optDiscard
        GuestAction.SAVE -> L.common.save
        GuestAction.STORAGE -> t.storageApply
        GuestAction.CONVERT -> state.convertLabel()
        GuestAction.ROLLBACK -> t.optRollback
        GuestAction.DROPCOPY -> state.dropLabel()
    }
    var name by remember(guest, action) { mutableStateOf("") }
    var directory by remember(guest, action) { mutableStateOf(false) }
    var capacity by remember(guest, action) {
        mutableStateOf(if (state.image > 0L) (state.image shr 30).toString() else if (state.router) "4" else "64")
    }
    val gib = if (action != GuestAction.STORAGE) null else if (directory) 0 else capacity.toIntOrNull()?.takeIf { it in 4..512 }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (action == GuestAction.STORAGE) t.storageChange else label) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(guest.name, style = MaterialTheme.typography.titleMedium)
            when (action) {
                GuestAction.SAVE -> {
                    Text(t.optApplyHint)
                    if (edit.network != state.settings.network || edit.gateway != state.settings.gateway) {
                        Text("${t.optNetMode} · ${edit.networkLabel()}")
                        Text(when (edit.network) {
                            "gateway" -> t.gatewayOrder
                            "none" -> t.optNetNoneHint
                            else -> t.optNetNatHint
                        })
                    }
                    if (edit.disableIpv6 != state.settings.disableIpv6)
                        Text("IPv6 · " + if (edit.disableIpv6) t.svcDisabled else t.svcEnabled)
                    if (edit.natIp != state.settings.natIp)
                        Text("${t.optNatIp} · ${edit.natIp.ifBlank { t.optNatAuto }}")
                    if (edit.upstreams != state.settings.upstreams) {
                        UplinkReview(edit.upstreams)
                    }
                    if (edit.forwards != state.settings.forwards) {
                        Text(t.optPortDirection)
                        for (rule in (state.settings.forwards - edit.forwards).portBlocks()) Text("−  ${rule.label}")
                        for (rule in (edit.forwards - state.settings.forwards).portBlocks()) Text("+  ${rule.label}")
                        val added = edit.forwards - state.settings.forwards
                        if (added.isNotEmpty()) PortWarning(added)
                    }
                    if (edit.hostname != state.settings.hostname) Text("${t.optHostname} · ${edit.hostname}")
                    if (edit.dns != state.settings.dns) Text("DNS · ${edit.dns.ifBlank { t.optDefault }}")
                    ResourceReview(edit, state.settings)
                    for (id in state.settings.shares - edit.shares.toSet()) Text("−  ${GuestSettings.mount(id)}")
                    for (id in edit.shares - state.settings.shares.toSet()) Text("+  ${GuestSettings.mount(id)}")
                    for (m in state.settings.mounts - edit.mounts.toSet()) MountDescription(m, "−  ")
                    val added = edit.mounts - state.settings.mounts.toSet()
                    for (m in added) MountDescription(m, "+  ")
                    if (added.any { !it.readOnly }) {
                        Text(t.mountWriteHint, color = MaterialTheme.colorScheme.error)
                        Text(t.mountConfirm)
                    }
                }
                GuestAction.STORAGE -> {
                    Metric(t.diskSize, if (state.image > 0) "ext4 · ${storage(state.image)}" else t.directory)
                    Metric(t.optFree, storage(state.free))
                    if (state.image > 0L) Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .toggleable(directory, role = Role.Switch) { directory = it },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(t.directory, Modifier.weight(1f))
                        Switch(directory, onCheckedChange = null)
                    }
                    if (directory) {
                        Text(t.setupDirectory)
                        if (state.isolated) Text(t.storagePrivate)
                    } else {
                        OutlinedTextField(capacity, { value ->
                            if (value.length <= 3 && value.all { it in '0'..'9' }) capacity = value
                        }, label = { Text(t.setupSize) }, prefix = { Text("ext4") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            isError = gib == null, supportingText = { Text(t.setupRange) })
                        if (gib != null && (gib.toLong() shl 30) <= state.image) Text(t.storageLimit)
                    }
                    Text(t.storageKeep, style = MaterialTheme.typography.bodyMedium)
                }
                GuestAction.BACKUP -> Text(if (state.saved > 0L) t.optOverwrite else t.optBackupHint)
                GuestAction.RESTORE -> Text(t.optRestoreHint)
                GuestAction.DISCARD -> Text(t.optDeleteHint)
                GuestAction.CONVERT -> {
                    if (state.isolated) Text(t.optTypeShared, color = MaterialTheme.colorScheme.error)
                    else Text(t.optTypePrivate)
                    Text(t.optTypeAccount)
                    Text(t.optTypeSave)
                    if (state.settings.mounts.any { it.owner != null }) Text(t.mountTypeHint)
                    for (m in state.settings.mounts.filterNot { it.readOnly }) MountDescription(m)
                }
                GuestAction.ROLLBACK -> {
                    if (state.isolated && !state.storageCopy) Text(t.optTypeShared, color = MaterialTheme.colorScheme.error)
                    Text(t.optRollbackHint)
                    if (state.previousMounts.isNotEmpty()) {
                        Text(t.mountWriteHint, color = MaterialTheme.colorScheme.error)
                        for (m in state.previousMounts) MountDescription(m)
                    }
                    if (state.previousUpstreams.isNotEmpty() || state.settings.upstreams.isNotEmpty())
                        UplinkReview(state.previousUpstreams)
                    if (state.previousForwards.isNotEmpty()) {
                        Text(t.optPortDirection)
                        for (rule in state.previousForwards.portBlocks()) Text(rule.label)
                        PortWarning(state.previousForwards)
                    }
                }
                GuestAction.DROPCOPY -> {
                    if (state.copyBackup) Text(t.optCopyBackup)
                    Text(t.optDropHint, color = MaterialTheme.colorScheme.error)
                }
            }
            if (state.needsName(action, edit)) OutlinedTextField(name, { name = it.take(64) }, singleLine = true,
                label = { Text(t.optConfirmName) })
        }
    }, confirmButton = {
        Button(onClick = { confirm(name, gib) }, enabled = state.allows(action, name, guest, edit, gib)) { Text(label) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(L.common.cancel) } })
}
