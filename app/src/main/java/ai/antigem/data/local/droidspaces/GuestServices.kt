package ai.antigem.data.local.droidspaces

import ai.antigem.data.ide.RunCommand

internal enum class ServiceFilter { ALL, RUNNING, FAILED, ENABLED, DISABLED, STATIC, MASKED }
internal enum class ServiceAction(val verb: String) {
    START("start"), STOP("stop"), RESTART("restart"), RELOAD("reload"),
    ENABLE("enable"), DISABLE("disable"), RESET_FAILED("reset-failed"),
    MASK("mask"), UNMASK("unmask"), JOURNAL("journalctl")
}

/** File state (boot policy) and runtime state are independent, including for active oneshot units. */
internal data class ServiceUnit(
    val name: String,
    val file: String,
    val load: String = "",
    val active: String = "",
    val sub: String = "",
    val description: String = ""
) {
    init {
        require(validName(name))
        require(listOf(file, load, active, sub).all { state.matches(it) })
    }

    val template get() = name.endsWith("@.service")
    val masked get() = file == "masked" || file == "masked-runtime" || load == "masked"
    val failed get() = active == "failed" || load in setOf("error", "bad-setting")
    val running get() = active == "active" && sub == "running"
    val enabled get() = file == "enabled" || file == "enabled-runtime"
    val static get() = file in setOf("static", "indirect", "generated", "transient")
    val shortName get() = name.removeSuffix(".service")

    fun matches(filter: ServiceFilter, query: String = ""): Boolean =
        (name.contains(query, ignoreCase = true) || description.contains(query, ignoreCase = true)) &&
            when (filter) {
                ServiceFilter.ALL -> true
                ServiceFilter.RUNNING -> running
                ServiceFilter.FAILED -> failed
                ServiceFilter.ENABLED -> enabled
                ServiceFilter.DISABLED -> file == "disabled"
                ServiceFilter.STATIC -> static
                ServiceFilter.MASKED -> masked
            }

    companion object {
        private val namePattern = Regex("[A-Za-z0-9_:][A-Za-z0-9_@:.+-]*\\.service")
        private val state = Regex("[a-z0-9-]{0,40}")
        fun validName(name: String) = name.length <= 255 && namePattern.matches(name)

        private val spaces = Regex("\\s+")
        private fun clean(value: String) = value.filterNot {
            it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
        }.take(512)

        fun inventory(output: String): List<ServiceUnit> {
            val files = linkedMapOf<String, ServiceUnit>()
            val aliases = mutableSetOf<String>()
            val lines = output.trimEnd().lines()
            val split = lines.indexOf("AG-LOADED")
            require(split >= 0 && lines.last() == "AG-END")
            for (line in lines.take(split)) {
                val parts = line.trim().split(spaces, limit = 3)
                if (parts.size < 2 || !validName(parts[0]) || !state.matches(parts[1])) continue
                if (parts[1] == "alias") aliases += parts[0]
                else files[parts[0]] = ServiceUnit(parts[0], parts[1])
            }
            for (line in lines.subList(split + 1, lines.lastIndex)) {
                val row = line.trim().split(spaces, limit = 5)
                if (row.size < 4 || !validName(row[0]) || row[0] in aliases ||
                    row[1] == "not-found" || row.subList(1, 4).any { !state.matches(it) }) continue
                val unit = files[row[0]] ?: ServiceUnit(row[0], "")
                files[unit.name] = unit.copy(load = row[1], active = row[2], sub = row[3],
                    description = clean(row.getOrNull(4).orEmpty()).takeUnless { it == unit.name }.orEmpty())
            }
            return files.values.sortedWith(compareByDescending<ServiceUnit> { it.failed }
                .thenByDescending { it.running }.thenBy { it.name.lowercase() })
        }

        fun inspect(name: String, output: String): ServiceInfo {
            require(validName(name))
            val properties = buildMap {
                output.lineSequence().forEach { line ->
                    if ('=' in line) {
                        val key = line.substringBefore('=')
                        if (key in keysToRead) {
                            require(!containsKey(key))
                            put(key, clean(line.substringAfter('=')))
                        }
                    }
                }
            }
            if (properties["Id"] != name || properties["LoadState"].isNullOrBlank() ||
                properties["LoadState"] == "not-found" || properties["ActiveState"].isNullOrBlank())
                throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
            val unit = ServiceUnit(name, properties["UnitFileState"].orEmpty(), properties.getValue("LoadState"),
                properties.getValue("ActiveState"), properties["SubState"].orEmpty(), properties["Description"].orEmpty())
            return ServiceInfo(unit, properties)
        }

        val keysToRead = listOf("Id", "Description", "LoadState", "ActiveState", "SubState", "UnitFileState",
            "FragmentPath", "CanStart", "CanStop", "CanReload", "RefuseManualStart", "RefuseManualStop",
            "Result", "MainPID", "Restart", "ActiveEnterTimestamp", "MemoryCurrent", "Requires", "Wants", "TriggeredBy")
    }
}

internal data class ServiceInfo(val unit: ServiceUnit, val properties: Map<String, String>) {
    fun permits(action: ServiceAction): Boolean {
        if (unit.template) return false
        if (action == ServiceAction.JOURNAL) return true
        if (unit.masked) return action == ServiceAction.UNMASK && unit.file in setOf("masked", "masked-runtime")
        if (unit.load != "loaded") return false
        val up = unit.active == "active"
        val down = unit.active == "inactive" || unit.active == "failed"
        val start = properties["CanStart"] == "yes" && properties["RefuseManualStart"] != "yes"
        val stop = properties["CanStop"] == "yes" && properties["RefuseManualStop"] != "yes"
        return when (action) {
            ServiceAction.START -> down && start
            ServiceAction.STOP -> up && stop
            ServiceAction.RESTART -> up && start && stop
            ServiceAction.RELOAD -> up && properties["CanReload"] == "yes"
            ServiceAction.ENABLE -> unit.file == "disabled"
            ServiceAction.DISABLE -> unit.file == "enabled"
            ServiceAction.RESET_FAILED -> unit.active == "failed"
            // Never replace a local unit or implicitly stop a running service.
            ServiceAction.MASK -> down && unit.file in setOf("disabled", "static") &&
                listOf("/lib/systemd/system/", "/usr/lib/systemd/system/").any {
                    properties["FragmentPath"] == it + unit.name
                }
            else -> false
        }
    }
}

/** Fixed commands only. Neither journal text nor a password ever enters the inventory transport. */
internal class GuestServices(
    val details: Droidspaces.Details,
    val share: ProjectsShare,
    private val execute: suspend (String, Long) -> String = ::rootCommand
) {
    val guest = details.container
    val user = requireNotNull(Droidspaces.setupAccount(details, share))
    private val host = Droidspaces.workspaceGuard(guest, share) + "${Droidspaces.guard(guest)}; " +
        "exec ${Droidspaces.named(guest)} --user=${user.name} run -- "
    private val identity = $$"""
        set -eu
        export LC_ALL=C SYSTEMD_COLORS=0 SYSTEMD_URLIFY=0 PATH=/usr/sbin:/usr/bin:/sbin:/bin
        [ "$(id -u)" = '$${user.uid}' ] && [ "$(id -un)" = '$${user.name}' ] &&
            [ "$(cat /proc/1/comm)" = systemd ] && [ -d /run/systemd/system ] || exit 45
        cd /
    """.trimIndent() + "\n"

    private fun readCommand(script: String) = host + "/bin/sh -c " + RunCommand.quote(identity + script)

    fun listCommand() = readCommand("""
        /usr/bin/systemctl --no-pager --plain --no-legend --full list-unit-files --type=service
        echo AG-LOADED
        /usr/bin/systemctl --no-pager --plain --no-legend --full list-units --all --type=service
        echo AG-END
    """.trimIndent())

    fun infoCommand(name: String): String {
        require(ServiceUnit.validName(name))
        return readCommand("exec /usr/bin/systemctl --no-pager show --all " +
            "--property=${ServiceUnit.keysToRead.joinToString(",")} -- $name")
    }

    suspend fun list() = ServiceUnit.inventory(execute(listCommand(), 20_000))

    suspend fun inspect(row: ServiceUnit) = if (row.template) ServiceInfo(row, emptyMap())
        else ServiceUnit.inspect(row.name, execute(infoCommand(row.name), 15_000))

    suspend fun prepare(snapshot: ServiceInfo, action: ServiceAction, lines: Int): Array<String> {
        val current = inspect(snapshot.unit)
        if (current.unit != snapshot.unit || !current.permits(action) ||
            snapshot.properties["FragmentPath"] != current.properties["FragmentPath"])
            throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
        return terminalArgs(current, action, lines)
    }

    fun terminalArgs(info: ServiceInfo, action: ServiceAction, lines: Int): Array<String> {
        require(info.permits(action))
        require(lines in journalSizes)
        val unit = info.unit
        val operation = if (action == ServiceAction.JOURNAL) {
            "/usr/bin/journalctl --no-pager --boot=0 --output=short-iso --lines=$lines --unit=${unit.name}"
        } else {
            val runtime = if (action == ServiceAction.UNMASK && unit.file == "masked-runtime") "--runtime " else ""
            "/usr/bin/systemctl --no-pager --no-ask-password $runtime${action.verb} -- ${unit.name}"
        }
        // Check the state again inside the selected guest, before prompting for its password.
        val verify = if (action == ServiceAction.JOURNAL) "" else buildString {
            appendLine("state=$(/usr/bin/systemctl --no-pager show --all --property=Id,LoadState,ActiveState,SubState,UnitFileState -- ${unit.name})")
            for (field in listOf("Id=${unit.name}", "LoadState=${unit.load}", "ActiveState=${unit.active}",
                "SubState=${unit.sub}", "UnitFileState=${unit.file}"))
                appendLine("printf '%s\\n' \"\$state\" | grep -Fxq '$field' || exit 45")
        }
        val login = identity + "test -t 0 && test -t 1 || exit 45\n" + verify +
            "export SHELL=/bin/sh\nexec /usr/bin/script -qec 'exec /usr/bin/sudo -k -- $operation' /dev/null"
        val remote = "/bin/sh -c " + RunCommand.quote(login)
        require(remote.toByteArray().size < 4096)
        return arrayOf("sh", "-c", "exec su -c " + RunCommand.quote(host + RunCommand.quote(remote)))
    }

    companion object {
        val journalSizes = listOf(25, 100, 250)
    }
}
