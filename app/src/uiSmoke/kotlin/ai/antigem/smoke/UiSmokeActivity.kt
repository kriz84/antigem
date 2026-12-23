package ai.antigem.smoke

import ai.antigem.data.androiddev.*
import ai.antigem.data.androiddev.AndroidDevManager.Component
import ai.antigem.data.daemon.ProjectItem
import ai.antigem.data.local.LinuxRuntime
import ai.antigem.data.local.sessionChoices
import ai.antigem.ui.components.DestinationRow
import ai.antigem.data.local.droidspaces.*
import ai.antigem.ui.settings.GuestToolsDialog
import ai.antigem.ui.components.GuestOptionsPanel
import ai.antigem.ui.components.LocalUplinkProbe
import ai.antigem.ui.components.GuestSetupWizard
import ai.antigem.ui.components.GuestServicePanel
import ai.antigem.ui.settings.PackageTargets
import ai.antigem.ui.settings.LinuxPackagesDialog
import ai.antigem.data.local.chroot.ChrootInstall
import ai.antigem.i18n.L
import ai.antigem.i18n.LanguageManager
import ai.antigem.theme.ThemeManager
import ai.antigem.ui.ide.WorkspaceAction
import ai.antigem.ui.ide.WorkspaceDock
import ai.antigem.ui.ide.WorkspaceHome
import ai.antigem.ui.run.QuickCommandsDialog
import ai.antigem.ui.settings.InstallationProgress
import ai.antigem.ui.settings.PackageDialog
import ai.antigem.ui.settings.ProfileEditor
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Only built by -PantigemUiSmoke=true. No bootstrap, real shell, downloads, bridge, chroot or installer. */
class UiSmokeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName == "dev.kriz84.antigem.uipreview")
        // Keep this test off the user's main screen, including after a display change.
        window.decorView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            if (view.display?.displayId == Display.DEFAULT_DISPLAY && !isFinishing) finishAndRemoveTask()
        }
        LanguageManager.init(this)
        ThemeManager.init(this)
        setContent {
            var dark by remember { mutableStateOf(true) }
            var language by remember { mutableStateOf(LanguageManager.currentId) }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                key(language) {
                    val probe: suspend (android.content.Context) -> UplinkRoutes = remember {
                        var refreshed = false
                        {
                            val routes = listOfNotNull(UplinkRoute("wlan0", true, true),
                                UplinkRoute("rmnet_data8", false, true), UplinkRoute("eth0", true, false).takeIf { refreshed })
                            refreshed = true
                            UplinkRoutes(routes)
                        }
                    }
                    CompositionLocalProvider(LocalUplinkProbe provides probe) {
                        SmokePages(
                            onTheme = { dark = !dark },
                            onLanguage = {
                                if (LanguageManager.apply(if (language == "de") "en" else "de")) language = LanguageManager.currentId
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun inventory(os: GuestSystem = GuestSystem.NOBLE): ToolInventory {
    val target = ToolTarget("Ubuntu 26.04 · UI test", "/opt/antigem/android-sdk", true)
    val sdk = target.sdk
    val inventory = listOf(
        "META\tuser\t${os.id}", "META\tos\t${os.label}", "META\tosId\t${os.id}",
        "META\tosVersion\t${os.version}", "META\taptLlvm\t18,19", "META\tfreeKiB\t12582912",
        "META\tarch\taarch64", "META\tsdk\t$sdk", "META\tsdkDirectory\tpresent", "META\tcommandLine\tready",
        "META\tsystemCmake\t4.2.3", "META\tprofile\t.profile", "META\tprofileDigest\tnone", "VAR\tHOME\tdir\t/home/demo",
        "PKG\tjdk;21\t21\t/jdk21\t/bin/javac\tpresent", "PKG\tjdk;17\t17\t/jdk17\t/bin/javac\tpresent",
        "PKG\tndk;28.2.13676358\t28.2.13676358\t$sdk/ndk/28.2.13676358\t/bin/clang\tadapter",
        "PKG\tcmake;3.22.1\t3.22.1\t$sdk/cmake/3.22.1\t/usr/bin/cmake\tmismatch\t4.2.3",
        "PKG\tplatform-tools\t36.0.0\t$sdk/platform-tools\t/usr/bin/adb\tpresent",
        "PKG\tbuild-tools;36.0.0\t36.0.0\t$sdk/build-tools/36.0.0\t/bin/aapt2\twrong_host",
        "APT\t17", "APT\t21", "APT\t25", "END"
    )
    val env = checkNotNull(ToolEnvironment.parse(inventory.map { "AGV\t$it" }))
    val packages = listOf("platform-tools", "platforms;android-35", "platforms;android-36", "platforms;android-37",
        "build-tools;36.0.0", "build-tools;35.0.0", "cmdline-tools;21.0", "cmake;3.22.1", "cmake;4.1.2",
        "ndk;27.1.12297006", "ndk;28.2.13676358", "ndk;29.0.14206865")
    // A real catalog includes a license reference and text. This inert fixture lets the
    // normal validator reach review. Installation stays disabled in read-only mode.
    val catalog = AndroidCatalog(
        packages.associateWith { ToolPackage(it, bytes = 1024L * 1024L, license = "ui-test-only") },
        licenses = mapOf("ui-test-only" to "UI test only. No packages will be installed."),
        timestamp = System.currentTimeMillis()
    )
    return ToolInventory(target, env, catalog, null)
}

@Composable
private fun SmokePages(onTheme: () -> Unit, onLanguage: () -> Unit) {
    var page by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    val data = remember { inventory() }
    val state = remember {
        AndroidDevManager.State(ready = true, chroot = true, filesVersion = "1.2.7", packageApi = 2,
            installed = setOf(Component.BASE, Component.LAUNCHER, Component.JAVA, Component.CONTAINER))
    }
    val home = { page = "" }
    val folder = "/home/demo/Project"
    val select: (WorkspaceAction) -> Unit = {
        when (it) {
            WorkspaceAction.ENVIRONMENT -> page = "PATH"
            WorkspaceAction.COMMANDS -> page = "Commands"
            WorkspaceAction.RUN -> page = "Run"
            else -> result = it.title
        }
    }
    BackHandler(enabled = page.isNotBlank(), onBack = home)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
            Text("AntiGem UI Test", style = MaterialTheme.typography.titleLarge)
            if (result.isNotEmpty()) Text(result)
            if (page.isNotBlank()) TextButton(onClick = home) { Text("Home") }
            val cores = listOf(2265, 2265, 3148, 3148, 3148, 2956, 2956, 3398).mapIndexed { i, mhz -> CpuCore(i, mhz) }
            when (page) {
                "Setup", "Router" -> {
                    val checks = EngineChecks(setOf("requirements_met", "root", "kernel_version", "pid_ns",
                        "mnt_ns", "uts_ns", "ipc_ns", "pivot_root", "procfs", "sysfs", "seccomp",
                        "net_ns", "veth", "bridge", "user_ns", "cgroup2", "cgroup_ns", "loop", "ext4", "pty",
                        "devpts", "idmapped_binds", "memory_limit", "ipv6_nat", "cpu_pinning", "swap_limit"))
                    val target = SetupTarget(ProjectsShare("/data/local/antigem/ubuntu-26.04", "ubuntu", 10459),
                        checks, SetupStorage(318L shl 30, "f2fs", listOf("sdcard", "Download", "Pictures"), cores,
                            hasIpv6Ports = true, routers = listOf("openwrt-2410")))
                    val image = if (page == "Router") RootfsImage.routerImage else RootfsImage.fallback
                    GuestSetupWizard(target, image, setOf("ubuntu-2404", "openwrt-2410"), home) {
                        result = "Preview · ${it.name} · ${it.effective.hostname} · ${it.settings.network} · ${it.size} GiB"
                        home()
                    }
                }
                "Container", "Live", "Router options" -> {
                    val router = page == "Router options"
                    val running = page == "Live"
                    val guest = if (router) Droidspaces.Container("openwrt-2410", 623, profile = GuestSystem.OPENWRT)
                    else Droidspaces.Container("debian-13", if (running) 555 else null, profile = GuestSystem.TRIXIE)
                    var snapshot by remember {
                        mutableStateOf(GuestOptions("sample", GuestSettings(guest.name, "", 1024, if (running || router) emptyList() else listOf("sdcard"),
                            mounts = if (running) listOf(GuestMount("/storage/emulated/0/Download/My Music",
                                "/mnt/My Music", owner = 1000), GuestMount("/storage/emulated/0/Documents",
                                "/media/share", readOnly = false)) else emptyList(),
                            limits = ResourceLimits(listOf(0, 1, 3)),
                            upstreams = if (running) listOf("wlan0", "rmnet*") else emptyList(),
                            natIp = "172.29.2.15", forwards = if (running) listOf(PortForward(8080, 80, "tcp")) else emptyList()),
                            true, GuestSettings.folders, true, (if (router) 4L else 64L) shl 30, 2L shl 30, 130L shl 30,
                            1L shl 30, 1797606000L, canConvert = !router, canStore = true, canNetwork = true, hasIpv6 = true, hasIpv6Ports = true,
                            router = router, hasBridge = true, routers = if (router) emptyList() else listOf("openwrt-2410"),
                            clients = if (router) listOf("debian-13") else emptyList(),
                            canMapOwner = true, resources = ResourceCaps(cores, pinning = true, swap = true, quota = !running, pids = !running)))
                    }
                    GuestOptionsPanel(guest, if (router) null else "/home/ubuntu/projects", { snapshot }, {
                        if (router) GuestVitals("10m 15s", "172.29.2.15", 14336, 1048576, 1, 4194304,
                            4130000, "procd", emptyMap(), emptyList(), activeCores = "0-1,3", swapAllowed = false,
                            wan = GuestVitals.Link("172.29.2.15/16", "fd61:676d:0:92b8:69:24ff:fea1:93ed/64"),
                            lan = GuestVitals.Link("192.168.42.1/24", "fdcc:64d9:8179::1/64"))
                        else if (!running) null else GuestVitals("15m 20s", "172.29.2.15", 22440, 1048576, 3,
                            64000000, 60000000, "running", mapOf("/home/debian/projects" to "rw", "/mnt/My Music" to "ro", "/media/share" to "rw"),
                            listOf("1 systemd", "55 systemd-logind"), activeCores = "0-1,3", swapAllowed = false,
                            owners = mapOf("/mnt/My Music" to 65534, "/media/share" to 65534))
                    }, { action, before, edit, _, gib ->
                        snapshot = when (action) {
                            GuestAction.SAVE -> before.copy(settings = edit)
                            GuestAction.STORAGE -> before.copy(image = requireNotNull(gib).toLong() shl 30,
                                canStore = false, storageCopy = true, typeCopy = "previous",
                                copySize = before.allocated + before.backup, copyBackup = true, saved = 0, backup = 0)
                            GuestAction.CONVERT -> before.copy(isolated = !before.isolated, canConvert = false,
                                typeCopy = "previous", copySize = before.allocated + before.backup,
                                copyBackup = true, previousForwards = before.settings.forwards,
                                previousUpstreams = before.settings.upstreams, saved = 0, backup = 0)
                            GuestAction.ROLLBACK -> before.copy(isolated = if (before.storageCopy) before.isolated else !before.isolated,
                                image = if (before.storageCopy) (if (router) 4L else 64L) shl 30 else before.image, typeCopy = "partial",
                                copyBackup = false, saved = 1797606000L, backup = 1L shl 30)
                            GuestAction.DROPCOPY -> before.copy(typeCopy = "", canConvert = !router, canStore = true, storageCopy = false,
                                copySize = 0, copyBackup = false)
                            else -> before
                        }
                        result = "UI test · $action"
                    }, home, readProcesses = { target ->
                        val init = if (target.router) "procd" else "systemd"
                        val task = if (target.router) "dnsmasq" else "codex"
                        GuestProcesses.parse(target, """
                            {"name":"${target.name}","pid":${target.pid},"init":"$init","complete":true,
                             "revision":"${"a".repeat(64)}","processes":[{"pid":35,"name":"sh"},{"pid":42,"name":"$task"}]}
                        """.trimIndent())
                    }, services = if (router) null else { close -> ServicePreview(close) })
                }
                "Packages" -> {
                    val local = ChrootInstall("/data/local/antigem/ubuntu-26.04", "Ubuntu 26.04", "Ubuntu",
                        "aarch64", "ubuntu", 10459, "test", 0, false)
                    val running = Droidspaces.Container("debian-13", 555, profile = GuestSystem.TRIXIE)
                    var chosen by remember { mutableStateOf<GuestTools?>(null) }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(L.droidspaces.chooseSystem, style = MaterialTheme.typography.titleLarge)
                        Text(L.droidspaces.packageIntro)
                        PackageTargets(LinuxRuntime.Ubuntu(local), listOf(local),
                            listOf(running, Droidspaces.Container("ubuntu-2404")), null, false, false, null,
                            {}, { result = it.key }) { row ->
                            if (row.pid != null) chosen = GuestTools(LinuxRuntime.Guest(row,
                                requireNotNull(row.managed).account), ProjectsShare("/data/local/antigem/test", "ubuntu", 10459))
                            else result = L.droidspaces.packageStart
                        }
                        Text(result)
                    }
                    chosen?.let { tools ->
                        LinuxPackagesDialog(tools.guest, false, true, { result = it.packages.joinToString() },
                            { chosen = null }) { done ->
                            val snapshot = remember { inventory(GuestSystem.TRIXIE) }
                            GuestToolsDialog(tools, ToolInventory(tools.target, snapshot.environment, snapshot.catalog, null), done)
                        }
                    }
                }
                "Shells" -> {
                    val local = ChrootInstall("/data/local/antigem/ubuntu-26.04", "Ubuntu 26.04", "Ubuntu",
                        "aarch64", "ubuntu", 10459, "test", 0, false)
                    val target = LinuxRuntime.Guest(Droidspaces.Container("ubuntu-2404", 312),
                        GuestSystem.NOBLE.account)
                    Surface(modifier = Modifier.width(310.dp), color = ai.antigem.theme.AppColors.editorPanel) {
                        Column {
                            for (choice in sessionChoices(listOf(local), true, target, target, false)) {
                                DestinationRow(choice, true) { result = choice.target.javaClass.simpleName }
                            }
                        }
                    }
                }
                "Workspaces" -> WorkspacePreview(onLanguage)
                "DS Tools" -> {
                    val guest = LinuxRuntime.Guest(Droidspaces.Container("test-2404", 312, profile = GuestSystem.NOBLE),
                        GuestSystem.NOBLE.account)
                    val tools = GuestTools(guest, ProjectsShare("/data/local/antigem/test", "ubuntu", 10459))
                    GuestToolsDialog(tools, ToolInventory(tools.target, data.environment, data.catalog, null), home)
                }
                "IDE" -> {
                    WorkspaceHome(ProjectItem("Project", folder), WorkspaceAction.entries, select,
                        Modifier.fillMaxWidth().weight(1f))
                    WorkspaceDock(WorkspaceAction.entries, false, select)
                }
                "Progress" -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    InstallationProgress(state.copy(task = "batch", batch = listOf(Component.SDK),
                        reviewedPackages = listOf("ndk;27.1.12297006", "ndk;29.0.14206865"),
                        installing = Component.SDK, progress = "35%"),
                        MaterialTheme.colorScheme.surfaceVariant, BorderStroke(1.dp, MaterialTheme.colorScheme.outline), onStop = home)
                }
                "PATH" -> ProfileEditor(checkNotNull(BuildProfile.from(data.target, data.environment)), data.environment,
                    onSaved = {}, readOnly = true, onClose = home)
                "Commands", "Run" -> QuickCommandsDialog("ubuntu:demo", folder,
                    terminal = if (page == "Commands") "Bash 1" else null,
                    onInsert = if (page == "Commands") ({ line -> result = "Insert · $line"; true }) else null,
                    onRun = { name, command -> result = "$name · ${command.command}"; true },
                    onClose = home)
                "NDK", "SDK", "JDK", "Tools" -> {
                    val parts = when (page) {
                        "NDK" -> listOf(Component.NDK)
                        "SDK" -> listOf(Component.SDK)
                        "JDK" -> listOf(Component.JAVA)
                        else -> emptyList()
                    }
                    PackageDialog(parts, state, readOnly = data, onClose = home)
                }
                else -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        TextButton(onClick = onTheme) { Text("Dark / Light") }
                        TextButton(onClick = onLanguage) { Text("EN / DE · ${LanguageManager.currentId}") }
                    }
                    for (label in listOf("Setup", "Container", "Live", "Packages", "Workspaces", "DS Tools", "Commands", "Run", "NDK", "SDK", "JDK", "Tools", "PATH", "Progress", "IDE", "Shells", "Router", "Router options")) {
                        OutlinedButton(onClick = { page = label; result = "" }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                }
            }
        }
    }
}

/** Fixture only. No real service, journal or terminal is touched by the preview APK. */
@Composable
private fun ServicePreview(onClose: () -> Unit) {
    var docker by remember { mutableStateOf(ServiceUnit("docker.service", "enabled", "loaded", "active",
        "running", "Docker Application Container Engine")) }
    GuestServicePanel("debian@debian-13 · PID 555", {
        listOf(ServiceUnit("sample.service", "disabled", "loaded", "failed", "failed", "Failed sample"),
            docker, ServiceUnit("containerd.service", "enabled", "loaded", "active", "running", "Container runtime"),
            ServiceUnit("apt-daily.service", "static", "loaded", "active", "exited", "Daily package check"),
            ServiceUnit("ssh.service", "masked", "masked", "inactive", "dead", "OpenBSD Secure Shell server"),
            ServiceUnit("serial-getty@.service", "disabled"))
    }, { row ->
        ServiceInfo(row, mapOf("CanStart" to "yes", "CanStop" to "yes", "CanReload" to "yes",
            "FragmentPath" to "/usr/lib/systemd/system/" + row.name, "Requires" to "sysinit.target") +
            if (row.running) mapOf("MainPID" to "123", "MemoryCurrent" to "63112644",
                "Result" to "success", "Restart" to "always") else emptyMap())
    }, { info, action, _ ->
        if (info.unit == docker) docker = when (action) {
            ServiceAction.ENABLE -> docker.copy(file = "enabled")
            ServiceAction.DISABLE -> docker.copy(file = "disabled")
            ServiceAction.STOP -> docker.copy(active = "inactive", sub = "dead")
            ServiceAction.START -> docker.copy(active = "active", sub = "running")
            else -> docker
        }
        null
    }, onClose)
}
