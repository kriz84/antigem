package ai.antigem.domain.updates

import ai.antigem.domain.model.AgentKind

object AgentUpdates {
    const val DEFAULT_ENABLED = true
    const val DEFAULT_DAYS = 30
    const val START_DELAY = 120_000L
    const val DAY = 86_400_000L
    // Updating agy can restart the entire bridge.
    val order = listOf(AgentKind.CLAUDE, AgentKind.CODEX, AgentKind.OPENCODE, AgentKind.DSH, AgentKind.AGY)

    fun due(now: Long, last: Long, days: Int): Boolean =
        last <= 0 || last > now || now - last >= days.coerceIn(1, 365) * DAY

    fun shouldOffer(result: Result, automatic: Boolean, skipped: String?): Boolean =
        result.state == State.AVAILABLE && (!automatic || result.latest != skipped)

    enum class State { ABSENT, EXTERNAL, FAILED, CACHED, CURRENT, AVAILABLE, CHANGED, OLD_BRIDGE, UPDATING, UPDATED, UPDATE_FAILED }
    data class Result(val state: State, val current: String = "", val latest: String = "")

    fun release(state: String, installed: String = "", candidate: String = ""): Result {
        val current = installed.removePrefix("v")
        val latest = candidate.removePrefix("v")
        return when (state) {
            "old_bridge" -> Result(State.OLD_BRIDGE)
            "absent" -> Result(State.ABSENT)
            "external" -> Result(State.EXTERNAL)
            "cached" -> Result(State.CACHED, current)
            // APT versions use dpkg ordering, compared by the bridge.
            "package_update" -> if (current.isBlank() || latest.isBlank() || current == latest) {
                Result(State.FAILED)
            } else Result(State.AVAILABLE, current, latest)
            "versions" -> {
                val from = version(current) ?: return Result(State.FAILED)
                val to = version(latest) ?: return Result(State.FAILED)
                val different = from.indices.firstOrNull { from[it] != to[it] }
                val newer = different != null && to[different] > from[different]
                Result(if (newer) State.AVAILABLE else State.CURRENT, current, latest)
            }
            else -> Result(State.FAILED)
        }
    }

    // The supported feeds use numeric releases and numbered alpha/beta/rc builds.
    private val pattern = Regex("""(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.?(\d+))?(?:\+[A-Za-z0-9.-]+)?""")
    private fun version(text: String): List<Int>? {
        val parts = pattern.matchEntire(text)?.groupValues ?: return null
        val stage = listOf("alpha", "beta", "rc", "").indexOf(parts[4])
        return (1..3).map { parts[it].toIntOrNull() ?: return null } +
            stage + (parts[5].ifEmpty { "0" }.toIntOrNull() ?: return null)
    }
}
