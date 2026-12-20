package ai.antigem.data.local.droidspaces

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GuestResourcesTest {
    private val cpus = listOf(CpuCore(0, 2265), CpuCore(1, 2265), CpuCore(3), CpuCore(4))
    private val target = SetupTarget(ProjectsShare("/data/local/linux", "ubuntu", 10459),
        EngineChecks(setOf("memory_limit", "cpu_pinning", "swap_limit")),
        SetupStorage(120L shl 30, "f2fs", listOf("sdcard"), cpus))
    private val state = target.limits(true)
    private val initial = target.initial(GuestSystem.NOBLE, emptySet())
    private val saved = initial.effective.withMemory(1024)
    private val pinned = ResourceLimits(listOf(0, 1, 3), allowSwap = true)

    @Test fun installationAndEditorUseTheSameLimitsForBothTypes() {
        for (privileged in listOf(false, true)) {
            val item = initial.copy(settings = saved.copy(limits = pinned), privileged = privileged)
            val snapshot = target.limits(!privileged)
            assertTrue(item.validConfig(target))
            assertTrue(item.effective.valid(snapshot))
            assertEquals(cpus, snapshot.resources.online)
            val payload = Json.parseToJsonElement(item.request(GuestSystem.NOBLE)).jsonObject
            assertEquals(item.effective, Json.decodeFromJsonElement<GuestSettings>(payload.getValue("settings")))
        }
    }

    @Test fun swapDependsOnRamAndKernel() {
        val settings = saved.copy(limits = pinned)
        assertFalse(settings.copy(memoryMiB = 0).valid(state))
        assertFalse(settings.valid(state.copy(resources = state.resources.copy(swap = false))))
        assertTrue(settings.withMemory(512).limits.allowSwap)
        val clear = settings.withMemory(0)
        assertFalse(clear.limits.allowSwap)
        assertTrue(clear.valid(state))
        assertEquals(pinned.cores, clear.limits.cores)
    }

    @Test fun selectionUsesCpuIdsAndLinuxRangeFormat() {
        val candidate = pinned.toggleCore(0).toggleCore(4).toggleCore(0)
        assertEquals("0-1,3-4", candidate.cpuList)
        assertTrue(candidate.validCores(state.resources))
        for (cores in listOf(listOf(1, 0), listOf(0, 0), listOf(-1), listOf(2), listOf(5)))
            assertFalse(ResourceLimits(cores).validCores(state.resources))
        assertFalse(pinned.validCores(state.resources.copy(online = emptyList())))
        val longList = (0..160 step 2).toList()
        assertFalse(ResourceLimits(longList).validCores(state.resources.copy(online = longList.map { CpuCore(it) })))
        assertTrue(ResourceLimits().validCores(ResourceCaps()))
    }

    @Test fun optionalControllersAreGatedAndBounded() {
        val full = state.copy(resources = state.resources.copy(quota = true, pids = true))
        for (units in listOf(-1, 0, 1, 8, 9)) {
            val next = saved.copy(limits = ResourceLimits(halfCores = units))
            assertEquals(units == 0, next.valid(state))
            assertEquals(units in 0..8, next.valid(full))
        }
        for (count in listOf(-1, 0, 1, 15, 16, 512, 4194304, 4194305)) {
            val next = saved.copy(limits = ResourceLimits(tasks = count))
            assertEquals(count == 0, next.valid(state))
            assertEquals(count == 0 || count in 16..4194304, next.valid(full))
        }
    }

    @Test fun preserveCustomAndStaleLimitsAcrossUnrelatedEdits() {
        val previous = saved.copy(limits = pinned)
        val old = state.copy(resources = ResourceCaps(), settings = previous)
        assertTrue(previous.copy(hostname = "renamed").valid(old))
        assertTrue(saved.valid(old))
        val custom = old.copy(resources = ResourceCaps(custom = true))
        assertFalse(saved.valid(custom))
        assertFalse(previous.withMemory(0).valid(custom))
        assertTrue(previous.copy(hostname = "renamed").valid(custom))
    }

    @Test fun compareOnlyKnownLiveValuesAndIgnoreSwapWhenRamIsUnlimited() {
        val running = Droidspaces.Container("ubuntu-2404", 123)
        val head = """"name":"ubuntu-2404","pid":123"""
        val info = GuestVitals.parse(running,
            """{$head,"ram_limit_kb":1048576,"cpuset_cpus":"0-1,3","swap_allowed":1,"cpu_quota":150000,"cpu_period":100000,"pids_limit":200}""")
        val settings = saved.copy(limits = pinned.copy(halfCores = 3, tasks = 200))
        assertFalse(info.differsFrom(settings))
        assertTrue(info.copy(activeCores = "").differsFrom(settings))
        assertTrue(info.copy(cpuBudget = 2.0).differsFrom(settings))
        assertTrue(info.copy(taskLimit = 0).differsFrom(settings))
        assertTrue(info.copy(swapAllowed = false).differsFrom(settings))
        assertTrue(info.copy(limitKb = 0).differsFrom(settings))
        assertFalse(GuestVitals.parse(running, "{$head}").differsFrom(settings))
        assertFalse(GuestVitals.parse(running, """{$head,"swap_allowed":1,"ram_limit_kb":0}""")
            .differsFrom(saved.withMemory(0)))
    }
}
