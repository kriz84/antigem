package ai.antigem.data.local.droidspaces

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GatewayTest {
    private val checks = EngineChecks(setOf("requirements_met", "root", "kernel_version", "pid_ns",
        "mnt_ns", "uts_ns", "ipc_ns", "pivot_root", "procfs", "sysfs", "seccomp", "user_ns",
        "cgroup2", "net_ns", "veth", "bridge", "pty", "devpts", "loop", "ext4"))
    private val target = SetupTarget(null, checks, SetupStorage(16L shl 30, "ext4", listOf("sdcard"), routers = listOf("lan")))
    private val image = RootfsImage.routerImage
    private val router = Droidspaces.Container("lan", profile = GuestSystem.OPENWRT)
    private val initial = target.initial(GuestSystem.OPENWRT, emptySet())

    @Test fun onlyTheReviewedArm64RouterImageIsOffered() {
        val row = """{"name":"OpenWrt 24.10 - Minimal (iptables-legacy)","distro":"OpenWrt","architecture":"aarch64",
            "download_url":"${image.url}","size_bytes":${image.bytes},"sha256":"${image.sha256}"}"""
        fun parse(source: RootfsSource, entry: String = row) = RootfsCatalog.parse(source, "[$entry]").single()
        assertTrue(parse(RootfsSource.official).supported)
        assertFalse(parse(RootfsSource.mirror).supported)
        assertFalse(parse(RootfsSource.official, row.replace("24.10 -", "25.12 -")).supported)
        assertFalse(image.copy(sha256 = "0".repeat(64)).supported)
        assertFalse(image.copy(bytes = image.bytes - 1).supported)
        assertFalse(image.copy(url = "https://example.org/fake.tar.xz").supported)
        assertFalse(RootfsImage.fallback.copy(system = GuestSystem.OPENWRT).supported)
        assertNull(GuestSystem.identify("OpenWrt", "snapshot"))
        assertNull(GuestSystem.identify("", "OpenWrt 25.12"))
    }

    @Test fun installWithoutChrootNeverBindsAndroidOrProjects() {
        assertTrue(target.supports(GuestSystem.OPENWRT))
        assertFalse(target.supports(GuestSystem.NOBLE))
        assertTrue(initial.ready(target, image, emptySet()))
        assertEquals(4, initial.size)
        assertTrue(initial.settings.shares.isEmpty())
        assertFalse(initial.copy(privileged = true).ready(target, image, emptySet()))
        assertFalse(initial.copy(router = false).ready(target, image, emptySet()))
        assertFalse(initial.copy(settings = initial.settings.withFolder("sdcard", true)).ready(target, image, emptySet()))
        assertFalse(initial.ready(target.copy(checks = EngineChecks(checks.passed - "bridge")), image, emptySet()))
        assertFalse(initial.ready(target, RootfsImage.fallback, emptySet()))
        for (share in listOf(null, ProjectsShare("/data/local/something", "ubuntu", 10459))) {
            val command = UbuntuGuest.Install(File("/cache/router.tar.xz"), share, initial, image).command("installer")
            assertTrue(command.contains("openwrt-24.10"))
            assertFalse(command.contains("/projects"))
            assertFalse(command.contains("/sdcard"))
        }
        val state = target.limits(true, router = true)
        assertFalse(initial.settings.copy(hostname = "r", network = "gateway", gateway = "lan").valid(state))
        assertFalse(initial.settings.copy(hostname = "r", forwards = listOf(PortForward(81, 80, "tcp"))).valid(state))
        assertFalse(state.copy(image = 1, canConvert = true).allows(GuestAction.CONVERT, router.name, router))
        assertTrue(state.copy(image = 1).allows(GuestAction.BACKUP, "", router))
    }

    @Test fun clientsRequireExplicitRouterAndDropDirectNetworkFields() {
        val nat = GuestSettings("lab", "1.1.1.1", 0, emptyList(), natIp = "172.29.2.3", disableIpv6 = true)
        val state = target.limits(true).copy(settings = nat)
        val next = nat.withNetwork("gateway", state)
        assertEquals("lan", next.gateway)
        assertTrue(next.valid(state))
        assertEquals("", next.dns)
        assertEquals("", next.natIp)
        assertEquals(nat, next.withNetwork("nat", state))
        val choices = state.copy(routers = listOf("home", "work"))
        assertFalse(nat.withNetwork("gateway", choices).valid(choices))
        assertFalse(next.valid(state.copy(hasBridge = false)))
        assertFalse(next.valid(state.copy(routers = emptyList())))
        assertFalse(next.copy(gateway = "a\nb").valid(state.copy(routers = listOf("a\nb"))))
        assertFalse(next.copy(network = "nat").valid(state))
        assertFalse(next.copy(dns = "1.1.1.1").valid(state))
        assertFalse(next.copy(natIp = "172.29.2.3").valid(state))
        assertFalse(next.copy(upstreams = listOf("wlan0")).valid(state))
        assertFalse(next.valid(state.copy(settings = nat.copy(upstreams = listOf("wlan0")))))
        assertFalse(next.valid(state.copy(settings = nat.copy(forwards = listOf(PortForward(81, 80, "tcp"))))))
        val config = Json.parseToJsonElement(GuestSetup("lab", next).request(GuestSystem.TRIXIE)).jsonObject
        assertEquals("lan", config.getValue("settings").jsonObject.getValue("gateway").jsonPrimitive.content)
    }

    @Test fun onlyAnIsolatedProcdRouterCanOpenThePrivateConsole() {
        val guest = router.copy(pid = 4321)
        val details = Droidspaces.Details(guest, "NAT", "procd", true, false, emptyList())
        val script = Droidspaces.routerArgs(details).last()
        for (token in listOf("4321", "unprivileged=1", "/proc/self/uid_map", "procd", "exec /bin/ash -il"))
            assertTrue(token, script.contains(token))
        assertFalse(script.contains("--user="))
        assertFalse(script.contains(" start "))
        assertNull(Droidspaces.setupAccount(details, null))
        assertNull(guest.managed)
        for (unsafe in listOf(details.copy(unprivileged = null), details.copy(unprivileged = false),
            details.copy(network = "host"), details.copy(extendedAccess = true), details.copy(init = "systemd"),
            details.copy(container = router), details.copy(container = guest.copy(profile = GuestSystem.TRIXIE))))
            assertTrue(runCatching { Droidspaces.routerArgs(unsafe) }.isFailure)
    }

    @Test fun procdStatusDoesNotRequireAProjectOrDevelopmentUser() {
        val guest = router.copy(pid = 4321)
        val info = """{"name":"lan","networking_mode":"NAT","unprivileged":1,"pid":4321,"ip":"172.29.2.3"}"""
        val details = Droidspaces.parseDetails(guest, "$info\nprocd\nroot:0:/bin/ash\n")
        assertTrue(details.users.isEmpty())
        val state = target.limits(true, router = true)
        val command = GuestVitals.command(details, null, state)
        assertFalse(command.contains("systemctl"))
        assertFalse(command.contains("--user="))
        assertTrue(command.contains("procd"))
        val stats = GuestVitals.parse(guest, "$info\ninit procd\ndisk 4096 3000")
        assertEquals("procd", stats.initState)
        assertEquals("172.29.2.3", stats.ip)
        assertEquals(3000L, stats.freeKb)
        assertTrue(stats.access.isEmpty())
        assertTrue(runCatching { GuestVitals.parse(guest.copy(pid = 4322), info) }.isFailure)
    }

    @Test fun routerAddressesComeFromInterfacesEvenWhenTheEngineListsLanFirst() {
        val guest = router.copy(pid = 4321)
        val info = """{"name":"lan","pid":4321,"ip":"192.168.42.1, 172.29.2.3"}"""
        val stats = GuestVitals.parse(guest, """
            $info
            eth1 inet6 fd12:3456::1/64
            eth0 inet 172.29.2.3/16
            eth1 inet 192.168.42.1/24
            eth0 inet6 fd61:676d::3/64
            gateway 172.29.0.1
        """.trimIndent())
        assertEquals(GuestVitals.Link("172.29.2.3/16", "fd61:676d::3/64"), stats.wan)
        assertEquals(GuestVitals.Link("192.168.42.1/24", "fd12:3456::1/64"), stats.lan)
        assertNull(stats.gatewayIp)
    }

    @Test fun routerDoesNotInventAnAddressBeforeDhcpOrTrustInvalidRows() {
        val guest = router.copy(pid = 4321)
        val info = """{"name":"lan","pid":4321,"ip":"172.29.2.3"}"""
        val before = GuestVitals.parse(guest, "$info\neth0 inet 172.29.2.3/16")
        assertEquals(GuestVitals.Link(null, null), before.lan)
        for (row in listOf("eth1 inet 192.168.42.999/24", "eth1 inet 192.168.42.1/33",
            "eth1 inet6 fd10::1/129", "eth1 inet6 1::2::3/64", "eth1 inet6 example.org/64",
            "eth1 inet 10.1.1.2,10.1.1.3/24", "eth10 inet 10.0.0.1/8", "eth1 inet 10.0.0.1/8 extra")) {
            assertEquals(row, before.lan, GuestVitals.parse(guest, "$info\n$row").lan)
        }
    }

    @Test fun onlyGatewayClientsReportAnObservedDefaultRoute() {
        val client = Droidspaces.Container("builder", 225, profile = GuestSystem.TRIXIE)
        val info = """{"name":"builder","pid":225,"networking_mode":"gateway"}"""
        val details = Droidspaces.Details(client, "gateway", "systemd", true, false, listOf(GuestSystem.TRIXIE.account))
        val share = ProjectsShare("/data/local/ubuntu", "ubuntu", 10459)
        val state = target.limits(true)
        val opts = state.copy(settings = state.settings.copy(network = "gateway", gateway = "lan"))
        assertTrue(GuestVitals.command(details, share, opts).contains("ip -4 route show default dev eth0"))
        assertFalse(GuestVitals.command(details, share, state).contains("ip -4 route show default"))
        val rows = "\ngateway 192.168.42.1\neth0 inet 192.168.42.110/24"
        val stats = GuestVitals.parse(client, info + rows)
        assertEquals("192.168.42.1", stats.gatewayIp)
        assertNull(stats.wan)
        assertNull(stats.lan)
        assertNull(GuestVitals.parse(client, info).gatewayIp)
        assertNull(GuestVitals.parse(client, "$info\ngateway invalid").gatewayIp)
        assertNull(GuestVitals.parse(client, info.replace("gateway", "nat") + rows).gatewayIp)
    }

    @Test fun creatingAClientValidatesTheSelectedGatewayAgain() {
        val projects = ProjectsShare("/data/local/ubuntu", "ubuntu", 10459)
        val ready = target.copy(share = projects, checks = EngineChecks(checks.passed + setOf("idmapped_binds", "cgroup_ns")))
        val base = ready.initial(GuestSystem.NOBLE, emptySet())
        val client = base.copy(settings = base.settings.withNetwork("gateway", ready.limits(true)))
        assertTrue(client.ready(ready, RootfsImage.fallback, setOf("lan")))
        assertFalse(client.ready(ready.copy(storage = ready.storage.copy(routers = emptyList())), RootfsImage.fallback, emptySet()))
        assertFalse(client.copy(name = "lan").validConfig(ready))
        val install = UbuntuGuest.Install(File("/cache/client.tar.xz"), projects, client, RootfsImage.fallback)
        val command = install.command("installer")
        assertTrue(command.contains("/home/ubuntu/projects:rw:owner=1000"))
        assertTrue(command.contains("\"gateway\":\"lan\""))
    }

    @Test fun routerIsNeverChosenAsTheOnlyDevelopmentGuest() = runBlocking {
        val cli = Droidspaces { line, _ ->
            check("--json show" in line)
            """{"total":1,"running":[{"name":"lan","pid":88,"os":"OpenWrt"}]}
name=lan
profile=lan:openwrt-24.10
"""
        }
        val item = cli.containers().single()
        assertTrue(item.router)
        assertNull(cli.runningUbuntu())
        assertTrue(runCatching { cli.start(item.copy(pid = null)) }.isFailure)
    }
}
