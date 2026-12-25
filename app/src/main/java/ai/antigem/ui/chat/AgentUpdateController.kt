package ai.antigem.ui.chat

import android.app.Application
import android.content.Context
import android.os.SystemClock
import ai.antigem.data.context.GlobalContext
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import ai.antigem.data.remote.BridgeInfo
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.updates.AgentUpdates
import ai.antigem.domain.updates.AgentUpdates.Result
import ai.antigem.domain.updates.AgentUpdates.State
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** One owner for all windows and the startup prompt. Only the resumed activity runs the timer. */
internal class AgentUpdateController(
    private val app: Application, private val vm: ChatViewModel, private val scope: CoroutineScope
) {
    private val prefs = app.getSharedPreferences("agent_update_checks", Context.MODE_PRIVATE)
    private val start = SystemClock.elapsedRealtime()
    private val auth = vm.authPreferences
    private data class Target(val key: String, val base: String, val name: String)
    private var target by mutableStateOf<Target?>(null)
    val location get() = target?.name.orEmpty()
    val environmentKey get() = target?.key
    val ready get() = target != null && vm.isBridgeOnline.value == true && AuthPreferences.pcOverride == null
    var enabled by mutableStateOf(AgentUpdates.DEFAULT_ENABLED)
        private set
    var days by mutableIntStateOf(AgentUpdates.DEFAULT_DAYS)
        private set
    var included by mutableStateOf(emptySet<AgentKind>())
        private set
    var last by mutableLongStateOf(0L)
        private set
    val results = mutableStateMapOf<AgentKind, Result>()
    var checking by mutableStateOf(emptySet<AgentKind>())
        private set
    var installing by mutableStateOf<AgentKind?>(null)
        private set
    val busy get() = checking.isNotEmpty() || installing != null
    var offers by mutableStateOf(emptyList<AgentKind>())
        private set
    var automatic by mutableStateOf(false)
        private set
    var report by mutableStateOf(emptyList<AgentKind>())
        private set

    private suspend fun currentTarget(): Target? {
        if (AuthPreferences.pcOverride != null) return null
        val base = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
        val place = GlobalContext.runPlace
        val (id, name) = when (place) {
            GlobalContext.RunPlace.PC -> return null
            GlobalContext.RunPlace.ANTIGEM -> "termux" to "Termux"
            GlobalContext.RunPlace.CHROOT -> {
                val root = ChrootManager.activeInstallNow() ?: return null
                "chroot/${root.path}/${root.user}" to root.name
            }
            GlobalContext.RunPlace.SERVER -> {
                val host = auth.termuxSshHost.first()
                val identity = "${auth.termuxSshUser.first()}@$host:${auth.termuxSshPort.first()}"
                "remote/$identity/$base" to (if (AuthPreferences.currentRemoteTunnel) host else android.net.Uri.parse(base).host.orEmpty())
            }
        }
        return Target(UUID.nameUUIDFromBytes(id.toByteArray()).toString(), base, name)
    }

    private fun parse(raw: JSONObject) = AgentUpdates.release(
        raw.optString("state"), raw.optString("current"), raw.optString("latest")
    )

    suspend fun bind() {
        val next = currentTarget()
        if (next == target) return
        target = next
        results.clear()
        offers = emptyList()
        report = emptyList()
        val k = next?.key
        enabled = k != null && prefs.getBoolean("$k.enabled", AgentUpdates.DEFAULT_ENABLED)
        days = prefs.getInt("$k.days", AgentUpdates.DEFAULT_DAYS)
        last = prefs.getLong("$k.last", 0L)
        included = AgentUpdates.order.filter { prefs.getBoolean("$k.$it", true) }.toSet()
        for (agent in AgentUpdates.order) {
            val raw = prefs.getString("$k.result.$agent", null) ?: continue
            runCatching { parse(JSONObject(raw)) }.getOrNull()?.let { results[agent] = it }
        }
    }

    fun configure(on: Boolean = enabled, interval: Int = days, agents: Set<AgentKind> = included) {
        val k = target?.key ?: return
        if (interval !in 1..365) return
        enabled = on
        days = interval
        included = agents
        if (!on && automatic) offers = emptyList()
        val edit = prefs.edit().putBoolean("$k.enabled", on).putInt("$k.days", interval)
        for (agent in AgentUpdates.order) edit.putBoolean("$k.$agent", agent in agents)
        edit.apply()
    }

    suspend fun schedule() {
        delay((AgentUpdates.START_DELAY - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0))
        while (currentCoroutineContext().isActive) {
            if (enabled && ready && included.isNotEmpty() && !busy && offers.isEmpty() && report.isEmpty() &&
                AgentUpdates.due(System.currentTimeMillis(), last, days) &&
                vm.observeActiveWork().first().ids.isEmpty()) {
                check(included, auto = true)
            }
            delay(60_000)
        }
    }

    private suspend fun fetch(where: Target, agent: AgentKind): JSONObject {
        val request = runCatching {
            Request.Builder().url("${where.base}/api/agent-updates/${agent.name.lowercase()}").build()
        }.getOrElse { return JSONObject().put("state", "failed") }
        val call = AgyBridgeService.instance.client.newCall(request)
        call.timeout().timeout(40, TimeUnit.SECONDS)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(JSONObject().put("state", "failed"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val data = runCatching {
                        response.use {
                            when {
                                it.code == 404 -> JSONObject().put("state", "old_bridge")
                                !it.isSuccessful -> JSONObject().put("state", "failed")
                                else -> JSONObject(it.body?.string().orEmpty())
                            }
                        }
                    }.getOrElse { JSONObject().put("state", "failed") }
                    continuation.resume(data)
                }
            })
        }
    }

    suspend fun check(requested: Set<AgentKind>, auto: Boolean = false, single: Boolean = false) {
        val where = target ?: return
        if (where != currentTarget()) {
            bind()
            return
        }
        if (busy || !ready || (auto && !enabled)) return
        val agents = AgentUpdates.order.filter { it in requested && it in vm.enabledAgents.value }
        if (agents.isEmpty()) return
        checking = agents.toSet()
        try {
            val found = mutableListOf<AgentKind>()
            for (agent in agents) {
                if (auto && agent !in included) continue
                if (!ready || where != currentTarget() || (auto && !enabled)) return
                val raw = fetch(where, agent)
                if (where != currentTarget() || where != target || (auto && !enabled)) return
                val result = parse(raw)
                results[agent] = result
                prefs.edit().putString("${where.key}.result.$agent", raw.toString()).apply()
                val skipped = prefs.getString("${where.key}.skip.$agent", null)
                if (AgentUpdates.shouldOffer(result, auto, skipped)) found += agent
            }
            if (!single) {
                last = System.currentTimeMillis()
                prefs.edit().putLong("${where.key}.last", last).apply()
                automatic = auto
                offers = found
            }
        } finally {
            checking = emptySet()
        }
    }

    fun dismiss(skip: Boolean = false) {
        if (skip) {
            val edit = prefs.edit()
            for (a in offers) edit.putString("${target?.key}.skip.$a", results[a]?.latest)
            edit.apply()
        }
        offers = emptyList()
        report = emptyList()
    }

    fun review(agent: AgentKind) {
        automatic = false
        offers = listOf(agent)
    }

    private fun job(a: AgentKind): Pair<Any?, Boolean> = when (a) {
        AgentKind.CLAUDE -> vm.claudeConfig.cliJob.value.let { it to (it?.exit_code == 0) }
        AgentKind.OPENCODE -> vm.openCodeBackend.cliJob.value.let { it to (it?.exit_code == 0) }
        AgentKind.CODEX -> vm.codexBackend.cliJob.value.let { it to (it?.exit_code == 0) }
        AgentKind.DSH -> vm.dshBackend.cliJob.value.let { it to (it?.exit_code == 0) }
        AgentKind.AGY -> BridgeInfo.job.value.let { it to (it?.exitCode == 0) }
        AgentKind.LOCAL -> null to false
    }

    fun install(selected: Set<AgentKind>) {
        val where = target ?: return
        if (busy || !ready) return
        val queue = offers.filter { it in selected && results[it]?.state == State.AVAILABLE }
        if (queue.isEmpty()) return
        offers = emptyList()
        report = queue
        installing = queue.first()
        scope.launch {
            try {
                for (agent in queue) {
                    installing = agent
                    if (!ready || where != target || where != currentTarget() || agent !in vm.enabledAgents.value) break
                    val original = results.getValue(agent)
                    // Cached offers can outlive a reinstall or a release change. Ask for
                    // another review if either version has changed since the user chose it.
                    val fresh = parse(fetch(where, agent))
                    if (!ready || where != target || where != currentTarget()) break
                    prefs.edit().remove("${where.key}.result.$agent").apply()
                    if (original != fresh) {
                        results[agent] = if (fresh.state == State.AVAILABLE) Result(State.CHANGED) else fresh
                        continue
                    }
                    if (vm.observeActiveWork().first().ids.isNotEmpty() || where != currentTarget()) break
                    val before = job(agent).first
                    results[agent] = original.copy(state = State.UPDATING)
                    val task = when (agent) {
                        AgentKind.CLAUDE -> vm.claudeConfig.startCliJob("update")
                        AgentKind.OPENCODE -> vm.openCodeBackend.startCliJob("update")
                        AgentKind.CODEX -> vm.codexBackend.startCliJob("update")
                        AgentKind.DSH -> vm.dshBackend.startCliJob("update")
                        AgentKind.AGY -> BridgeInfo.updateAgy(app)
                        AgentKind.LOCAL -> error("No CLI")
                    }
                    val finished = withTimeoutOrNull(900_000) { task.join(); true } == true
                    if (where != currentTarget() || target != where) break
                    val (after, success) = job(agent)
                    val ok = finished && after !== before && success
                    results[agent] = original.copy(state = if (ok) State.UPDATED else State.UPDATE_FAILED)
                    if (!finished || after === before || task.isCancelled) break
                }
            } finally {
                installing = null
            }
        }
    }
}
