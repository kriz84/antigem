package ai.antigem.data.local.droidspaces

import ai.antigem.data.ide.RunCommand
import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class GuestSettings(
    val hostname: String, val dns: String, val memoryMiB: Long, val shares: List<String>,
    val network: String = "nat", val disableIpv6: Boolean = false,
    val natIp: String = "", val forwards: List<PortForward> = emptyList(),
    val limits: ResourceLimits = ResourceLimits(), val mounts: List<GuestMount> = emptyList(),
    val upstreams: List<String> = emptyList(), val gateway: String = ""
) {
    val routerSafe get() = network == "nat" && gateway.isEmpty() && forwards.isEmpty() &&
        shares.isEmpty() && mounts.isEmpty()
    val hasIPv6Forwards get() = forwards.any { it.ipv6 }

    fun withNetwork(mode: String, state: GuestOptions): GuestSettings {
        val gatewayName = if (mode == "gateway")
            state.settings.gateway.takeIf { it in state.routers } ?: state.routers.singleOrNull().orEmpty() else ""
        return copy(network = mode, gateway = gatewayName,
            dns = if (mode == "gateway") "" else state.settings.dns,
            natIp = if (mode == "nat") state.settings.natIp else "",
            disableIpv6 = disableIpv6 || mode == "nat" && !state.hasIpv6)
    }

    fun withMemory(value: Long) = copy(memoryMiB = value,
        limits = if (value == 0L) limits.copy(allowSwap = false) else limits)

    fun withFolder(folder: String, enabled: Boolean): GuestSettings {
        require(folder in folders)
        val next = when {
            !enabled -> shares - folder
            folder == "sdcard" -> listOf(folder)
            else -> (shares - "sdcard" + folder).distinct()
        }
        return copy(shares = next)
    }

    fun valid(initial: GuestOptions): Boolean =
        host.matches(hostname) && validDns(dns) &&
            (!initial.router || routerSafe && initial.isolated) &&
            (if (network == "gateway") initial.hasBridge && gateway in initial.routers &&
                GuestSystem.validName(gateway) && dns.isEmpty() else network in listOf("nat", "none") && gateway.isEmpty()) &&
            validNatIp(natIp) && Uplinks.valid(upstreams) &&
            (initial.canNetwork || network == initial.settings.network && gateway == initial.settings.gateway && disableIpv6 == initial.settings.disableIpv6 &&
                natIp == initial.settings.natIp && forwards == initial.settings.forwards &&
                upstreams == initial.settings.upstreams) &&
            (network == "nat" || natIp.isEmpty() && forwards.isEmpty() && initial.settings.forwards.isEmpty() &&
                upstreams.isEmpty() && initial.settings.upstreams.isEmpty()) &&
            forwards.size <= PortForward.MAX_RULES && forwards.withIndex().all { (i, rule) ->
                rule.valid() && forwards.take(i).none(rule::overlaps)
            } &&
            (!hasIPv6Forwards || !disableIpv6 && initial.hasIpv6 && initial.hasIpv6Ports ||
                forwards == initial.settings.forwards && disableIpv6 == initial.settings.disableIpv6 &&
                    natIp == initial.settings.natIp && upstreams == initial.settings.upstreams) &&
            (network != "nat" || disableIpv6 || initial.hasIpv6 ||
                initial.settings.network == "nat" && !initial.settings.disableIpv6) &&
            (memoryMiB == initial.settings.memoryMiB || memoryMiB == 0L ||
                initial.hasMemory && memoryMiB in 256L..65536L) &&
            limits.valid(initial, memoryMiB) && validMounts(initial) &&
            shares.all { it in folders && it in initial.available } && shares.distinct() == shares &&
            ("sdcard" !in shares || shares.size == 1)

    companion object {
        val folders = listOf("sdcard", "Download", "Documents", "DCIM", "Pictures", "Music", "Movies")
        fun mount(folder: String) = if (folder == "sdcard") "/sdcard" else "/mnt/$folder"
        val host = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
        fun validNatIp(value: String): Boolean {
            if (value.isEmpty()) return true
            val parts = value.split('.')
            return parts.size == 4 && parts[0] == "172" && parts[1] == "29" && parts.drop(2).all {
                val n = it.toIntOrNull()
                n != null && n in 1..254 && n.toString() == it
            }
        }
        fun validDns(value: String): Boolean {
            if (value.isEmpty()) return true
            val addresses = value.split(',')
            return addresses.size <= 3 && addresses.all { ip ->
                val octets = ip.split('.')
                octets.size == 4 && ip != "0.0.0.0" && octets.all {
                    val n = it.toIntOrNull()
                    n != null && n in 0..255 && it == n.toString()
                } && octets.first().toInt() !in 224..239
            }
        }
    }
}

@Serializable
internal data class GuestOptions(
    val revision: String, val settings: GuestSettings, val hasMemory: Boolean,
    val available: List<String>, val isolated: Boolean, val image: Long, val allocated: Long,
    val free: Long, val backup: Long, val saved: Long,
    val canConvert: Boolean = false, val typeCopy: String = "", val copySize: Long = 0,
    val copyBackup: Boolean = false, val canNetwork: Boolean = false, val hasIpv6: Boolean = false,
    val previousForwards: List<PortForward> = emptyList(),
    val resources: ResourceCaps = ResourceCaps(),
    val canMapOwner: Boolean = false, val missingMounts: List<String> = emptyList(),
    val previousMounts: List<GuestMount> = emptyList(),
    val previousUpstreams: List<String> = emptyList(),
    val hasIpv6Ports: Boolean = false,
    val router: Boolean = false, val routers: List<String> = emptyList(),
    val clients: List<String> = emptyList(), val hasBridge: Boolean = false,
    val canStore: Boolean = false, val storageCopy: Boolean = false, val copyDirectory: Boolean = false
) {
    fun needsName(action: GuestAction, draft: GuestSettings = settings) = when (action) {
        GuestAction.SAVE -> draft.forwards.any { it !in settings.forwards } ||
            draft.mounts.any { !it.readOnly && it !in settings.mounts }
        GuestAction.BACKUP -> saved > 0
        else -> true
    }

    val enoughForCopy get() = free >= allocated + (512L shl 20)

    fun validTarget(gib: Int?) = canStore && typeCopy.isEmpty() && free >= (512L shl 20) &&
        gib != null && (gib == 0 || gib in 4..512) && (gib.toLong() shl 30) != image

    fun allows(
        action: GuestAction, confirm: String, container: Droidspaces.Container,
        draft: GuestSettings = settings, gib: Int? = null
    ): Boolean {
        if (container.system == null || container.router != router || container.pid != null ||
            needsName(action, draft) && confirm != container.name) return false
        val copyAllowed = storageCopy || !router && image > 0
        return when (action) {
            GuestAction.SAVE -> true
            GuestAction.BACKUP -> image > 0
            GuestAction.RESTORE, GuestAction.DISCARD -> image > 0 && saved > 0
            GuestAction.CONVERT -> !router && image > 0 && canConvert && typeCopy.isEmpty() && enoughForCopy
            GuestAction.STORAGE -> validTarget(gib)
            GuestAction.ROLLBACK -> copyAllowed && typeCopy == "previous"
            GuestAction.DROPCOPY -> copyAllowed && typeCopy in listOf("previous", "partial")
        }
    }
}

internal enum class GuestAction { SAVE, BACKUP, RESTORE, DISCARD, CONVERT, STORAGE, ROLLBACK, DROPCOPY }
internal class OptionFailure(val reason: String) : Exception(reason)
private val settingsJson = Json { encodeDefaults = true }

/** A root-only temporary copy of the APK's helper, never an executable from the guest. */
internal class GuestController(context: Context, private val guest: Droidspaces.Container, private val share: ProjectsShare?) {
    private val app = context.applicationContext

    suspend fun inspect(): GuestOptions = Json.decodeFromJsonElement(request("inspect"))

    suspend fun apply(action: GuestAction, before: GuestOptions, settings: GuestSettings, confirm: String, gib: Int?) {
        require(before.allows(action, confirm, guest, settings, gib))
        if (action == GuestAction.SAVE) require(settings.valid(before))
        withContext(NonCancellable) {
            val result = request(action.name.lowercase(), before.revision, confirm, settings.takeIf { action == GuestAction.SAVE }, gib)
            check(result["ok"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }

    private suspend fun request(action: String, revision: String = "", confirm: String = "", settings: GuestSettings? = null, gib: Int? = null) =
        withContext(Dispatchers.IO) {
            val system = requireNotNull(guest.system)
            val guard = Droidspaces.workspaceGuard(guest, share)
            if (Engine(app).status().projects != share && !guest.router) throw Droidspaces.Failure(Droidspaces.Problem.WORKSPACE)
            val json = buildJsonObject {
                put("action", action)
                put("name", guest.name)
                put("profile", system.key)
                put("pid", guest.pid ?: 0)
                put("revision", revision)
                put("confirm", confirm)
                if (action == "storage") put("gib", requireNotNull(gib))
                if (settings != null) put("settings", settingsJson.encodeToJsonElement(settings))
            }
            val output = withGuestTool(app) { setup ->
                val script = guard + setup + "\"\$tool\" ${RunCommand.quote(json.toString())}"
                rootCommand(script, if (action in listOf("restore", "backup", "convert", "storage", "rollback", "dropcopy")) 1_800_000 else 45_000)
            }
            val response = Json.parseToJsonElement(output).jsonObject
            response["error"]?.let { throw OptionFailure(it.jsonPrimitive.content) }
            response
        }
}

internal suspend fun <T> withGuestTool(app: Context, run: suspend (String) -> T): T = withContext(Dispatchers.IO) {
    val file = File.createTempFile("guestctl-", ".bin", app.cacheDir)
    try {
        val sha = MessageDigest.getInstance("SHA-256")
        app.assets.open("droidspaces/guestctl").use { input ->
            java.security.DigestInputStream(input, sha).use { verified ->
                file.outputStream().use { verified.copyTo(it) }
            }
        }
        val digest = sha.digest().joinToString("") { "%02x".format(it) }
        val setup = $$"""
            set -eu
            umask 077
            tool=$(mktemp '$${Droidspaces.BASE}/.guestctl.XXXXXXXX') || exit 46
            trap 'rm -- "$tool"' EXIT
            cat $${RunCommand.quote(file.absolutePath)} > "$tool"
            test "$(sha256sum "$tool" | cut -d ' ' -f1)" = '$$digest' || exit 46
            chmod 700 "$tool"
        """.trimIndent()
        run(setup + "\n")
    } finally {
        file.delete()
    }
}
