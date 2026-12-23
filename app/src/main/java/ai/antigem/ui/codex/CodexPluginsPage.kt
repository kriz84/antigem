package ai.antigem.ui.codex

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.codex.CodexChatBackend
import ai.antigem.data.agent.codex.CodexUnavailableException
import ai.antigem.data.agent.codex.CxPlugin
import ai.antigem.data.agent.codex.CxPluginData
import ai.antigem.data.agent.codex.CxPluginRequest
import ai.antigem.data.agent.codex.InvalidPluginList
import ai.antigem.data.agent.codex.parsePluginList
import ai.antigem.data.memory.MemoryPageTooLarge
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.str
import ai.antigem.ui.claude.ClaudeCard
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

private fun toast(msg: String, ok: Boolean = true) =
    AppToastHelper.showToast(msg, if (ok) ChatToastType.SUCCESS else ChatToastType.ERROR)

/** "method not found" from an older Codex: the plugin commands came with newer versions. */
private fun friendly(e: Throwable): String {
    val msg = e.message ?: L.codex.plugins.codexDidNotAnswer
    if (e is MemoryPageTooLarge) return L.codex.plugins.catalogTooLarge
    if (e is CodexUnavailableException && e.outdated) return L.codex.plugins.catalogBridge
    if (e is InvalidPluginList || msg == "invalid plugin catalog") return L.codex.plugins.catalogInvalid
    if (e is java.net.SocketTimeoutException || msg.contains("deadline exceeded")) return L.codex.plugins.catalogTimeout
    return if (msg.contains("method not found", ignoreCase = true) || msg.contains("unknown variant", ignoreCase = true))
        L.codex.plugins.thisCodexIsTooOldTo else msg
}

/**
 * Settings → Codex → Plugins: Codex' own plugin commands over its app-server (`plugin/list`, `plugin/install`,
 * `plugin/uninstall`, `marketplace/add|upgrade|remove`), the same as `codex plugin …`. A marketplace is a git
 * repository with a plugin catalog: Codex reads its own format and Claude Code's.
 */
@Composable
fun CodexPluginsPage(backend: CodexChatBackend) {
    val scope = rememberCoroutineScope()
    val target = ai.antigem.ui.settings.search.LocalSettingsSearchNav.current?.target
    var pending by remember { mutableStateOf<ai.antigem.ui.settings.PluginRemoval?>(null) }
    pending?.let { request ->
        ai.antigem.ui.settings.ConfirmToolRemoval(request.name, request.warning, { pending = null }) {
            pending = null
            request.remove()
        }
    }
    var tab by androidx.compose.runtime.saveable.rememberSaveable {
        mutableIntStateOf(when (target?.row) {
            "codex.plugins.discover" -> 1
            "codex.plugins.marketplaces", "codex.plugins.addAMarketplace" -> 2
            else -> 0
        })
    }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var marketSource by remember { mutableStateOf("") }
    ai.antigem.ui.settings.agents.AgentEditGuard(marketSource.isNotBlank()) { marketSource = "" }
    var addingMarket by remember { mutableStateOf(false) }
    val ops = remember { mutableStateMapOf<String, String>() } // plugin id / marketplace name → running action
    // Marketplaces tab: the marketplace whose plugins are shown under it, and the filter of that list
    var expandedMarket by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var marketQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var scrollToMarket by remember { mutableStateOf<String?>(null) }
    // a repository Codex couldn't add as a marketplace: (source, why) for the "Set up with AI" dialog
    var aiSetup by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var lastFailed by remember { mutableStateOf<Pair<String, String?>?>(null) }

    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    fun reload() { refresh++ }
    val request = when (tab) {
        0 -> CxPluginRequest("installed", page)
        1 -> CxPluginRequest("discover", page, query.trim())
        else -> CxPluginRequest("marketplaces", page, marketQuery.trim(), expandedMarket)
    }
    // Keep the search field and market headings mounted during a query change.
    // Results and errors, however, belong to exactly one tab and query.
    var data by remember(backend, tab) { mutableStateOf<CxPluginData?>(null) }
    var error by remember(backend, request, refresh) { mutableStateOf<String?>(null) }
    var loading by remember(backend, request, refresh) { mutableStateOf(true) }
    if (ai.antigem.ui.settings.LocalSettingsReady.current) LaunchedEffect(backend, request, refresh) {
        if (request.query.isNotEmpty() && request.page == 0) delay(250)
        val result = backend.client.pluginPage(request.params())
        coroutineContext.ensureActive()
        result.mapCatching(::parsePluginList)
            .onSuccess { data = it }
            .onFailure { error = friendly(it) }
        loading = false
    }

    fun run(key: String, action: String, method: String, params: JsonObject, done: (JsonElement) -> String) {
        ops[key] = action
        scope.launch {
            backend.client.rpc(method, params, timeoutMs = 300_000)
                .onSuccess {
                    toast(done(it))
                    reload()
                    // a plugin brings skills: the "/" menu reads them again
                    backend.refreshSkills()
                }
                .onFailure { toast(friendly(it), ok = false) }
            ops.remove(key)
        }
    }

    fun install(p: CxPlugin) = run(p.id, "install", "plugin/install", p.installParams()) { res ->
        val apps = (res as? JsonObject)?.a("appsNeedingAuth").orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        if (apps.isNotEmpty()) L.codex.plugins.titleInstalledStartANewChat2(p.title, apps.joinToString()) else L.codex.plugins.titleInstalledStartANewChat(p.title)
    }

    val tabs: @Composable () -> Unit = {
        ai.antigem.ui.settings.agents.AgentCard {
            ai.antigem.ui.settings.ToolTarget(ai.antigem.domain.model.AgentKind.CODEX, project = null)
            ai.antigem.ui.settings.PluginChoices(tab, { if (tab != it) { tab = it; page = 0 } },
                listOf(L.common.installed, L.codex.plugins.discover, L.codex.plugins.marketplaces),
                listOf(
                    Modifier.searchableSetting(SettingsSection.CODEX_PAGE, L.common.installed, page = "PLUGINS"),
                    Modifier.searchableSetting(SettingsSection.CODEX_PAGE, L.codex.plugins.discover, keywords = "catalog store search", page = "PLUGINS"),
                    Modifier.searchableSetting(SettingsSection.CODEX_PAGE, L.codex.plugins.marketplaces, page = "PLUGINS")
                )
            )
        }
    }
    Column(Modifier.fillMaxSize()) {
        val d = data
        if (d == null) {
            ai.antigem.ui.settings.agents.AgentColumn {
                tabs()
                ai.antigem.ui.settings.components.SettingsCardRow {
                    Column(Modifier.padding(16.dp)) {
                        if (error != null) {
                            Text(error!!, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = ::reload, enabled = !loading) { Text(L.common.tryAgain) }
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(L.codex.plugins.loadingPlugins, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        }
                    }
                }
            }
            return@Column
        }
        val ready = !loading && error == null
        val installed = if (ready && tab == 0) d.all.filter { it.installed } else emptyList()
        val results = if (ready && tab == 1) d.all.filterNot { it.installed } else emptyList()
        val listState = rememberLazyListState()
        fun changePage(next: Int) {
            page = next
            if (tab == 2) scrollToMarket = expandedMarket
            else scope.launch { listState.scrollToItem(0) }
        }
        LaunchedEffect(scrollToMarket, d, ready) {
            if (!ready) return@LaunchedEffect
            val name = scrollToMarket ?: return@LaunchedEffect
            val i = d.marketplaces.indexOfFirst { it.name == name }
            // before the marketplaces: the error lines, "about" and "add"; only the opened one has rows under it
            if (tab == 2 && i >= 0) listState.animateScrollToItem((if (error != null) 1 else 0) + d.loadErrors.size + 3 + i)
            scrollToMarket = null
        }
        ai.antigem.ui.settings.search.SearchList(
            state = listState, spacing = 12.dp,
            keyFor = { if (it.row == "codex.plugins.addAMarketplace") "add" else "tabs" }
        ) {
            item("tabs") { tabs() }
            if (error != null) item(key = "error") {
                Column {
                    Text(error.orEmpty(), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = ::reload) { Text(L.common.tryAgain) }
                }
            }
            d.loadErrors.forEachIndexed { i, e -> item(key = "le$i") { Text(e, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error) } }
            when (tab) {
                0 -> {
                    if (ready && installed.isEmpty()) item(key = "none") { Hint(L.codex.plugins.noPluginsInstalledFindSomeIn) }
                    if (ready && d.lastPage > 0) item("installed-pages") { PluginPager(d, ::changePage) }
                    items(installed.size, key = { "i_${installed[it].id}_$it" }) { i ->
                        val p = installed[i]
                        PluginCard(p, ops[p.id], onToggle = { on ->
                            // off: Codex keeps it installed but loads it in no chat (`[plugins."<id>"] enabled = false`)
                            ops[p.id] = "toggle"
                            scope.launch {
                                backend.setPluginEnabled(p.id, on)
                                    .onSuccess {
                                        toast(if (on) L.codex.plugins.titleTurnedOnStartANew(p.title) else L.codex.plugins.titleTurnedOffNewChatsWont(p.title))
                                        reload()
                                        backend.refreshSkills()
                                    }
                                    .onFailure { toast(friendly(it), ok = false) }
                                ops.remove(p.id)
                            }
                        }) {
                            OutlinedButton(onClick = {
                                pending = ai.antigem.ui.settings.PluginRemoval(p.title, L.settings.extensions.removeAgentPlugin(p.title)) { run(p.id, "uninstall", "plugin/uninstall", buildJsonObject { put("pluginId", p.id) }) { L.settings.targets.uninstalled(p.title) } }
                            }, enabled = ops[p.id] == null) { Text(L.common.uninstall, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                1 -> {
                    item(key = "search") { ai.antigem.ui.settings.agents.AgentCard {
                        OutlinedTextField(query, { query = it; page = 0 }, singleLine = true, placeholder = { Text(L.codex.plugins.searchAvailablecountPlugins(d.total)) }, modifier = Modifier.fillMaxWidth())
                    } }
                    if (ready) item(key = "count") { PluginPager(d, ::changePage) }
                    items(results.size, key = { "a_" + results[it].id }) { i ->
                        val p = results[i]
                        PluginCard(p, ops[p.id]) {
                            Button(onClick = { install(p) }, enabled = ops[p.id] == null, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                                Text(L.common.install, fontSize = 12.sp)
                            }
                        }
                    }
                }
                else -> {
                    item(key = "about") {
                        Hint(L.codex.plugins.aMarketplaceIsAGitRepository)
                    }
                    item(key = "add") {
                        ClaudeCard(Modifier.searchableSetting(
                            SettingsSection.CODEX_PAGE, L.codex.plugins.addAMarketplace, hint = L.codex.plugins.githubOwnerRepoOwnerRepoBranch,
                            keywords = "plugin catalog repository", page = "PLUGINS"
                        )) {
                            Text(L.codex.plugins.addAMarketplace, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Hint(L.codex.plugins.githubOwnerRepoOwnerRepoBranch)
                            lastFailed?.let { failed ->
                                ai.antigem.ui.settings.SetupWithAiLink(MaterialTheme.colorScheme.primary) { aiSetup = failed }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(marketSource, { marketSource = it.trim() }, singleLine = true, placeholder = { Text(L.settings.targets.repo) }, modifier = Modifier.weight(1f), enabled = !addingMarket)
                                Spacer(Modifier.width(8.dp))
                                Button(onClick = {
                                    addingMarket = true
                                    scope.launch {
                                        backend.client.rpc("marketplace/add", buildJsonObject { put("source", marketSource) }, timeoutMs = 300_000)
                                            .onSuccess { res ->
                                                val o = res as? JsonObject
                                                val name = o.str("marketplaceName") ?: marketSource
                                                toast(if (o.bool("alreadyAdded") == true) L.codex.plugins.nameWasAlreadyAdded(name) else L.codex.plugins.addedNamePickItsPluginsBelow(name))
                                                marketSource = ""
                                                reload()
                                                // open it with its plugins, so they can be installed right here
                                                expandedMarket = name
                                                page = 0
                                                marketQuery = ""
                                                scrollToMarket = name
                                                lastFailed = null
                                            }
                                            .onFailure {
                                                toast(friendly(it), ok = false)
                                                aiSetup = marketSource to friendly(it)
                                                lastFailed = aiSetup
                                            }
                                        addingMarket = false
                                    }
                                }, enabled = marketSource.isNotBlank() && !addingMarket, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                                    if (addingMarket) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text(L.common.add)
                                }
                            }
                        }
                    }
                    d.marketplaces.forEach { m ->
                        val open = expandedMarket == m.name
                        item(key = "m_" + m.name) {
                            val op = ops["m:" + m.name]
                            // Codex' own catalog (cached under .tmp/plugins) can't be removed
                            val builtIn = m.path?.contains("/.tmp/plugins/") == true
                            ClaudeCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        Modifier.weight(1f).clickable { expandedMarket = if (open) null else m.name; marketQuery = ""; page = 0 },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(m.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                            Hint(L.settings.targets.plugins(m.count) + (if (builtIn) L.codex.plugins.builtIntoCodex else "") + (if (m.title != m.name) " · ${m.name}" else ""))
                                        }
                                        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) L.codex.plugins.hidePlugins else L.codex.plugins.showPlugins)
                                    }
                                    if (op != null) Progress(op)
                                    else {
                                        IconButton(onClick = {
                                            run("m:" + m.name, "update", "marketplace/upgrade", buildJsonObject { put("marketplaceName", m.name) }) { res ->
                                                val errs = (res as? JsonObject)?.a("errors").orEmpty().mapNotNull { (it as? JsonObject)?.str("message") }
                                                if (errs.isEmpty()) L.codex.plugins.titleIsUpToDate(m.title) else "${m.title}: ${errs.first()}"
                                            }
                                        }) { Icon(Icons.Outlined.Refresh, L.codex.plugins.updateCatalog) }
                                        if (!builtIn) IconButton(onClick = {
                                            pending = ai.antigem.ui.settings.PluginRemoval(m.title, L.settings.extensions.removeMarket(m.title)) { run("m:" + m.name, "remove", "marketplace/remove", buildJsonObject { put("marketplaceName", m.name) }) { L.settings.targets.removed(m.title) } }
                                        }) { Icon(Icons.Outlined.Delete, L.common.remove, tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)) }
                                    }
                                }
                            }
                        }
                        if (open) {
                            // its plugins, to install right here (the same as from Discover)
                            if (m.count > 8 || marketQuery.isNotEmpty()) item(key = "mq_" + m.name) {
                                OutlinedTextField(marketQuery, { marketQuery = it; page = 0 }, singleLine = true, placeholder = { Text(L.codex.plugins.searchPluginscountPluginsInTitle(m.count, m.title)) },
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp))
                            }
                            val shown = if (ready) m.plugins else emptyList()
                            if (ready && m.count == 0) item(key = "me_" + m.name) {
                                Column(Modifier.padding(start = 12.dp)) { Hint(L.codex.plugins.noPluginsInThisMarketplaceYet) }
                            }
                            if (ready && m.count > 0) item("market-pages") { PluginPager(d, ::changePage) }
                            items(shown.size, key = { "mp_" + m.name + "_" + shown[it].id }) { j ->
                                val p = shown[j]
                                Column(Modifier.padding(start = 12.dp)) {
                                    PluginCard(p, ops[p.id]) {
                                        if (!p.installed) Button(onClick = { install(p) }, enabled = ops[p.id] == null, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                                            Text(L.common.install, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            if (ready && d.lastPage > 0) item("market-bottom") { PluginPager(d, ::changePage) }
                        }
                    }
                }
            }
            if (loading) item("loading") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Hint(L.codex.plugins.loadingPlugins)
                }
            }
            if (ready && tab != 2 && d.lastPage > 0) item("bottom") { PluginPager(d, ::changePage) }
            item(key = "foot") { Hint(L.codex.plugins.pluginsAreLoadedWhenAChat) }
        }
    }
    aiSetup?.let { (src, why) ->
        ai.antigem.ui.settings.SetupWithAiDialog(src, ai.antigem.domain.model.AgentKind.CODEX, why, ai.antigem.ui.settings.RepoSetupKind.PLUGINS) { aiSetup = null }
    }
}

@Composable
private fun PluginPager(data: CxPluginData, change: (Int) -> Unit) {
    if (data.matched == 0) return Hint(L.codex.plugins.noMatches)
    if (data.lastPage == 0) return Hint(L.settings.targets.plugins(data.matched))
    val start = data.page * data.pageSize
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { change(data.page - 1) }, enabled = data.page > 0) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, L.codex.plugins.previousPage)
        }
        Text("${start + 1}–${minOf(start + data.pageSize, data.matched)} / ${data.matched}",
            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 13.sp)
        IconButton(onClick = { change(data.page + 1) }, enabled = data.page < data.lastPage) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, L.codex.plugins.nextPage)
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
}

@Composable
private fun Progress(action: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(
            when (action) {
                "install" -> L.common.installing
                "uninstall", "remove" -> L.common.removing
                "update" -> L.common.updating
                else -> L.common.working
            },
            fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun PluginCard(p: CxPlugin, op: String?, onToggle: ((Boolean) -> Unit)? = null, action: @Composable () -> Unit) {
    ClaudeCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                Hint(listOfNotNull(p.version?.let { "v$it" }, p.category, p.marketplace, if (p.installed && !p.enabled) L.common.disabled else null).joinToString(" · "))
            }
            if (op != null) Progress(op)
            else if (p.installed && onToggle != null) Switch(
                checked = p.enabled, onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                // TalkBack: which one this turns on or off
                modifier = Modifier.semantics { contentDescription = p.title }
            )
            else if (p.installed) Text(L.common.installed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        if (p.description.isNotBlank()) Text(p.description, fontSize = 11.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
        if (op == null) Row(Modifier.padding(top = 6.dp)) { action() }
    }
}
