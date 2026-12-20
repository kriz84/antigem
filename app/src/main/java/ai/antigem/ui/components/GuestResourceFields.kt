package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private fun swapLabel(allowed: Boolean) = if (allowed) L.droidspaces.resSwapOn else L.droidspaces.resSwapOff
private fun budget(value: Double) = if (value == 0.0) L.droidspaces.optUnlimited else "%.1f CPU".format(value)
private fun tasks(value: Long) = if (value == 0L) L.droidspaces.optUnlimited else value.toString()

internal fun GuestSettings.resourceSummary(): String {
    val t = L.droidspaces
    val ram = if (memoryMiB == 0L) t.optUnlimited else "$memoryMiB MiB"
    val cores = limits.cpuList.ifEmpty { t.resAuto }
    val swap = if (memoryMiB == 0L) t.resAuto else swapLabel(limits.allowSwap)
    return "RAM  $ram  ·  CPU  $cores  ·  Swap  $swap"
}

/** Used for both install review and the diff in the save dialog. */
@Composable
internal fun ResourceReview(edit: GuestSettings, old: GuestSettings? = null) {
    val t = L.droidspaces
    val limits = edit.limits
    if (edit.memoryMiB != old?.memoryMiB)
        Metric("RAM", if (edit.memoryMiB == 0L) t.optUnlimited else "${edit.memoryMiB} MiB")
    if (old == null || old.limits.cores != limits.cores)
        Metric(t.resCores, limits.cpuList.ifEmpty { t.resAuto })
    if (edit.memoryMiB > 0 && (old == null || old.memoryMiB == 0L || old.limits.allowSwap != limits.allowSwap))
        Metric("Swap", swapLabel(limits.allowSwap))
    if (old != null && old.memoryMiB > 0 && edit.memoryMiB == 0L) Metric("Swap", t.resAuto)
    if (limits.halfCores != (old?.limits?.halfCores ?: 0)) Metric(t.resQuota, budget(limits.halfCores / 2.0))
    if (limits.tasks != (old?.limits?.tasks ?: 0)) Metric(t.resTasks, tasks(limits.tasks.toLong()))
}

@Composable
private fun ActiveResources(state: GuestOptions, live: GuestVitals?) {
    val t = L.droidspaces
    val caps = state.resources
    Text(t.resActive, style = MaterialTheme.typography.titleMedium)
    if (live == null) Text(t.optNoVitals) else {
        Metric(t.optLimit, live.limitKb?.let { if (it == 0L) t.optUnlimited else storage(it * 1024) } ?: "—")
        Metric(t.resCores, live.activeCores?.ifEmpty { t.resAuto } ?: "—")
        if (caps.swap && (live.limitKb ?: 0) > 0) Metric("Swap", live.swapAllowed?.let(::swapLabel) ?: "—")
        if (caps.quota) Metric(t.resQuota, live.cpuBudget?.let(::budget) ?: "—")
        if (caps.pids) Metric(t.resTasks, live.taskLimit?.let(::tasks) ?: "—")
        if (!caps.custom && live.differsFrom(state.settings)) Text(t.resMismatch, color = MaterialTheme.colorScheme.error)
    }
    if (!caps.custom) {
        HorizontalDivider()
        Text(t.resSaved, style = MaterialTheme.typography.titleMedium)
        ResourceReview(state.settings)
    }
}

/** The wizard and a stopped guest edit exactly the same settings. */
@Composable
internal fun ResourceFields(
    state: GuestOptions, edit: GuestSettings, running: Boolean = false,
    live: GuestVitals? = null, change: (GuestSettings) -> Unit
) {
    val t = L.droidspaces
    val caps = state.resources
    val limits = edit.limits
    fun update(next: ResourceLimits) = change(edit.copy(limits = next))
    if (running) ActiveResources(state, live)
    if (caps.custom) Text(t.resCustom)
    if (running || caps.custom) return

    MemoryField(state, edit, change)
    val canSwap = caps.swap && edit.memoryMiB in 256L..65536L
    Row(Modifier.fillMaxWidth().toggleable(limits.allowSwap, enabled = canSwap || limits.allowSwap,
        role = Role.Switch) { update(limits.copy(allowSwap = it)) }.heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.resSwap, style = MaterialTheme.typography.titleSmall)
            Hint(when {
                !caps.swap -> t.resNoSwap
                !canSwap -> t.resNeedsRam
                else -> t.resSwapHint
            })
        }
        Switch(limits.allowSwap, onCheckedChange = null, enabled = canSwap || limits.allowSwap)
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.resCores, style = MaterialTheme.typography.titleMedium)
            Text(limits.cpuList.ifEmpty { t.resAuto }, color = MaterialTheme.colorScheme.primary)
        }
        if (limits.cores.isNotEmpty())
            TextButton(onClick = { update(limits.copy(cores = emptyList())) }) { Text(t.resClear) }
    }
    if (caps.canPin) {
        Hint(t.resPinHint)
        CoreGrid(caps.online, limits, ::update)
    } else Hint(t.resNoPin)
    if (!limits.validCores(caps))
        Text(t.resCoreError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    HorizontalDivider()
    OtherLimits(caps, limits, ::update)
}

@Composable
private fun MemoryField(state: GuestOptions, edit: GuestSettings, change: (GuestSettings) -> Unit) {
    val t = L.droidspaces
    if (state.hasMemory || state.settings.memoryMiB != 0L) {
        OutlinedTextField(edit.memoryMiB.takeUnless { it == 0L }?.toString().orEmpty(), {
            if (it.isEmpty() || it.matches(Regex("[1-9][0-9]{0,4}")))
                change(edit.withMemory(it.toLongOrNull() ?: 0))
        }, readOnly = !state.hasMemory, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text(t.optMemory) }, placeholder = { Text(t.optUnlimited) },
            isError = edit.memoryMiB != 0L && edit.memoryMiB !in 256L..65536L,
            supportingText = { Text(t.optMemoryHint) })
    }
    if (!state.hasMemory) Text(t.optNoMemory)
}

@Composable
private fun Hint(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CoreGrid(online: List<CpuCore>, limits: ResourceLimits, update: (ResourceLimits) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 118.dp).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in online.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (core in row) {
                        val selected = core.id in limits.cores
                        Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(Modifier.toggleable(selected, role = Role.Checkbox) {
                                update(limits.toggleCore(core.id))
                            }.heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(selected, onCheckedChange = null)
                                Column(Modifier.weight(1f)) {
                                    Text("CPU ${core.id}", style = MaterialTheme.typography.labelLarge)
                                    if (core.maxMHz > 0) Text("${core.maxMHz} MHz", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun OtherLimits(caps: ResourceCaps, limits: ResourceLimits, update: (ResourceLimits) -> Unit) {
    val t = L.droidspaces
    val half = limits.halfCores
    val max = caps.online.size * 2
    Text(t.resQuota, style = MaterialTheme.typography.titleSmall)
    if (caps.canLimitTime) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton({ update(limits.copy(halfCores = half - 1)) }, enabled = half in 1..max) {
                Icon(Icons.Outlined.Remove, t.resLower)
            }
            Text(budget(half / 2.0), style = MaterialTheme.typography.titleMedium)
            IconButton({ update(limits.copy(halfCores = half + 1)) }, enabled = half < max) {
                Icon(Icons.Outlined.Add, t.resRaise)
            }
        }
        Hint(t.resQuotaHint)
    } else Hint(t.resNoQuota)
    if (half > 0 && (!caps.canLimitTime || half > max))
        TextButton({ update(limits.copy(halfCores = 0)) }) { Text("${budget(half / 2.0)} · ${t.resRemove}") }
    if (caps.pids) {
        OutlinedTextField(limits.tasks.takeUnless { it == 0 }?.toString().orEmpty(), {
            if (it.isEmpty() || it.matches(Regex("[1-9][0-9]{0,6}")))
                update(limits.copy(tasks = it.toIntOrNull() ?: 0))
        }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text(t.resTasks) }, placeholder = { Text(t.optUnlimited) },
            isError = limits.tasks != 0 && limits.tasks !in ResourceLimits.taskRange,
            supportingText = { Text(t.resTasksHint) })
    } else {
        Text(t.resTasks, style = MaterialTheme.typography.titleSmall)
        Hint(t.resNoTasks)
        if (limits.tasks > 0) TextButton({ update(limits.copy(tasks = 0)) }) {
            Text("${limits.tasks} · ${t.resRemove}")
        }
    }
}
