package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private enum class Step { IDENTITY, TYPE, CONFIG, DISK, REVIEW }

/** A single draft, scoped to one selected archive. No installer work until the final tap. */
@Composable
internal fun GuestSetupWizard(
    target: SetupTarget, image: RootfsImage, installed: Set<String>,
    onClose: () -> Unit, onInstall: (GuestSetup) -> Unit
) {
    val t = L.droidspaces
    val system = requireNotNull(image.system)
    var draft by remember(image, target) { mutableStateOf(target.initial(system, installed)) }
    var step by remember(image, target) { mutableStateOf(Step.IDENTITY) }
    var submitted by remember(image, target) { mutableStateOf(false) }
    val titles = listOf(t.setupIdentity, t.optType, t.setupConfigure, t.setupStorage, t.setupReview)
    val duplicate = installed.any { it.equals(draft.name, true) }
    val space = target.storage.free >= (2L shl 30) + image.bytes * 2
    val enabled = when (step) {
        Step.IDENTITY -> draft.validIdentity && !duplicate && (image.source in RootfsSource.defaults || draft.trusted)
        Step.TYPE -> draft.validType(target)
        Step.CONFIG -> draft.validConfig(target)
        Step.DISK -> draft.validStorage(target) && space
        Step.REVIEW -> !submitted && space && draft.ready(target, image, installed)
    }
    fun back() {
        if (step == Step.IDENTITY) onClose()
        else {
            if (step == Step.REVIEW) draft = draft.copy(confirmation = "")
            step = Step.entries[step.ordinal - 1]
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false
    )) {
        val focus = LocalFocusManager.current
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 680.dp).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back) {
                        if (step == Step.IDENTITY) Icon(Icons.Outlined.Close, L.common.close)
                        else Icon(Icons.AutoMirrored.Outlined.ArrowBack, L.common.back)
                    }
                    Text(titles[step.ordinal], Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text("${step.ordinal + 1} / ${Step.entries.size}", Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Step.entries.forEach { index ->
                        Surface(Modifier.weight(1f).height(4.dp), shape = RoundedCornerShape(4.dp),
                            color = if (index <= step) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant) {}
                    }
                }
                key(step) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when (step) {
                            Step.IDENTITY -> IdentityPage(image, draft, duplicate) { draft = it }
                            Step.TYPE -> if (system.router) {
                                SetupGroup(Icons.Outlined.Security, t.routerTitle) {
                                    Text(t.unprivileged, style = MaterialTheme.typography.titleMedium)
                                    Text(t.routerIsolation)
                                    Text(t.routerTopology)
                                    Text(t.routerServices)
                                }
                            } else TypePage(target, draft.privileged) { draft = draft.copy(privileged = it) }
                            Step.CONFIG -> ConfigPage(target, system, draft) { draft = draft.copy(settings = it) }
                            Step.DISK -> DiskPage(target, draft, space) { draft = it }
                            Step.REVIEW -> ReviewPage(image, target, draft) { draft = draft.copy(confirmation = it) }
                        }
                    }
                }
                HorizontalDivider()
                Button(
                    modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 54.dp),
                    enabled = enabled,
                    onClick = {
                        focus.clearFocus()
                        if (step != Step.REVIEW) step = Step.entries[step.ordinal + 1]
                        else if (!submitted && draft.ready(target, image, installed)) {
                            submitted = true
                            onInstall(draft)
                        }
                    }
                ) {
                    if (step == Step.REVIEW) Icon(Icons.Outlined.Download, null)
                    else Icon(Icons.AutoMirrored.Outlined.ArrowForward, null)
                    Text(if (step != Step.REVIEW) titles[step.ordinal + 1]
                        else if (draft.privileged) t.confirmPrivileged else t.setupInstall, Modifier.padding(start = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun SetupGroup(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
private fun IdentityPage(image: RootfsImage, draft: GuestSetup, duplicate: Boolean, change: (GuestSetup) -> Unit) {
    val t = L.droidspaces
    val custom = image.source !in RootfsSource.defaults
    var more by rememberSaveable { mutableStateOf(false) }
    SetupGroup(Icons.Outlined.Computer, requireNotNull(image.system).label) {
        OutlinedTextField(draft.name, { change(draft.copy(name = it)) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            isError = duplicate || !GuestSystem.validName(draft.name), label = { Text(t.containerName) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            leadingIcon = { Icon(Icons.Outlined.Storage, null) },
            supportingText = { Text(if (duplicate) t.duplicateName else t.nameHint) })
        val badHost = draft.settings.hostname.isNotEmpty() && !GuestSettings.host.matches(draft.settings.hostname)
        OutlinedTextField(draft.settings.hostname, { change(draft.copy(settings = draft.settings.copy(hostname = it))) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, isError = badHost,
            placeholder = { Text(draft.name) }, label = { Text(t.optHostname) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            leadingIcon = { Icon(Icons.Outlined.Computer, null) },
            supportingText = { Text(if (badHost) t.setupInvalidHost else t.setupHostname) })
    }
    SetupGroup(Icons.Outlined.Inventory2, t.setupArchive) {
        Text(image.name, style = MaterialTheme.typography.titleMedium)
        Text(image.summary(), style = MaterialTheme.typography.bodyMedium)
        if (!custom) TextButton(onClick = { more = !more }) {
            Text("URL · SHA-256")
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        if (more || custom) SelectionContainer {
            Text("${image.url}\n\n${image.sha256}", style = MaterialTheme.typography.bodySmall)
        }
        if (custom) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(draft.trusted, role = Role.Checkbox) { change(draft.copy(trusted = it)) },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(draft.trusted, onCheckedChange = null)
            Text(t.trustSource, Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun TypePage(target: SetupTarget, privileged: Boolean, choose: (Boolean) -> Unit) {
    val t = L.droidspaces
    Text(t.setupRights, style = MaterialTheme.typography.bodyMedium)
    SetupGroup(Icons.Outlined.Security, t.optType) {
        Column(Modifier.selectableGroup()) {
            for (elevated in listOf(false, true)) {
                if (elevated) HorizontalDivider()
                val available = if (elevated) target.canElevate else target.checks.ubuntuReady
                val selected = elevated == privileged && available
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .selectable(selected, available, Role.RadioButton) { choose(elevated) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    RadioButton(selected, onClick = null, enabled = available)
                    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        Text(if (elevated) t.privilegedType else t.unprivileged, style = MaterialTheme.typography.titleMedium,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(if (!available) { if (elevated) t.setupSharedBlocked else t.noMapping }
                            else if (elevated) t.privilegedOption else t.optTypePrivate,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    if (privileged || target.checks.ubuntuReady) {
        SetupGroup(Icons.Outlined.CheckCircle, t.setupBenefits) {
            Text(if (privileged) t.setupSharedBenefit else t.setupPrivateBenefit)
        }
        SetupGroup(Icons.Outlined.Info, t.setupLimits) {
            if (privileged) Text(t.optTypeShared, color = MaterialTheme.colorScheme.error)
            else Text(t.setupPrivateLimit)
            Text(t.optProjectHint, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ConfigPage(target: SetupTarget, system: GuestSystem, draft: GuestSetup, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    val limits = target.limits(!draft.privileged, system.router)
    val edit = draft.settings
    var nat by rememberSaveable { mutableStateOf(false) }
    var folders by rememberSaveable { mutableStateOf(false) }
    var resources by rememberSaveable { mutableStateOf(false) }
    SetupGroup(Icons.Outlined.Public, t.optSystem) {
        NetworkFields(limits, edit, false, change)
        if (edit.network == "nat") {
            val expand = nat || !GuestSettings.validNatIp(edit.natIp)
            val title = if (system.router) t.routerWan else t.optNatTitle
            ExpandRow(title, edit.natSummary(system.router), expand) {
                nat = !nat
            }
            if (expand) NatOptions(limits, edit, false, installing = true, change = change)
        }
    }
    if (!system.router) SetupGroup(Icons.Outlined.Folder, t.optFolders) {
        val expanded = folders || !edit.validMounts(limits)
        ExpandRow(t.setupProject, "/home/${system.id}/projects", expanded) { folders = !folders }
        if (expanded) FolderOptions(limits, edit, false, target.share?.source, "/home/${system.id}/projects",
            null, installing = true, change = change)
        else Text(edit.shareLabel(), style = MaterialTheme.typography.bodyMedium)
    }
    SetupGroup(Icons.Outlined.Memory, t.setupResources) {
        val expand = resources || !edit.limits.valid(limits, edit.memoryMiB) ||
            edit.memoryMiB != 0L && edit.memoryMiB !in 256L..65536L
        ExpandRow("RAM · CPU · Swap", edit.resourceSummary(), expand) { resources = !resources }
        if (expand) ResourceFields(limits, edit, change = change)
    }
    SetupGroup(Icons.Outlined.Security, t.setupSecurity) {
        Text(if (draft.privileged) t.privilegedType else t.unprivileged, style = MaterialTheme.typography.titleMedium)
        Text(t.setupOnDemand)
        HorizontalDivider()
        Text(t.setupMore, style = MaterialTheme.typography.titleSmall)
        Text(t.setupHostRestrictions, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ExpandRow(title: String, subtitle: String, expanded: Boolean, click: () -> Unit) {
    OutlinedCard(onClick = click, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
    }
}

@Composable
private fun DiskPage(target: SetupTarget, draft: GuestSetup, space: Boolean, change: (GuestSetup) -> Unit) {
    val t = L.droidspaces
    SetupGroup(Icons.Outlined.Storage, t.setupInternal) {
        ReviewField(t.setupLocation, draft.destination)
        ReviewField(t.setupFree, listOf(target.storage.filesystem, storage(target.storage.free))
            .filter { it.isNotBlank() }.joinToString(" · "))
        if (!space) Text(t.noSpace, color = MaterialTheme.colorScheme.error)
        Text(t.setupPrivatePath, style = MaterialTheme.typography.bodyMedium)
    }
    SetupGroup(Icons.Outlined.SdStorage, t.diskSize) {
        Text(t.diskHint, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(draft.sparse, enabled = target.checks.image, role = Role.Switch) {
                change(draft.copy(sparse = it))
            }, verticalAlignment = Alignment.CenterVertically) {
            Text(t.setupSparse, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(draft.sparse, onCheckedChange = null, enabled = target.checks.image)
        }
        if (!target.checks.image) Text(t.setupNoImage)
        if (draft.sparse) {
            OutlinedTextField(draft.sizeText, { value ->
                if (value.length <= 3 && value.all { it in '0'..'9' }) change(draft.copy(sizeText = value))
            }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                label = { Text(t.setupSize) }, isError = !draft.validStorage(target),
                supportingText = { Text(t.setupRange) })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val sizes = if (draft.router) listOf(4, 8, 16, 32, 64) else listOf(8, 16, 32, 64, 128)
                sizes.forEach { size ->
                    FilterChip(selected = size == draft.size, onClick = { change(draft.copy(sizeText = size.toString())) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp), label = { Text(size.toString()) })
                }
            }
        } else Text(t.setupDirectory)
    }
}

private fun GuestSettings.shareLabel(): String {
    val t = L.droidspaces
    val preset = if (shares.isEmpty()) "" else
        "${t.optReadOnly} · " + shares.joinToString(", ") { GuestSettings.mount(it) }
    val custom = if (mounts.isEmpty()) "" else "${t.mountTitle} · ${mounts.size}"
    return listOf(preset, custom).filter { it.isNotEmpty() }.joinToString("\n").ifBlank { t.optNoFolders }
}

@Composable
private fun ReviewField(name: String, value: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ReviewPage(image: RootfsImage, target: SetupTarget, draft: GuestSetup, confirm: (String) -> Unit) {
    val t = L.droidspaces
    val settings = draft.effective
    Text(t.setupNotice, style = MaterialTheme.typography.bodyMedium)
    SetupGroup(Icons.Outlined.Computer, requireNotNull(image.system).label) {
        ReviewField(t.setupArchive, image.name + " · " + image.summary())
        ReviewField(t.containerName, draft.name)
        ReviewField(t.optHostname, settings.hostname)
        ReviewField(t.optType, if (draft.privileged) t.privilegedType else t.unprivileged)
        if (draft.privileged) Text(t.optTypeShared, color = MaterialTheme.colorScheme.error)
        ReviewField(t.diskSize, if (draft.sparse) "ext4 · ${draft.size} GiB" else t.directory)
        ReviewField(t.setupLocation, draft.destination)
    }
    SetupGroup(Icons.Outlined.Tune, t.setupConfigure) {
        val ipv6 = if (settings.disableIpv6) "IPv4" else "IPv4 + IPv6"
        ReviewField(t.optNetMode, "${settings.networkLabel()} · $ipv6")
        if (settings.network == "gateway") Text(t.gatewayOrder)
        if (settings.network == "nat") {
            ReviewField(t.optNatIp, settings.natIp.ifEmpty { t.optNatAuto })
            UplinkReview(settings.upstreams)
            ReviewField(t.optDns, settings.dns.ifEmpty { t.optDefault })
        }
        ResourceReview(settings)
        if (draft.router) {
            Text(t.routerIsolation)
            Text(t.routerServices)
        } else {
            ReviewField(t.setupProject, "${target.share?.source}\n→ /home/${image.system.id}/projects")
            Text(t.optProjectHint, style = MaterialTheme.typography.bodySmall)
            ReviewField(t.optFolders, settings.shareLabel())
        }
        settings.mounts.forEach { MountDescription(it) }
        if (settings.mounts.any { !it.readOnly }) Text(t.mountWriteHint, color = MaterialTheme.colorScheme.error)
        ReviewField(t.setupStartup, t.setupOnDemand)
    }
    if (settings.forwards.isNotEmpty()) SetupGroup(Icons.Outlined.Public, t.optPorts) {
        Text(t.optPortDirection)
        settings.forwards.portBlocks().forEach { Text(it.label, style = MaterialTheme.typography.titleSmall) }
        PortWarning(settings.forwards)
    }
    if (draft.needsConfirmation) SetupGroup(Icons.Outlined.Security, t.optConfirmName) {
        if (settings.forwards.isNotEmpty()) Text(t.setupPortsConfirm)
        if (settings.mounts.any { !it.readOnly }) Text(t.mountConfirm)
        OutlinedTextField(draft.confirmation, confirm, label = { Text(t.optConfirmName) },
            supportingText = { Text(draft.name) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            isError = draft.confirmation.isNotEmpty() && draft.confirmation != draft.name)
    }
}
