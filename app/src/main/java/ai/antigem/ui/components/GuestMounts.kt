package ai.antigem.ui.components

import ai.antigem.data.local.StoragePaths
import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun MountDescription(item: GuestMount, prefix: String = "") {
    val t = L.droidspaces
    Text("$prefix${item.source}", style = MaterialTheme.typography.bodyMedium)
    Text("→ ${item.target}", style = MaterialTheme.typography.titleSmall)
    val owner = item.owner?.let { " · ${t.mountMappedOwner} $it" }.orEmpty()
    Text((if (item.readOnly) t.optReadOnly else t.optReadWrite) + owner,
        style = MaterialTheme.typography.labelLarge,
        color = if (item.readOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
}

@Composable
internal fun CustomMounts(
    state: GuestOptions, edit: GuestSettings, running: Boolean, live: GuestVitals?,
    change: (GuestSettings) -> Unit
) {
    val t = L.droidspaces
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    HorizontalDivider()
    Text(t.mountTitle, style = MaterialTheme.typography.titleMedium)
    if (!running) Text(t.mountIntro, style = MaterialTheme.typography.bodySmall)
    if (!edit.validMounts(state)) Text(t.mountInvalid, color = MaterialTheme.colorScheme.error)
    edit.mounts.forEachIndexed { index, item ->
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MountDescription(item)
                if (item.target in state.missingMounts && item in state.settings.mounts)
                    Text(t.mountMissing, color = MaterialTheme.colorScheme.error)
                if (running) {
                    Access(live, item.target)
                    live?.owners?.get(item.target)?.let { uid ->
                        Metric(t.mountActualOwner, uid.toString())
                        if (item.owner != null && item.owner != uid) Text(t.mountMismatch,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    if (item.owner != null && !state.canMapOwner)
                        Text(t.mountNoMapping, color = MaterialTheme.colorScheme.error)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { editing = index }) { Text(L.common.edit) }
                        TextButton(onClick = { change(edit.copy(mounts = edit.mounts.filterIndexed { i, _ -> i != index })) }) {
                            Text(t.mountRemove)
                        }
                    }
                }
            }
        }
    }
    if (running) return
    if (edit.mounts.size >= GuestMount.maximum) Text(t.mountLimit)
    else OutlinedButton(onClick = { editing = -1 }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(Icons.Outlined.Add, null)
        Spacer(Modifier.width(6.dp))
        Text(t.mountAdd)
    }
    editing?.let { position ->
        if (position == -1 || position in edit.mounts.indices)
            MountEditor(state, edit, position.takeIf { it >= 0 }, { editing = null }) {
                change(it)
                editing = null
            }
    }
}

@Composable
private fun MountSwitch(label: String, hint: String, checked: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = update).heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun MountEditor(
    state: GuestOptions, edit: GuestSettings, index: Int?, cancel: () -> Unit, apply: (GuestSettings) -> Unit
) {
    val t = L.droidspaces
    val current = index?.let { edit.mounts[it] }
    var path by rememberSaveable { mutableStateOf(current?.source.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(current?.target.orEmpty()) }
    var readOnly by rememberSaveable { mutableStateOf(current?.readOnly ?: true) }
    var mapOwner by rememberSaveable { mutableStateOf(current?.owner != null) }
    var uid by rememberSaveable { mutableStateOf((current?.owner ?: 1000).toString()) }
    var pickerError by rememberSaveable { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberFilePickerLauncher
        val chosen = StoragePaths.treeUriToPath(uri)
        pickerError = chosen == null || !GuestMount.validSource(chosen)
        if (!pickerError) {
            path = requireNotNull(chosen)
            if (target.isBlank()) target = "/mnt/${path.substringAfterLast('/')}"
        }
    }
    val source = GuestMount.phonePath(path)
    val owner = if (mapOwner) uid.toIntOrNull() else null
    val item = GuestMount(source, target, readOnly, owner)
    val next = edit.withMount(index, item)
    val replaced = edit.shares - next.shares.toSet()
    val overlap = edit.mounts.withIndex().any { (i, other) -> index != i && item.overlaps(other) }
    val validOwner = !mapOwner || state.canMapOwner && owner != null && owner in 0..65535
    val valid = !pickerError && validOwner && item.valid(state.isolated) && !overlap && GuestMount.fits(next.mounts)
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 540.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (current == null) t.mountAdd else t.mountEdit, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { picker.launch(null) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Icon(Icons.Outlined.FolderOpen, null)
                        Spacer(Modifier.width(8.dp))
                        Text(t.mountChoose)
                    }
                    val badSource = path.isNotEmpty() && !GuestMount.validSource(source)
                    OutlinedTextField(path, { path = it; pickerError = false }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text(t.mountSource) },
                        isError = pickerError || badSource, supportingText = {
                            Text(when {
                                pickerError -> t.mountPickerError
                                badSource -> t.mountSourceError
                                else -> t.mountSourceHint
                            })
                        })
                    val badTarget = target.isNotEmpty() && !GuestMount.validTarget(target)
                    OutlinedTextField(target, { target = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(t.mountTarget) }, placeholder = { Text("/mnt/music") }, isError = badTarget,
                        supportingText = { Text(if (badTarget) t.mountTargetError else t.mountTargetHint) })
                    if (overlap) Text(t.mountOverlap, color = MaterialTheme.colorScheme.error)
                    if (!GuestMount.fits(next.mounts)) Text(t.mountLimit, color = MaterialTheme.colorScheme.error)
                    if (replaced.isNotEmpty() && item.valid(state.isolated)) {
                        Text(t.mountReplaces + " · " + replaced.joinToString { GuestSettings.mount(it) },
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                    MountSwitch(t.mountReadOnly, if (readOnly) t.mountReadHint else t.mountWriteHint, readOnly) {
                        readOnly = it
                    }
                    if (state.canMapOwner || mapOwner) {
                        MountSwitch(t.mountMapping, if (state.canMapOwner) t.mountMappingHint else t.mountNoMapping,
                            mapOwner) { mapOwner = it }
                        if (mapOwner && state.canMapOwner) {
                            OutlinedTextField(uid, { if (it.length <= 5 && it.all(Char::isDigit)) uid = it },
                                Modifier.fillMaxWidth(), singleLine = true, isError = !validOwner,
                                label = { Text(t.mountUid) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = cancel, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                        Text(L.common.cancel)
                    }
                    Button(onClick = { apply(next) }, enabled = valid && current != item,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                        Text(if (current == null) L.common.add else L.common.done)
                    }
                }
            }
        }
    }
}
