package ai.antigem.data.local.droidspaces

import ai.antigem.data.ide.RunCommand
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.local.droidspaces.Droidspaces.Failure
import ai.antigem.data.local.droidspaces.Droidspaces.Problem
import android.content.Context
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Host paths come from the selected Ubuntu installation, never an Android shell's HOME. */
internal data class ProjectsShare(val root: String, val user: String, val owner: Int) {
    init {
        require(root.matches(Regex("/data/(?:[A-Za-z0-9._-]+/)+[A-Za-z0-9._-]+")))
        require(root.split('/').none { it == ".." || it == "." })
        require(root != Droidspaces.BASE && !root.startsWith("${Droidspaces.BASE}/"))
        require(user.matches(Regex("[a-z_][a-z0-9_-]{0,30}")) && user != "root" && owner > 0)
    }
    val source = "$root/home/$user/projects"

    /** The guest UID can differ from the Android UID of the original chroot user. */
    fun bind(account: Droidspaces.Account) =
        "--bind=$source:/home/${account.name}/projects:rw:owner=${account.uid}"
}

internal data class EngineChecks(val passed: Set<String>) {
    val missing = required - passed
    val supported get() = missing.isEmpty()
    val nat get() = passed.containsAll(listOf("net_ns", "veth"))
    val isolated get() = passed.containsAll(listOf("user_ns", "seccomp", "cgroup2"))
    val systemd get() = passed.containsAll(listOf("cgroup2", "cgroup_ns"))
    val image get() = passed.containsAll(listOf("loop", "ext4"))
    val terminal get() = passed.containsAll(listOf("pty", "devpts"))
    val mapping get() = "idmapped_binds" in passed
    val routerReady get() = supported && nat && isolated && terminal && "bridge" in passed
    val ubuntuBase get() = supported && nat && systemd && terminal
    val ubuntuReady get() = ubuntuBase && isolated && mapping

    companion object {
        // The CLI returns success even if a MUST probe failed.
        private val required = setOf("requirements_met", "root", "kernel_version", "pid_ns", "mnt_ns",
            "uts_ns", "ipc_ns", "pivot_root", "procfs", "sysfs", "seccomp")

        fun parse(json: String): EngineChecks {
            val report = Json.parseToJsonElement(json).jsonObject
            require(report["version"]?.jsonPrimitive?.content == Engine.VERSION)
            return EngineChecks(report.filterValues { it.jsonPrimitive.intOrNull == 1 }.keys)
        }
    }
}

internal enum class EngineChange(val action: String) { UPDATE("update"), ROLLBACK("rollback"), CANCEL("cancel") }

internal data class EngineReleases(
    val bundled: String,
    val active: String,
    val previous: String?,
    val pending: String?,
    val boot: Boot,
    val bootTime: Long
) {
    enum class Boot { NONE, STARTING, READY, FAILED, DEFERRED, CONFLICT }
    val current get() = active == bundled
    val allowsSetup get() = current && pending == null
    fun destination(change: EngineChange) = when (change) {
        EngineChange.UPDATE -> bundled.takeUnless { current || pending != null }
        EngineChange.ROLLBACK -> previous.takeIf { current && pending == null }
        EngineChange.CANCEL -> pending
    } ?: throw Failure(Problem.CHANGED)

    companion object {
        private val id = Regex("[a-f0-9]{64}")
        fun parse(row: String, bundled: String): EngineReleases {
            val cols = row.split(' ')
            require(cols.size == 6 && cols[0] == "release" && bundled.matches(id))
            val active = cols[1].also { require(it.matches(id)) }
            fun ref(value: String) = value.takeUnless { it == "-" }?.also { require(it.matches(id) && it != active) }
            val boot = Boot.valueOf(cols[4].uppercase())
            val timestamp = cols[5].toLong()
            require(timestamp in 0..253402300799L && (timestamp == 0L) == (boot == Boot.NONE))
            return EngineReleases(bundled, active, ref(cols[2]), ref(cols[3]), boot, timestamp)
        }
    }
}

internal data class EngineStatus(
    val daemon: Boolean,
    val module: Module,
    val projects: ProjectsShare?,
    val checks: EngineChecks?,
    val releases: EngineReleases? = null
) {
    enum class Module { ABSENT, LEGACY, INSTALLED, DISABLED, UNAVAILABLE, CONFLICT }

    companion object {
        fun parse(output: String, projects: ProjectsShare?, probe: Boolean, bundled: String? = null): EngineStatus {
            val rows = output.trimEnd().lines()
            require(rows.size == 4 + (if (probe) 1 else 0) + (if (bundled != null) 1 else 0))
            require(rows[0] == "v${Engine.VERSION}" && rows[1] in listOf("daemon", "direct"))
            require(rows[3] in listOf("projects", "unavailable"))
            return EngineStatus(rows[1] == "daemon", Module.valueOf(rows[2].uppercase()),
                projects?.takeIf { rows[3] == "projects" }, if (probe) EngineChecks.parse(rows[4]) else null,
                bundled?.let { EngineReleases.parse(rows.last(), it) })
        }
    }
}

/** Only an explicit UI action may deploy files or install the separate boot module. */
internal class Engine(context: Context) {
    private val app = context.applicationContext

    // Keep an installed, verified 7.6.0 usable during a staged update or after rollback.
    // The guest installer below still requires an exact match to the signed APK.
    suspend fun status() = execute("inspect")
    suspend fun change(change: EngineChange, reviewed: EngineStatus): EngineStatus {
        val releases = reviewed.releases ?: throw Failure(Problem.CHANGED)
        return execute(change.action, expected = releases.active, destination = releases.destination(change),
            reviewedMode = if (reviewed.daemon) "daemon" else "direct")
    }
    suspend fun deploy() = execute("deploy")
    suspend fun check() = execute("probe")
    suspend fun installConfirmedModule() = execute("module")

    suspend fun setupTarget(status: EngineStatus): SetupTarget = withGuestTool(app) { setup ->
        if (status.releases?.allowsSetup != true) throw Failure(Problem.OUTDATED)
        val storage = rootCommand(setup + "\"\$tool\" setup-info", 15_000)
        SetupTarget(status.projects, requireNotNull(status.checks), Json.decodeFromString(storage))
    }

    suspend fun installGuest(share: ProjectsShare?, setup: GuestSetup, image: RootfsImage,
                             progress: suspend (Int) -> Unit) {
        val before = check()
        if ((!setup.router && before.projects != share) || before.checks == null) throw Failure(Problem.WORKSPACE)
        val target = setupTarget(before)
        val installed = Droidspaces().containers().map { it.name }.toSet()
        if (!setup.ready(target, image, installed)) throw Failure(Problem.CONFLICT)
        val file = File.createTempFile("guest-", ".tar.${image.format}", app.cacheDir)
        try {
            UbuntuGuest.download(file, image, progress)
            progress(-1)
            // A configuration change can cancel the screen. Finish publication or cleanup first.
            withContext(NonCancellable) {
                execute("status", UbuntuGuest.Install(file, share, setup, image))
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun execute(
        action: String, install: UbuntuGuest.Install? = null, expected: String = "", destination: String = "",
        reviewedMode: String = ""
    ): EngineStatus = mutex.withLock {
        withContext(Dispatchers.IO) {
            val manifest = try {
                app.assets.open("droidspaces/SHA256SUMS").use { it.readBytes() }
            } catch (_: FileNotFoundException) {
                throw Failure(Problem.UNBUNDLED)
            }
            val digest = verifyManifest(manifest)
            val share = ChrootManager.activeInstall(app)?.let {
                runCatching { ProjectsShare(it.path.trimEnd('/'), it.user, it.uid) }.getOrNull()
            }
            val staging = if (action == "deploy" || action == "update") File(app.cacheDir, "engine-${UUID.randomUUID()}") else null
            try {
                if (staging != null) {
                    check(staging.mkdir())
                    for (name in files + "SHA256SUMS") {
                        app.assets.open("droidspaces/$name").use { input ->
                            File(staging, name).outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
                val hashes = manifest.toString(Charsets.UTF_8).trimEnd().lines().associate {
                    it.substringAfter("  ") to it.substringBefore("  ")
                }
                val args = listOf(action, digest, staging?.absolutePath.orEmpty(), share?.source.orEmpty(),
                    share?.owner?.toString().orEmpty(), expected, destination,
                    hashes.getValue("service.sh"), hashes.getValue("module.prop"), reviewedMode)
                    .joinToString(" ") { RunCommand.quote(it) }
                val library = app.assets.open("droidspaces/service.sh").bufferedReader().use { it.readText() }
                val control = app.assets.open("droidspaces/control.sh").bufferedReader().use { it.readText() }
                val prefix = "set -- --library\n$library\nset -- $args\n$control\n"
                val result = if (install == null) rootCommand(prefix, 45_000) else {
                    if (!install.setup.router && install.share != share) throw Failure(Problem.CHANGED)
                    val script = app.assets.open("droidspaces/ubuntu.sh").bufferedReader().use { it.readText() }
                    withGuestTool(app) { setup -> rootCommand(prefix + setup + install.command(script), 900_000) }
                }
                EngineStatus.parse(result, share, action == "deploy" || action == "probe",
                    digest.takeUnless { action == "status" })
            } finally {
                staging?.deleteRecursively()
            }
        }
    }

    companion object {
        const val VERSION = "7.6.0"
        private val mutex = Mutex()
        private val files = setOf("droidspaces", "busybox", "service.sh", "module.prop", "rootfs_jail.sh",
            "post_extract_fixes.sh", "validate_rootfs.sh", "sparsemgr.sh")
        private val item = Regex("([a-f0-9]{64})  ([a-z0-9_.]+)")

        internal fun verifyManifest(bytes: ByteArray): String {
            val names = bytes.toString(Charsets.UTF_8).trimEnd('\n').lines().map {
                item.matchEntire(it)?.groupValues?.get(2) ?: throw Failure(Problem.CONFLICT)
            }
            if (names.size != files.size || names.toSet() != files) throw Failure(Problem.CONFLICT)
            return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}
