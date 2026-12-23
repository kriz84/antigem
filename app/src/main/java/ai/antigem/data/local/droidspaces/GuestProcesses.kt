package ai.antigem.data.local.droidspaces

import kotlinx.serialization.json.*

/** Snapshot produced by guestctl. A process name is display text only. */
internal class GuestProcesses private constructor(
    val guest: Droidspaces.Container,
    val entries: List<Entry>,
    val complete: Boolean,
    private val revision: String
) {
    data class Entry(val pid: Int, val name: String) {
        init {
            require(pid > 0 && name.isNotBlank() && name.length <= 32 && name.all { it in ' '..'~' })
        }

        fun matches(query: String) = name.contains(query, ignoreCase = true) || pid.toString().contains(query)
    }

    // PID 1 is always present, even in an otherwise idle guest.
    val needsConfirmation get() = !complete || entries.size > 1

    fun recheck(container: Droidspaces.Container): String {
        if (guest != container) throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
        return "${query(container)} '$revision' || exit \$?; "
    }

    companion object {
        fun query(container: Droidspaces.Container) =
            "\"\$tool\" processes '${container.name}' ${requireNotNull(container.pid)}"

        fun parse(guest: Droidspaces.Container, output: String): GuestProcesses {
            val data = Json.parseToJsonElement(output).jsonObject
            if (guest.pid == null || data["name"]?.jsonPrimitive?.content != guest.name ||
                data["pid"]?.jsonPrimitive?.intOrNull != guest.pid)
                throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
            val revision = data.getValue("revision").jsonPrimitive.content
            require(revision.matches(Regex("[a-f0-9]{64}")))
            val complete = data.getValue("complete").jsonPrimitive.boolean
            val rows = data.getValue("processes").jsonArray
            require(rows.size <= 1024)
            val entries = mutableListOf(Entry(1, data.getValue("init").jsonPrimitive.content))
            rows.forEach {
                val row = it.jsonObject
                val pid = row.getValue("pid").jsonPrimitive.int
                val name = row.getValue("name").jsonPrimitive.content
                require(pid > entries.last().pid)
                entries += Entry(pid, name)
            }
            return GuestProcesses(guest, entries, complete, revision)
        }
    }
}
