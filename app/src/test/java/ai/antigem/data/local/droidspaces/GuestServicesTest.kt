package ai.antigem.data.local.droidspaces

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuestServicesTest {
    private val share = ProjectsShare("/data/local/antigem/ubuntu-26.04", "ubuntu", 10459)
    private val container = Droidspaces.Container("debian-13", 555, profile = GuestSystem.TRIXIE)
    private val user = GuestSystem.TRIXIE.account
    private val guest = Droidspaces.Details(container, "NAT", "systemd", true, false, listOf(user))
    private val unit = ServiceUnit("docker.service", "enabled", "loaded", "active", "running", "Docker daemon")
    private val props = """
        Id=docker.service
        Description=Docker daemon
        LoadState=loaded
        ActiveState=active
        SubState=running
        UnitFileState=enabled
        FragmentPath=/usr/lib/systemd/system/docker.service
        CanStart=yes
        CanStop=yes
        CanReload=yes
        TriggeredBy=docker.socket
        Environment=do-not-display
    """.trimIndent()
    private val info = ServiceUnit.inspect(unit.name, props)

    @Test fun mergesDistinctFileAndRuntimeStatesAndSkipsMissingUnits() {
        val inventory = ServiceUnit.inventory("""
            sshd.service alias -
            docker.service enabled enabled
            apt.service static -
            serial@.service disabled enabled
            a.service masked -
            AG-LOADED
            docker.service loaded active running Docker daemon
            apt.service loaded active exited Package check
            ghost.service not-found inactive dead Ghost
            sshd.service loaded active running Duplicate
            x.service loaded failed failed Example failure
            serial@tty1.service loaded active running Console
            AG-END
        """.trimIndent())
        assertEquals(6, inventory.size)
        assertEquals("x.service", inventory.first().name)
        assertEquals(unit, inventory.single { it.matches(ServiceFilter.ENABLED, "DAEMON") })
        assertEquals(2, inventory.count { it.matches(ServiceFilter.RUNNING) })
        assertFalse(inventory.single { it.static }.running)
        assertTrue(inventory.single { it.masked }.matches(ServiceFilter.MASKED))
        assertTrue(inventory.single { it.template }.matches(ServiceFilter.DISABLED))
        assertTrue(runCatching { ServiceUnit.inventory("AG-LOADED\nx.service loaded active running X") }.isFailure)
    }

    @Test fun safePropertySelectionAndIdentityCheck() {
        assertEquals(unit, info.unit)
        assertEquals("docker.socket", info.properties["TriggeredBy"])
        assertFalse(info.properties.containsKey("Environment"))
        for (bad in listOf(props.replace("Id=docker", "Id=other"), "Id=docker.service", props + "\nId=docker.service",
            props.replace("loaded", "not-found"))) {
            assertTrue(runCatching { ServiceUnit.inspect(unit.name, bad) }.isFailure)
        }
    }

    @Test fun noShellMetacharactersOptionsPatternsPathsOrOtherUnitTypes() {
        val api = GuestServices(guest, share)
        for (bad in listOf("-a.service", "../a.service", "a.service\n", "a;id.service", "a*.service",
            "x$(id).service", "a b.service", "x'bad.service", "ssh.socket", "a".repeat(250) + ".service")) {
            assertTrue(bad, runCatching { api.infoCommand(bad) }.isFailure)
        }
        assertTrue(api.infoCommand("getty@tty1.service").endsWith("-- getty@tty1.service'"))
        assertTrue(runCatching { unit.copy(active = "bad'") }.isFailure)
    }

    @Test fun requiresRunningGuestManagedAccountInitAndWorkspace() {
        for (bad in listOf(guest.copy(init = "init"), guest.copy(container = container.copy(pid = null)),
            guest.copy(users = emptyList()), guest.copy(unprivileged = null), guest.copy(unprivileged = false))) {
            assertTrue(runCatching { GuestServices(bad, share) }.isFailure)
        }
        val privileged = guest.copy(unprivileged = false, users = listOf(user.copy(uid = share.owner)))
        assertEquals(share.owner, GuestServices(privileged, share).user.uid)
        val api = GuestServices(guest, share)
        for (cmd in listOf(api.listCommand(), api.infoCommand(unit.name))) {
            for (marker in listOf(".antigem-projects", "debian-13", "555", "--user=debian run -- ",
                "/proc/1/comm", "id -u", "id -un", "/usr/bin/systemctl --no-pager")) assertTrue(marker, marker in cmd)
            assertFalse(cmd.contains("/usr/bin/sudo"))
            assertFalse(cmd.contains("journalctl"))
        }
    }

    @Test fun runningAndAutostartCanChangeIndependently() {
        assertEquals(setOf(ServiceAction.DISABLE, ServiceAction.STOP, ServiceAction.RELOAD, ServiceAction.RESTART,
            ServiceAction.JOURNAL), ServiceAction.entries.filter(info::permits).toSet())
        val disabled = info.copy(unit = unit.copy(file = "disabled"))
        assertTrue(disabled.permits(ServiceAction.ENABLE))
        assertFalse(disabled.permits(ServiceAction.MASK))
        val failed = disabled.copy(unit = disabled.unit.copy(active = "failed", sub = "failed"))
        assertTrue(failed.permits(ServiceAction.RESET_FAILED))
        assertTrue(failed.permits(ServiceAction.START))
        assertTrue(failed.permits(ServiceAction.MASK))
        assertFalse(failed.copy(properties = mapOf("FragmentPath" to "/etc/systemd/system/docker.service"))
            .permits(ServiceAction.MASK))
        val restricted = info.copy(properties = info.properties + mapOf("RefuseManualStop" to "yes", "CanReload" to "no"))
        for (action in listOf(ServiceAction.STOP, ServiceAction.RELOAD, ServiceAction.RESTART))
            assertFalse(restricted.permits(action))
    }

    @Test fun noImplicitChangesToStaticUnitsMasksOrTemplates() = runBlocking {
        val api = GuestServices(guest, share) { _, _ -> error("templates need no query") }
        val template = api.inspect(ServiceUnit("getty@.service", "enabled"))
        assertFalse(ServiceAction.entries.any(template::permits))
        for (state in listOf("static", "generated", "enabled-runtime", "indirect", "transient")) {
            val current = info.copy(unit = unit.copy(file = state))
            assertFalse(current.permits(ServiceAction.DISABLE))
            assertFalse(current.permits(ServiceAction.ENABLE))
        }
        val masked = info.copy(unit = unit.copy(file = "masked-runtime", load = "masked"))
        assertEquals(setOf(ServiceAction.UNMASK, ServiceAction.JOURNAL), ServiceAction.entries.filter(masked::permits).toSet())
        assertTrue("--runtime unmask -- docker.service" in api.terminalArgs(masked, ServiceAction.UNMASK, 100).last())
    }

    @Test fun staleServiceFileOrPermissionsPreventOpeningTheTerminal() = runBlocking {
        for (changed in listOf(props.replace("enabled", "disabled"), props.replace("running", "exited"),
            props.replace("/usr/lib", "/etc"), props.replace("CanStop=yes", "CanStop=no"))) {
            val api = GuestServices(guest, share) { _, _ -> changed }
            val error = runCatching { api.prepare(info, ServiceAction.STOP, 100) }.exceptionOrNull()
            assertEquals(Droidspaces.Problem.CHANGED, (error as Droidspaces.Failure).problem)
        }
    }

    @Test fun privateTerminalUsesFreshSudoAndBoundsJournalByUnitAndBoot() = runBlocking {
        val api = GuestServices(guest, share) { _, _ -> props }
        val cmd = api.prepare(info, ServiceAction.DISABLE, 100).last()
        for (marker in listOf("--user=debian", "test -t 0", "test -t 1", "UnitFileState=enabled",
            "SubState=running", "/usr/bin/sudo -k -- /usr/bin/systemctl", "disable -- docker.service"))
            assertTrue(marker, marker in cmd)
        assertFalse("--now" in cmd)
        for (limit in GuestServices.journalSizes) {
            val journal = api.prepare(info, ServiceAction.JOURNAL, limit).last()
            assertTrue("journalctl --no-pager --boot=0 --output=short-iso --lines=$limit --unit=docker.service" in journal)
        }
        assertTrue(runCatching { api.prepare(info, ServiceAction.JOURNAL, 5000) }.isFailure)
        assertTrue(runCatching { api.prepare(info, ServiceAction.START, 100) }.isFailure)
    }
}
