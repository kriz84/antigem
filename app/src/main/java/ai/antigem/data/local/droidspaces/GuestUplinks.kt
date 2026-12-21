package ai.antigem.data.local.droidspaces

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Default routes reported by Android, independent of the current workspace or guest. */
@Serializable
internal data class UplinkRoute(val name: String, val ipv4: Boolean, val ipv6: Boolean) {
    val families get() = listOfNotNull("IPv4".takeIf { ipv4 }, "IPv6".takeIf { ipv6 }).joinToString(" · ")
}

@Serializable
internal data class UplinkRoutes(val routes: List<UplinkRoute>, val partial: Boolean = false)

internal suspend fun readUplinkRoutes(context: Context): UplinkRoutes = withGuestTool(context.applicationContext) { setup ->
    Json.decodeFromString(rootCommand(setup + "\"\$tool\" uplinks", 15_000))
}

/** Keep these limits and name characters aligned with guestctl/uplinks.go. */
internal object Uplinks {
    const val maximum = 32
    private val pattern = Regex("[a-zA-Z0-9._?*-]{1,15}")
    fun validName(value: String) = value != "." && value != ".." && pattern.matches(value)
    fun valid(names: List<String>) = names.size <= maximum && names.all(::validName) &&
        names.distinct().size == names.size

    fun move(names: List<String>, index: Int, by: Int): List<String> {
        val target = index + by
        if (target !in names.indices || index !in names.indices) return names
        return names.toMutableList().apply { add(target, removeAt(index)) }
    }

    // Display matching routes only. The engine checks link state and routing
    // tables itself. Do not treat the first match as the guest's active link.
    fun matches(glob: String, name: String): Boolean {
        var i = 0
        var j = 0
        var star = -1
        var restart = 0
        while (j < name.length) {
            when {
                glob.getOrNull(i) == '*' -> {
                    star = i++
                    restart = j
                }
                glob.getOrNull(i) == '?' || glob.getOrNull(i) == name[j] -> {
                    i++
                    j++
                }
                star >= 0 -> {
                    i = star + 1
                    j = ++restart
                }
                else -> return false
            }
        }
        return glob.drop(i).all { it == '*' }
    }
}
