package ai.antigem.data.local.droidspaces

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

@Serializable
internal data class SetupStorage(
    val free: Long, val filesystem: String, val available: List<String>, val online: List<CpuCore> = emptyList(),
    val hasIpv6Ports: Boolean = false, val routers: List<String> = emptyList()
)

/** One snapshot for the catalog. The installer obtains a fresh snapshot before download. */
internal data class SetupTarget(val share: ProjectsShare?, val checks: EngineChecks, val storage: SetupStorage) {
    val canElevate get() = share != null && share.owner in 10000..65533
    fun supports(system: GuestSystem) = if (system.router) checks.routerReady else
        share != null && checks.ubuntuBase && (checks.ubuntuReady || canElevate)
    val hasIPv6 get() = "ipv6_nat" in checks.passed

    fun initial(system: GuestSystem, installed: Set<String>) = GuestSetup(
        system.suggestedName(installed), sparse = checks.image,
        router = system.router, sizeText = if (system.router) "4" else "64",
        settings = GuestSettings("", "", 0, storage.available.filter { it == "sdcard" && !system.router }, disableIpv6 = !hasIPv6)
    )

    fun limits(isolated: Boolean, router: Boolean = false) = GuestOptions(
        router = router, routers = storage.routers, hasBridge = "bridge" in checks.passed,
        revision = "", settings = GuestSettings("", "", 0, emptyList(), disableIpv6 = !hasIPv6),
        hasMemory = "memory_limit" in checks.passed, available = storage.available,
        isolated = isolated, image = 0, allocated = 0, free = storage.free, backup = 0, saved = 0,
        canNetwork = checks.nat, hasIpv6 = hasIPv6, hasIpv6Ports = hasIPv6 && storage.hasIpv6Ports,
        canMapOwner = isolated && checks.mapping,
        resources = ResourceCaps(storage.online, pinning = "cpu_pinning" in checks.passed,
            swap = "swap_limit" in checks.passed && "memory_limit" in checks.passed,
            quota = "cpu_limit" in checks.passed, pids = "pids_limit" in checks.passed)
    )
}

/** An uncommitted draft shared by all profiles. Empty hostname follows the container name. */
@Serializable
internal data class GuestSetup(
    val name: String,
    val settings: GuestSettings,
    val privileged: Boolean = false,
    val sparse: Boolean = true,
    val sizeText: String = "64",
    val trusted: Boolean = false,
    val confirmation: String = "",
    val router: Boolean = false
) {
    val effective get() = settings.copy(hostname = settings.hostname.ifEmpty { name })
    val size get() = if (sparse) sizeText.toIntOrNull() ?: -1 else 0
    val destination get() = "${Droidspaces.BASE}/Containers/$name"
    val validIdentity get() = GuestSystem.validName(name) && GuestSettings.host.matches(effective.hostname)
    fun validType(target: SetupTarget) = if (router) !privileged && target.checks.routerReady
        else target.share != null && target.checks.ubuntuBase &&
        (if (privileged) target.canElevate else target.checks.ubuntuReady)
    fun validStorage(target: SetupTarget) = !sparse || target.checks.image && size in imageRange
    fun validConfig(target: SetupTarget) = effective.valid(target.limits(!privileged, router)) && settings.gateway != name &&
        (settings.network == "nat" || settings.dns.isEmpty())
    val needsConfirmation get() = settings.forwards.isNotEmpty() || settings.mounts.any { !it.readOnly }
    fun ready(target: SetupTarget, image: RootfsImage, installed: Set<String>) =
        image.supported && image.system?.router == router && (image.source in RootfsSource.defaults || trusted) && validIdentity &&
            installed.none { it.equals(name, true) } && validType(target) && validStorage(target) &&
            validConfig(target) && (!needsConfirmation || confirmation == name)

    fun request(system: GuestSystem) = buildJsonObject {
        require(system.router == router)
        put("action", "install")
        put("profile", system.key)
        put("name", name)
        put("confirm", confirmation)
        put("settings", settingsJson.encodeToJsonElement(effective))
    }.toString()

    companion object {
        val imageRange = 4..512
        private val settingsJson = Json { encodeDefaults = true }
    }
}
