package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.GuestOptions
import ai.antigem.data.local.droidspaces.GuestSettings
import ai.antigem.data.local.droidspaces.PortForward
import ai.antigem.data.local.droidspaces.PortBlock
import ai.antigem.data.local.droidspaces.portBlocks
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun NatOptions(state: GuestOptions, edit: GuestSettings, running: Boolean, installing: Boolean = false, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    if (!state.canNetwork || edit.network != "nat") {
        Text(if (!state.canNetwork) t.optNetLocked else t.optNatOff)
        return
    }

    var editing by remember(running) { mutableStateOf<Int?>(null) }
    val rules = edit.forwards
    val blocks = rules.portBlocks()
    val ipv6 = state.hasIpv6 && state.hasIpv6Ports && !edit.disableIpv6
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
    if (state.router) {
        Text(t.routerServices)
        return
    }
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t.optPorts, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text("${rules.size} / ${PortForward.MAX_RULES}", style = MaterialTheme.typography.labelLarge)
    }
    if (rules.isEmpty()) Text(t.optPortsEmpty, style = MaterialTheme.typography.bodyMedium)
    else {
        Text(t.optPortDirection, style = MaterialTheme.typography.bodyMedium)
        blocks.forEachIndexed { index, rule ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(rule.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (!running) {
                        IconButton(onClick = { editing = index }) { Icon(Icons.Outlined.Edit, "${L.common.edit} ${rule.label}") }
                        IconButton(onClick = { change(edit.copy(forwards = rules - rule.expand().toSet())) }) {
                            Icon(Icons.Outlined.Delete, "${L.common.remove} ${rule.label}")
                        }
                    }
                }
            }
        }
        PortWarning(rules)
        if (edit.hasIPv6Forwards && !ipv6) Text(t.port6Unavailable, color = MaterialTheme.colorScheme.error)
    }
    if (!running && rules.size < PortForward.MAX_RULES) {
        OutlinedButton(onClick = { editing = blocks.size }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Add, null)
            Text(t.optPortAdd, Modifier.padding(start = 8.dp))
        }
    }
    editing?.let { index ->
        val current = blocks.getOrNull(index)
        val others = blocks.filterIndexed { i, _ -> i != index }.flatMap { it.expand() }
        val reason = when {
            !state.hasIpv6 || !state.hasIpv6Ports -> t.port6Unavailable
            edit.disableIpv6 -> t.port6Enable
            else -> null
        }
        PortEditor(current, others, reason, { editing = null }) { rule ->
            change(edit.copy(forwards = blocks.toMutableList().apply {
                if (current == null) add(rule) else set(index, rule)
            }.flatMap { it.expand() }))
            editing = null
        }
    }
}

@Composable
internal fun PortWarning(rules: List<PortForward>) {
    val t = L.droidspaces
    Text(t.optPortWarning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    if (rules.any { !it.ipv6 }) Text(t.optPortRouting, style = MaterialTheme.typography.bodySmall)
    if (rules.any { it.ipv6 }) Text(t.port6Routing, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PortEditor(
    current: PortBlock?, others: List<PortForward>, ipv6Reason: String?, close: () -> Unit, save: (PortBlock) -> Unit
) {
    val t = L.droidspaces
    var protocol by remember { mutableStateOf(current?.first?.transport ?: "tcp") }
    var ipv6 by remember { mutableStateOf(current?.first?.ipv6 == true) }
    var range by remember { mutableStateOf((current?.size ?: 1) > 1) }
    var host by remember { mutableStateOf(current?.first?.host?.toString().orEmpty()) }
    var end by remember { mutableStateOf(current?.lastHost?.takeIf { range }?.toString().orEmpty()) }
    var guest by remember { mutableStateOf(current?.first?.guest?.toString().orEmpty()) }
    val rule = PortBlock.fromFields(if (ipv6) protocol + "6" else protocol, host, end.takeIf { range }, guest)
    val free = PortForward.MAX_RULES - others.size
    val error = when {
        !rule.first.valid() || rule.lastHost !in 1..65535 -> null
        range && rule.size <= 1 -> t.portOrder
        rule.size > free -> t.portCapacity
        rule.lastGuest > 65535 -> t.portOverflow
        rule.valid() && others.any(rule::overlaps) -> t.optPortOverlap
        else -> null
    }
    AlertDialog(onDismissRequest = close, title = { Text(if (current == null) t.optPortAdd else t.optPortEdit) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PortChoices(listOf("IPv4", "IPv6"), rule.first.family, ipv6Reason == null) { ipv6 = it == "IPv6" }
                if (ipv6Reason != null) Text(ipv6Reason, style = MaterialTheme.typography.bodySmall)
                PortChoices(listOf("TCP", "UDP"), protocol.uppercase()) { protocol = it.lowercase() }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(range, role = Role.Switch,
                    onValueChange = { range = it }), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.portRange, Modifier.weight(1f))
                    Switch(range, onCheckedChange = null)
                }
                if (range) {
                    Text(t.optHostPort, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PortField(t.portFrom, host, Modifier.weight(1f)) { host = it }
                        PortField(t.portTo, end, Modifier.weight(1f)) { end = it }
                    }
                } else PortField(t.optHostPort, host) { host = it }
                PortField(if (range) t.portGuestFirst else t.optGuestPort, guest, hint = t.portSame) { guest = it }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                else if (rule.valid()) {
                    Text(rule.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                } else Text(if (range) t.portRangeHint else t.optPortHint, style = MaterialTheme.typography.bodySmall)
                if (range) Text("${t.portFree} $free", style = MaterialTheme.typography.bodySmall)
                if (ipv6) Text(t.port6Routing, style = MaterialTheme.typography.bodySmall)
                Text(t.optPortWarning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Button(onClick = { save(rule) }, enabled = rule.valid() && error == null &&
                (!ipv6 || ipv6Reason == null) && rule != current) {
                Text(if (current == null) L.common.add else L.common.done)
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(L.common.cancel) } })
}

@Composable
private fun PortChoices(values: List<String>, selected: String, secondEnabled: Boolean = true, change: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        values.forEachIndexed { index, value ->
            FilterChip(selected = selected == value, onClick = { change(value) }, enabled = index == 0 || secondEnabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp), label = { Text(value) },
                leadingIcon = if (selected == value) ({ Icon(Icons.Outlined.Check, null) }) else null)
        }
    }
}

@Composable
private fun PortField(label: String, value: String, modifier: Modifier = Modifier, hint: String? = null, change: (String) -> Unit) {
    OutlinedTextField(value, { input ->
        if (input.length <= 5 && input.all { it in '0'..'9' }) change(input)
    }, singleLine = true, modifier = modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = if (hint == null) null else ({ Text(hint) }),
        isError = value.isNotEmpty() && value.toInt() !in 1..65535, label = { Text(label) })
}
