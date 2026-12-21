package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException

// The isolated UI test provides a fixture. The app only asks for routes on
// opening the dialog and on explicit refresh, including in the setup wizard.
internal val LocalUplinkProbe = staticCompositionLocalOf<suspend (Context) -> UplinkRoutes> { ::readUplinkRoutes }

@Composable
internal fun GuestSettings.natSummary(router: Boolean): String {
    val t = L.droidspaces
    val link = upstreams.firstOrNull()?.let { if (upstreams.size > 1) "$it +${upstreams.size - 1}" else it }
    val ports = if (router) null else "${t.optPorts} (${forwards.size})"
    return listOfNotNull(natIp.ifEmpty { t.optNatAuto }, link, ports).joinToString(" · ")
}

@Composable
internal fun UplinkReview(names: List<String>) {
    val t = L.droidspaces
    Text(t.uplinkTitle, style = MaterialTheme.typography.labelLarge)
    if (names.isEmpty()) Text(t.uplinkAuto)
    else {
        Text(names.joinToString(" → "), style = MaterialTheme.typography.titleSmall)
        Text(t.uplinkPinned, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun UplinkOptions(names: List<String>, running: Boolean, change: (List<String>) -> Unit) {
    val t = L.droidspaces
    var open by rememberSaveable { mutableStateOf(false) }
    UplinkReview(names)
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(Icons.Outlined.SwapHoriz, null)
        Spacer(Modifier.width(8.dp))
        Text(if (running) t.uplinkInspect else t.uplinkChoose)
    }
    if (open) UplinkPicker(names, running, { open = false }) {
        change(it)
        open = false
    }
}

@Composable
private fun UplinkPicker(
    names: List<String>, running: Boolean, cancel: () -> Unit, apply: (List<String>) -> Unit
) {
    val t = L.droidspaces
    val context = LocalContext.current
    val probe = LocalUplinkProbe.current
    var selected by rememberSaveable(names) { mutableStateOf(ArrayList(names)) }
    var input by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var snapshot by remember { mutableStateOf<UplinkRoutes?>(null) }
    LaunchedEffect(refresh) {
        loading = true
        snapshot = try {
            probe(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            loading = false
        }
    }
    val full = selected.size >= Uplinks.maximum
    val name = input.trim()
    val error = when {
        name.isEmpty() -> null
        !Uplinks.validName(name) -> t.uplinkInvalid
        name in selected -> t.uplinkDuplicate
        full -> t.uplinkLimit
        else -> null
    }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 540.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.uplinkTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { refresh++ }, enabled = !loading) {
                        Icon(Icons.Outlined.Refresh, L.common.refresh)
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (running) t.uplinkRunning else t.uplinkOrderHint, style = MaterialTheme.typography.bodyMedium)
                    Text("${t.uplinkOrder} · ${selected.size} / ${Uplinks.maximum}", style = MaterialTheme.typography.titleMedium)
                    if (selected.isEmpty()) Text(if (running) t.uplinkAuto else t.uplinkPick,
                        color = MaterialTheme.colorScheme.primary)
                    selected.forEachIndexed { index, item ->
                        OrderedLink(item, index, selected.size, running, snapshot,
                            move = { selected = ArrayList(Uplinks.move(selected, index, it)) },
                            remove = { selected = ArrayList(selected - item) })
                    }
                    if (!running && selected.isNotEmpty()) {
                        Text(t.uplinkPinned, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { selected = arrayListOf() }, modifier = Modifier.fillMaxWidth()) {
                            Text(t.uplinkAutomatic)
                        }
                    }
                    HorizontalDivider()
                    Text(t.uplinkDetected, style = MaterialTheme.typography.titleMedium)
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val data = snapshot
                    if (!loading && data == null) Text(t.uplinkFailed, color = MaterialTheme.colorScheme.error)
                    if (data != null) {
                        if (data.partial) Text(t.uplinkPartial, color = MaterialTheme.colorScheme.error)
                        if (data.routes.isEmpty() && !running) Text(t.uplinkNone)
                        else Text(t.uplinkRouteHint, style = MaterialTheme.typography.bodySmall)
                        if (full && !running) Text(t.uplinkLimit)
                        data.routes.forEach { route ->
                            val index = selected.indexOf(route.name)
                            val interaction = if (running) Modifier else Modifier.toggleable(value = index >= 0,
                                role = Role.Checkbox, enabled = !full || index >= 0) { add ->
                                selected = ArrayList(if (add) selected + route.name else selected - route.name)
                            }
                            OutlinedCard(Modifier.fillMaxWidth()) {
                                Row(interaction.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (!running) Checkbox(index >= 0, onCheckedChange = null, enabled = !full || index >= 0)
                                    Text(if (index < 0) route.name else "${index + 1}. ${route.name}",
                                        Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    Text(route.families, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    if (!running) {
                        HorizontalDivider()
                        OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(t.uplinkManual) }, isError = error != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            supportingText = { Text(error ?: if (name.isEmpty()) t.uplinkManualHint else t.uplinkAddFirst) },
                            trailingIcon = {
                                if (input.isNotEmpty()) IconButton(onClick = { input = "" }) {
                                    Icon(Icons.Outlined.Clear, L.common.remove)
                                }
                            })
                        OutlinedButton(onClick = {
                            selected = ArrayList(selected + name)
                            input = ""
                        }, enabled = error == null && name.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.Add, null)
                            Text(L.common.add, Modifier.padding(start = 8.dp))
                        }
                    }
                    Text(t.uplinkShared, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = cancel, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                        Text(if (running) L.common.close else L.common.cancel)
                    }
                    if (!running) Button(onClick = { apply(selected.toList()) },
                        enabled = selected != names && name.isEmpty() && Uplinks.valid(selected),
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                        Text(L.common.done)
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderedLink(
    name: String, index: Int, size: Int, running: Boolean, snapshot: UplinkRoutes?,
    move: (Int) -> Unit, remove: () -> Unit
) {
    val t = L.droidspaces
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. $name", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (!running) {
                    IconButton(onClick = { move(-1) }, enabled = index > 0) {
                        Icon(Icons.Outlined.ArrowUpward, "${t.uplinkEarlier} · $name")
                    }
                    IconButton(onClick = { move(1) }, enabled = index + 1 < size) {
                        Icon(Icons.Outlined.ArrowDownward, "${t.uplinkLater} · $name")
                    }
                    IconButton(onClick = remove) { Icon(Icons.Outlined.Clear, "${L.common.remove} · $name") }
                }
            }
            if (snapshot != null) {
                val matches = snapshot.routes.filter { Uplinks.matches(name, it.name) }
                if (matches.isNotEmpty()) Text(matches.joinToString(" · ") {
                    if (it.name == name) it.families else "${it.name} (${it.families})"
                }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                else if (!snapshot.partial) Text(t.uplinkNoMatch, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
