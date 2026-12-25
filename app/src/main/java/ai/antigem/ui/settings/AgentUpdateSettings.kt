package ai.antigem.ui.settings

import android.app.Application
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.updates.AgentUpdates
import ai.antigem.domain.updates.AgentUpdates.State
import ai.antigem.i18n.L
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.chat.ChatViewModelHolder
import ai.antigem.ui.chat.observeActiveWork
import ai.antigem.ui.components.label
import ai.antigem.ui.onboarding.StartupGate
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
private fun updateViewModel() = ChatViewModelHolder.get(LocalContext.current.applicationContext as Application)

private fun AgentUpdates.Result.summary(): String {
    val t = L.settings.agentUpdates
    return when (state) {
        State.ABSENT -> t.missing
        State.EXTERNAL -> t.external
        State.FAILED -> t.failed
        State.OLD_BRIDGE -> t.oldBridge
        State.CHANGED -> t.changed
        State.CACHED -> t.cache
        State.CURRENT -> "$current · ${t.current}"
        State.AVAILABLE -> "$current → $latest"
        State.UPDATING -> t.updating
        State.UPDATED -> t.updated
        State.UPDATE_FAILED -> t.updateFailed
    }
}

@Composable
internal fun AgentUpdateSettings() {
    val vm = updateViewModel()
    val updates = vm.agentUpdates
    val online by vm.isBridgeOnline.collectAsState()
    val enabled by vm.enabledAgents.collectAsState()
    val scope = rememberCoroutineScope()
    val t = L.settings.agentUpdates
    LaunchedEffect(online) { updates.bind() }
    if (AuthPreferences.pcOverride != null) {
        SettingsCardRow { Text(t.pc, Modifier.padding(16.dp)) }
        return
    }
    val agents = AgentUpdates.order.filter { it in enabled }
    SettingsCardRow {
        SearchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.title, keywords = "CLI versions") {
            Text(listOf(t.title, updates.location).filter { it.isNotBlank() }.joinToString(" · "),
                Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
        }
        SearchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.automatic, hint = L.settings.agentUpdates.explanation) {
            SettingsSwitch(t.automatic, updates.enabled, { updates.configure(on = it) }, hint = t.explanation)
        }
        SettingsRule()
        SearchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.days) {
            var input by remember(updates.environmentKey, updates.days) { mutableStateOf(updates.days.toString()) }
            val valid = (input.toIntOrNull() ?: 0) in 1..365
            OutlinedTextField(input, { value ->
                input = value.filter(Char::isDigit).take(3)
                input.toIntOrNull()?.let { updates.configure(interval = it) }
            }, label = { Text(t.days) }, singleLine = true, isError = !valid, enabled = updates.enabled,
                supportingText = if (valid) null else ({ Text(L.settings.updateSettings.enterANumberFrom1To(365)) }),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        SettingsRule()
        SearchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.included) {
            Text(t.included, Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall)
        }
        for (agent in agents) {
            val checked = agent in updates.included
            val modifier = when (agent) {
                AgentKind.CLAUDE -> Modifier.searchableSetting(SettingsSection.UPDATES, L.common.claudeCode)
                AgentKind.OPENCODE -> Modifier.searchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.openCode)
                AgentKind.CODEX -> Modifier.searchableSetting(SettingsSection.UPDATES, L.common.codex)
                AgentKind.DSH -> Modifier.searchableSetting(SettingsSection.UPDATES, L.common.deepseekHarness)
                AgentKind.AGY -> Modifier.searchableSetting(SettingsSection.UPDATES, L.common.antigravity)
                AgentKind.LOCAL -> continue
            }
            CheckRow(agent, checked, updates.results[agent]?.summary(), modifier, !updates.busy) {
                updates.configure(agents = if (it) updates.included + agent else updates.included - agent)
            }
        }
        if (AgentKind.CODEX in agents && ai.antigem.data.context.GlobalContext.runPlace == ai.antigem.data.context.GlobalContext.RunPlace.ANTIGEM) {
            Text(t.termuxNote, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        }
        SettingsRule()
        val last = if (updates.last == 0L) L.common.never else DateFormat.getDateTimeInstance().format(Date(updates.last))
        Text("${t.last} · $last", Modifier.padding(16.dp).searchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.last),
            style = MaterialTheme.typography.bodySmall)
        if (online != true) Text(t.offline, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { scope.launch { updates.check(updates.included) } },
            enabled = online == true && !updates.busy && agents.any { it in updates.included },
            modifier = Modifier.padding(horizontal = 8.dp).searchableSetting(SettingsSection.UPDATES, L.settings.agentUpdates.check)) {
            Text(if (updates.checking.isEmpty()) t.check else L.common.checking)
        }
    }
}

@Composable
private fun CheckRow(agent: AgentKind, checked: Boolean, detail: String?, modifier: Modifier = Modifier,
                     enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp)
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (agent == AgentKind.OPENCODE) L.settings.agentUpdates.openCode else agent.label(), style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Checkbox(checked, null, enabled = enabled)
    }
}

@Composable
internal fun CliUpdateCheck(agent: AgentKind, running: Boolean, checkTag: Modifier, updateTag: Modifier) {
    val vm = updateViewModel()
    val updates = vm.agentUpdates
    val online by vm.isBridgeOnline.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(online) { updates.bind() }
    if (AuthPreferences.pcOverride != null) {
        Text(L.settings.agentUpdates.pc)
        return
    }
    val result = updates.results[agent]
    val canCheck = online == true && !updates.busy && !running
    Column {
        OutlinedButton(onClick = { scope.launch { updates.check(setOf(agent), single = true) } },
            enabled = canCheck, modifier = checkTag) {
            Text(if (agent in updates.checking) L.common.checking else L.common.checkForUpdates)
        }
        if (online != true) Text(L.settings.agentUpdates.offline, style = MaterialTheme.typography.bodySmall)
        if (!running && result != null && agent !in updates.checking) {
            Text(result.summary(), style = MaterialTheme.typography.bodySmall)
            if (result.state == State.AVAILABLE) {
                Button(onClick = { updates.review(agent) }, enabled = canCheck, modifier = updateTag) { Text(L.common.update) }
            }
        }
    }
}

@Composable
internal fun AgentUpdateHost(vm: ChatViewModel) {
    val updates = vm.agentUpdates
    val owner = LocalLifecycleOwner.current
    val online by vm.isBridgeOnline.collectAsState()
    LaunchedEffect(owner, online, updates.enabled, updates.environmentKey) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            updates.bind()
            if (updates.enabled && online == true && updates.environmentKey != null) updates.schedule()
        }
    }
    val report = updates.report
    val offers = updates.offers
    if (offers.isEmpty() && report.isEmpty()) return
    val quiet by StartupGate.quiet.collectAsState()
    val busy by remember(vm) { vm.observeActiveWork().map { it.ids.isNotEmpty() } }.collectAsState(true)
    if (updates.automatic && report.isEmpty() && (!quiet || busy || online != true)) return
    val t = L.settings.agentUpdates
    var selected by remember(offers) { mutableStateOf(offers.toSet()) }
    val reviewing = report.isEmpty()
    AlertDialog(
        onDismissRequest = { updates.dismiss() },
        title = { Text(if (reviewing) t.available else t.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(updates.location, style = MaterialTheme.typography.titleSmall)
                if (reviewing) {
                    for (agent in offers) {
                        CheckRow(agent, agent in selected, updates.results[agent]?.summary()) {
                            selected = if (it) selected + agent else selected - agent
                        }
                    }
                    if (AgentKind.AGY in selected) Text(t.restart)
                    if (AgentKind.CODEX in selected && ai.antigem.data.context.GlobalContext.runPlace == ai.antigem.data.context.GlobalContext.RunPlace.ANTIGEM) Text(t.termuxNote)
                    if (busy) Text(t.working)
                    if (online != true) Text(t.offline)
                } else {
                    for (agent in report) {
                        val result = updates.results[agent]
                        val status = if (result == null || result.state == State.AVAILABLE) t.pending else result.summary()
                        Text("${agent.label()} · $status")
                    }
                    if (updates.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (reviewing) Button(onClick = { updates.install(selected) },
                enabled = !busy && online == true && selected.isNotEmpty() && !updates.busy) { Text(t.apply) }
            else TextButton(onClick = { updates.dismiss() }) { Text(L.common.close) }
        },
        dismissButton = {
            if (reviewing) Column(horizontalAlignment = Alignment.End) {
                if (updates.automatic) TextButton(onClick = { updates.dismiss(skip = true) }) { Text(t.skip) }
                TextButton(onClick = { updates.dismiss() }) { Text(if (updates.automatic) L.common.later else L.common.cancel) }
            }
        }
    )
}
