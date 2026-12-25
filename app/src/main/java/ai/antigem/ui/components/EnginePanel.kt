package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.Engine
import ai.antigem.data.local.droidspaces.EngineChange
import ai.antigem.data.local.droidspaces.EngineReleases
import ai.antigem.data.local.droidspaces.EngineStatus
import ai.antigem.data.local.droidspaces.EngineStatus.Module
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun EnginePanel(
    status: EngineStatus, ready: Boolean, guestsRunning: Boolean, onProbe: () -> Unit,
    onModule: () -> Unit, onChange: (EngineChange) -> Unit
) {
    val t = L.droidspaces
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Droidspaces ${Engine.VERSION} · ARM64", style = MaterialTheme.typography.titleMedium)
            status.releases?.let { versions ->
                Text("${t.engineActive} · ${versions.active.take(12)}", style = MaterialTheme.typography.bodyMedium)
                val pending = versions.pending
                val action = when {
                    pending != null -> EngineChange.CANCEL
                    !versions.current -> EngineChange.UPDATE
                    versions.previous != null -> EngineChange.ROLLBACK
                    else -> null
                }
                if (action != null) {
                    val label = when (action) {
                        EngineChange.UPDATE -> t.engineBundled
                        EngineChange.ROLLBACK -> t.enginePrevious
                        EngineChange.CANCEL -> t.enginePending
                    }
                    Text("$label · ${versions.destination(action).take(12)}", style = MaterialTheme.typography.bodyMedium)
                    val blocked = guestsRunning && action != EngineChange.CANCEL
                    if (blocked) Text(t.engineStopFirst, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { onChange(action) }, enabled = ready && !blocked,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(action.label())
                    }
                }
            }
            Text(if (status.daemon) t.daemon else t.direct, style = MaterialTheme.typography.bodyMedium)
            Text(if (status.projects != null) t.projectsFound else t.projectsMissing,
                style = MaterialTheme.typography.bodySmall)
            status.projects?.let { Text(it.source, style = MaterialTheme.typography.bodySmall) }
            status.checks?.let { checks ->
                HorizontalDivider()
                EngineResult(t.kernel, checks.supported)
                if (!checks.supported) {
                    Text(checks.missing.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                }
                EngineResult(t.isolation, checks.isolated)
                EngineResult(t.systemd, checks.systemd)
                EngineResult(t.nat, checks.nat)
                EngineResult(t.terminalCheck, checks.terminal)
                EngineResult(t.image, checks.image)
                EngineResult(t.ownerMapping, checks.mapping)
            }
            Text(t.probeHint, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onProbe, enabled = ready,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(t.probe) }
        }
    }
    Text(t.moduleTitle, style = MaterialTheme.typography.titleSmall)
    Text(when (status.module) {
        Module.ABSENT -> t.moduleOptional
        Module.LEGACY -> t.engineLegacy
        Module.INSTALLED -> if (status.daemon) t.moduleActive else t.reboot
        Module.DISABLED -> t.moduleDisabled
        Module.UNAVAILABLE -> t.moduleUnavailable
        Module.CONFLICT -> t.moduleConflict
    }, style = MaterialTheme.typography.bodyMedium)
    status.releases?.takeIf { it.boot != EngineReleases.Boot.NONE }?.let { releases ->
        val whenChecked = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(releases.bootTime * 1000))
        val report = when (releases.boot) {
            EngineReleases.Boot.READY -> t.engineBootReady
            EngineReleases.Boot.STARTING -> t.engineBootStarting
            EngineReleases.Boot.DEFERRED -> t.engineBootDeferred
            else -> t.engineBootFailed
        }
        Text("${t.engineBootTime} · $whenChecked\n$report", style = MaterialTheme.typography.bodySmall)
    }
    if (status.module in setOf(Module.ABSENT, Module.LEGACY) && status.checks?.supported == true &&
        status.releases?.allowsSetup == true) {
        OutlinedButton(onClick = onModule, enabled = ready,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (status.module == Module.LEGACY) t.engineModuleUpdate else t.installModule) }
    }
    HorizontalDivider()
}

@Composable
private fun EngineResult(label: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(if (ok) L.droidspaces.passed else L.droidspaces.unavailable,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun EngineChange.label(): String = when (this) {
    EngineChange.UPDATE -> L.droidspaces.engineUpgrade
    EngineChange.ROLLBACK -> L.droidspaces.engineRollback
    EngineChange.CANCEL -> L.droidspaces.engineCancel
}
