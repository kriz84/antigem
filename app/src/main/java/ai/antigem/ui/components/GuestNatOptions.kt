package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.GuestOptions
import ai.antigem.data.local.droidspaces.GuestSettings
import ai.antigem.data.local.droidspaces.PortForward
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun NatOptions(state: GuestOptions, edit: GuestSettings, running: Boolean, installing: Boolean = false, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    if (!state.canNetwork || edit.network != "nat") {
        Text(if (!state.canNetwork) t.optNetLocked else t.optNatOff)
        return
    }

    var editing by remember { mutableStateOf<Int?>(null) }
    val rules = edit.forwards
    if (!installing) Text(if (running) t.optOffline else t.optNext, color = MaterialTheme.colorScheme.primary)
    UplinkOptions(edit.upstreams, running) { change(edit.copy(upstreams = it)) }
    HorizontalDivider()
    val invalid = !GuestSettings.validNatIp(edit.natIp)
    OutlinedTextField(edit.natIp, { change(edit.copy(natIp = it.trim())) },
        modifier = Modifier.fillMaxWidth(), readOnly = running, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        label = { Text(t.optNatIp) }, placeholder = { Text(t.optNatAuto) },
        isError = invalid, supportingText = { Text(if (invalid) t.optNatInvalid else t.optNatHint) },
        trailingIcon = {
            if (!running && edit.natIp.isNotEmpty()) IconButton(onClick = { change(edit.copy(natIp = "")) }) {
                Icon(Icons.Outlined.Clear, t.optNatAuto)
            }
        })
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t.optPorts, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text("${rules.size} / ${PortForward.MAX_RULES}", style = MaterialTheme.typography.labelLarge)
    }
    if (rules.isEmpty()) Text(t.optPortsEmpty, style = MaterialTheme.typography.bodyMedium)
    else {
        Text(t.optPortDirection, style = MaterialTheme.typography.bodyMedium)
        rules.forEachIndexed { index, rule ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(rule.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (!running) {
                        IconButton(onClick = { editing = index }) { Icon(Icons.Outlined.Edit, "${L.common.edit} ${rule.label}") }
                        IconButton(onClick = { change(edit.copy(forwards = rules - rule)) }) {
                            Icon(Icons.Outlined.Delete, "${L.common.remove} ${rule.label}")
                        }
                    }
                }
            }
        }
        PortWarning()
    }
    if (!running && rules.size < PortForward.MAX_RULES) {
        OutlinedButton(onClick = { editing = rules.size }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Add, null)
            Text(t.optPortAdd, Modifier.padding(start = 8.dp))
        }
    }
    editing?.let { index ->
        PortEditor(rules.getOrNull(index), rules.filterIndexed { i, _ -> i != index }, { editing = null }) { rule ->
            change(edit.copy(forwards = rules.toMutableList().apply {
                if (index == size) add(rule) else set(index, rule)
            }))
            editing = null
        }
    }
}

@Composable
internal fun PortWarning() {
    val t = L.droidspaces
    Text(t.optPortWarning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    Text(t.optPortRouting, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PortEditor(
    current: PortForward?, others: List<PortForward>, close: () -> Unit, save: (PortForward) -> Unit
) {
    val t = L.droidspaces
    var protocol by remember { mutableStateOf(current?.protocol ?: "tcp") }
    var host by remember { mutableStateOf(current?.host?.toString().orEmpty()) }
    var guest by remember { mutableStateOf(current?.guest?.toString().orEmpty()) }
    val rule = PortForward(host.toIntOrNull() ?: 0, guest.toIntOrNull() ?: 0, protocol)
    val conflict = others.any(rule::overlaps)
    AlertDialog(onDismissRequest = close, title = { Text(if (current == null) t.optPortAdd else t.optPortEdit) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (value in listOf("tcp", "udp")) {
                        FilterChip(selected = protocol == value, onClick = { protocol = value },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp), label = { Text(value.uppercase()) },
                            leadingIcon = if (protocol == value) ({ Icon(Icons.Outlined.Check, null) }) else null)
                    }
                }
                PortField(t.optHostPort, host) { host = it }
                PortField(t.optGuestPort, guest) { guest = it }
                if (conflict) Text(t.optPortOverlap, color = MaterialTheme.colorScheme.error)
                else Text(t.optPortHint, style = MaterialTheme.typography.bodySmall)
                Text(t.optPortWarning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Button(onClick = { save(rule) }, enabled = rule.valid() && !conflict && rule != current) {
                Text(if (current == null) L.common.add else L.common.done)
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(L.common.cancel) } })
}

@Composable
private fun PortField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, { input ->
        if (input.length <= 5 && input.all { it in '0'..'9' }) change(input)
    }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = value.isNotEmpty() && value.toInt() !in 1..65535, label = { Text(label) })
}
