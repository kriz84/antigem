package ai.antigem.data.local.droidspaces

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GuestOptionsTest {
    private val guest = Droidspaces.Container("debian-13", profile = GuestSystem.TRIXIE)
    private val settings = GuestSettings("debian-13", "", 0, listOf("sdcard"))
    private val before = GuestOptions("revision", settings, true, listOf("sdcard", "Download", "Pictures"),
        true, 16L shl 30, 1L shl 30, 64L shl 30, 0, 0)
    private val running = guest.copy(pid = 42)

    @Test fun folderSelectionExcludesWiderStorage() {
        val partial = settings.withFolder("Download", true).withFolder("Pictures", true)
        assertEquals(listOf("Download", "Pictures"), partial.shares)
        assertTrue(partial.valid(before))
        assertEquals(settings, partial.withFolder("sdcard", true))
        assertFalse(partial.withFolder("Movies", true).valid(before))
        assertTrue(settings.withFolder("sdcard", false).valid(before))
        assertTrue(runCatching { settings.withFolder("../etc", true) }.isFailure)
        assertFalse(settings.copy(shares = listOf("sdcard", "Download")).valid(before))
    }

    @Test fun onlyOfflineImagesAcceptDestructiveActionsWithExactName() {
        val saved = before.copy(saved = 1)
        for (action in GuestAction.entries) assertFalse(saved.allows(action, guest.name, running))
        assertTrue(before.allows(GuestAction.BACKUP, "", guest))
        assertFalse(before.allows(GuestAction.RESTORE, guest.name, guest))
        for (action in listOf(GuestAction.RESTORE, GuestAction.DISCARD, GuestAction.BACKUP)) {
            assertFalse(saved.allows(action, "debian-12", guest))
            assertTrue(saved.allows(action, guest.name, guest))
            assertFalse(saved.copy(image = 0).allows(action, guest.name, guest))
        }
    }

    @Test fun conversionAndUndoHaveDistinctConfirmationsAndStorageGuards() {
        val source = before.copy(canConvert = true, saved = 1)
        val converted = source.copy(isolated = false, typeCopy = "previous", canConvert = false)
        val partial = converted.copy(typeCopy = "partial")
        for (action in listOf(GuestAction.CONVERT, GuestAction.ROLLBACK, GuestAction.DROPCOPY)) {
            for (state in listOf(source, converted, partial)) {
                assertTrue(state.needsName(action))
                assertFalse(state.allows(action, "other", guest))
                assertFalse(state.allows(action, guest.name, running))
                assertFalse(state.copy(image = 0).allows(action, guest.name, guest))
            }
        }
        assertTrue(source.allows(GuestAction.CONVERT, guest.name, guest))
        assertFalse(before.allows(GuestAction.CONVERT, guest.name, guest))
        assertFalse(source.copy(free = source.allocated).allows(GuestAction.CONVERT, guest.name, guest))
        assertFalse(source.allows(GuestAction.ROLLBACK, guest.name, guest))
        assertTrue(converted.allows(GuestAction.ROLLBACK, guest.name, guest))
        assertFalse(converted.allows(GuestAction.CONVERT, guest.name, guest))
        assertFalse(partial.allows(GuestAction.ROLLBACK, guest.name, guest))
        assertTrue(partial.allows(GuestAction.DROPCOPY, guest.name, guest))
        assertFalse(source.allows(GuestAction.DROPCOPY, guest.name, guest))
    }

    @Test fun storageRequiresExplicitTargetFreeSpaceStoppedGuestAndFreeUndoSlot() {
        val state = before.copy(canStore = true)
        val change = GuestAction.STORAGE
        assertTrue(state.needsName(change))
        for (size in listOf(0, 4, 8, 24, 512)) assertTrue(state.allows(change, guest.name, guest, gib = size))
        for (size in listOf(null, -1, 3, 16, 513)) assertFalse(state.allows(change, guest.name, guest, gib = size))
        assertFalse(state.allows(change, "other", guest, gib = 4))
        assertFalse(state.allows(change, guest.name, running, gib = 4))
        assertFalse(state.copy(typeCopy = "partial").validTarget(8))
        assertFalse(state.copy(free = (512L shl 20) - 1).validTarget(8))
        assertFalse(state.copy(image = 0).validTarget(0))
        assertTrue(state.copy(image = 0).validTarget(4))
        assertFalse(before.validTarget(4))
    }

    @Test fun storageUndoAlsoWorksForDirectoriesAndRouters() {
        val router = Droidspaces.Container("router", profile = GuestSystem.OPENWRT)
        for (target in listOf(guest, router)) {
            val state = before.copy(router = target.router, image = 0, canStore = true)
            assertTrue(state.allows(GuestAction.STORAGE, target.name, target, gib = 4))
            val saved = state.copy(storageCopy = true, typeCopy = "previous")
            assertTrue(saved.allows(GuestAction.ROLLBACK, target.name, target))
            assertTrue(saved.allows(GuestAction.DROPCOPY, target.name, target))
            assertFalse(saved.allows(GuestAction.CONVERT, target.name, target))
            assertFalse(saved.allows(GuestAction.DROPCOPY, "", target))
            assertFalse(saved.copy(typeCopy = "partial").allows(GuestAction.ROLLBACK, target.name, target))
            assertFalse(saved.copy(storageCopy = false).allows(GuestAction.ROLLBACK, target.name, target))
        }
    }

    @Test fun networkSettingsRespectKernelAndAllowOnlyIsolatedModes() {
        val nat = before.copy(canNetwork = true, hasIpv6 = true)
        val offline = settings.copy(network = "none")
        assertTrue(offline.valid(nat))
        assertFalse(offline.valid(before))
        for (mode in listOf("host", "gateway", "nat\nprivileged=full", "macvlan", ""))
            assertFalse(settings.copy(network = mode).valid(nat))
        val oldKernel = nat.copy(settings = offline, hasIpv6 = false)
        assertFalse(settings.valid(oldKernel))
        assertTrue(settings.copy(disableIpv6 = true).valid(oldKernel))
    }

    @Test fun natAddressesAreOptionalAndUseOnlyTheAntiGemSubnet() {
        val nat = before.copy(canNetwork = true)
        for (ip in listOf("", "172.29.1.1", "172.29.254.254", "172.29.5.10"))
            assertTrue(ip, settings.copy(natIp = ip).valid(nat))
        for (ip in listOf("172.28.1.1", "172.29.0.1", "172.29.255.1", "172.29.1.0", "172.29.1.255",
            "172.29.02.1", "172.29.1.1/16", "172.29.2.3\nrun_at_boot=1", "::1"))
            assertFalse(ip, settings.copy(natIp = ip).valid(nat))
        val fixed = settings.copy(natIp = "172.29.3.116")
        assertFalse(fixed.valid(before))
        assertFalse(fixed.copy(network = "none").valid(nat))
        assertTrue(fixed.copy(hostname = "new").valid(before.copy(settings = fixed)))
    }

    @Test fun portNumbersAndBothEndsOfEachProtocolMustBeUnique() {
        val nat = before.copy(canNetwork = true)
        val rule = PortForward(8080, 80, "tcp")
        val mapped = settings.copy(forwards = listOf(rule))
        assertTrue(mapped.copy(forwards = listOf(rule, rule.copy(protocol = "udp"))).valid(nat))
        for (bad in listOf(rule, rule.copy(guest = 81), rule.copy(host = 8081), rule.copy(host = 0),
            rule.copy(guest = 65536), rule.copy(protocol = "tcp6"), rule.copy(protocol = "udp\n"))) {
            assertFalse(settings.copy(forwards = listOf(rule, bad)).valid(nat))
        }
        val max = (1..32).map { PortForward(it, 65536 - it, "tcp") }
        assertTrue(settings.copy(forwards = max).valid(nat))
        assertFalse(settings.copy(forwards = max + rule).valid(nat))
        assertFalse(mapped.valid(before))
        assertFalse(mapped.copy(network = "none").valid(nat))
        assertFalse(settings.copy(network = "none").valid(nat.copy(settings = mapped)))
    }

    @Test fun onlyPublishingNewOrChangedPortsRequiresTheGuestName() {
        val nat = before.copy(canNetwork = true)
        val mapped = settings.copy(forwards = listOf(PortForward(2222, 22, "tcp")))
        assertFalse(nat.allows(GuestAction.SAVE, "", guest, mapped))
        assertFalse(nat.allows(GuestAction.SAVE, "other", guest, mapped))
        assertTrue(nat.allows(GuestAction.SAVE, guest.name, guest, mapped))
        assertFalse(nat.allows(GuestAction.SAVE, guest.name, running, mapped))
        val stored = nat.copy(settings = mapped)
        assertTrue(stored.allows(GuestAction.SAVE, "", guest, settings))
        assertTrue(stored.allows(GuestAction.SAVE, "", guest, mapped.copy(hostname = "other")))
        assertFalse(stored.allows(GuestAction.SAVE, "", guest,
            mapped.copy(forwards = listOf(PortForward(2222, 2223, "tcp")))))
    }

    @Test fun dnsMemoryAndHostnameInputsAreBounded() {
        for (value in listOf("a", "1.1.1.1,", "256.0.0.1", "1.1.1.1\nkey=1", "0.0.0.0", "224.1.1.1", "01.2.3.4"))
            assertFalse(settings.copy(dns = value).valid(before))
        assertTrue(settings.copy(dns = "192.168.1.20,1.1.1.1").valid(before))
        for (value in listOf("", "not valid", "hi-", "-no", "x\nname=k", "a".repeat(64)))
            assertFalse(settings.copy(hostname = value).valid(before))
        assertTrue(settings.copy(memoryMiB = 768).valid(before))
        assertFalse(settings.copy(memoryMiB = 768).valid(before.copy(hasMemory = false)))
        assertFalse(settings.copy(memoryMiB = 255).valid(before))
        assertFalse(settings.copy(memoryMiB = 65537).valid(before))
    }

    @Test fun statusUsesExpectedPidAndOnlyTheNormalGuestAccount() = runBlocking {
        val output = """{"name":"debian-13","pid":42,"uptime":"1m","ip":"172.29.2.15","ram_limit_kb":786432}
disk 16382888 15463296
init running
access /home/debian/projects rw
access /sdcard denied
pid    1 systemd
pid   33 sh
"""
        val share = ProjectsShare("/data/local/antigem/ubuntu-26.04", "ubuntu", 10459)
        val info = Droidspaces.Details(running, "NAT", "systemd", true, false, listOf(GuestSystem.TRIXIE.account))
        val ds = Droidspaces { cmd, _ ->
            assertTrue(cmd.contains("--user=debian run") && cmd.contains("= '42'"))
            assertFalse(cmd.contains("sudo") || cmd.contains(" start") || cmd.contains("args="))
            output
        }
        val stats = ds.vitals(info, share, before)
        assertEquals("denied", stats.access["/sdcard"])
        assertEquals("rw", stats.access["/home/debian/projects"])
        assertEquals(15463296L, stats.freeKb)
        assertEquals(786432L, stats.limitKb)
        assertEquals(listOf("1 systemd", "33 sh"), stats.processes)
        assertTrue(runCatching { GuestVitals.parse(running.copy(pid = 43), output) }.isFailure)
        assertTrue(runCatching { ds.vitals(info.copy(users = emptyList()), share, before) }.isFailure)
    }

    @Test fun managedStartAndImageChangesUseTheSameLock() = runBlocking {
        val ds = Droidspaces { command, _ ->
            assertTrue(command.contains("flock -n 9 || exit 48"))
            assertTrue(command.contains("flock -n 8 || exit 48"))
            assertTrue(command.contains("start >/dev/null 9<&- 8<&-"))
            assertTrue(command.endsWith("9<'${Droidspaces.BASE}/Containers/debian-13'"))
            ""
        }
        ds.start(guest, ProjectsShare("/data/local/antigem/ubuntu-26.04", "ubuntu", 10459))
    }

    @Test fun readImageAndDirectoryReports() {
        val json = """{"revision":"r","settings":{"hostname":"debian-13","dns":"","memoryMiB":0,"shares":["sdcard"]},"hasMemory":true,"available":["sdcard","Download","Pictures"],"isolated":true,"image":17179869184,"allocated":1073741824,"free":68719476736,"backup":0,"saved":0}"""
        assertEquals(before.copy(revision = "r"), Json.decodeFromString<GuestOptions>(json))
        assertEquals(0L, Json.decodeFromString<GuestOptions>(json.replace("17179869184", "0")).image)
    }
}
