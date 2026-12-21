package ai.antigem.data.local.droidspaces

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GuestSetupTest {
    private val caps = EngineChecks.parse("""{"version":"7.6.0","requirements_met":1,"root":1,"kernel_version":1,"pid_ns":1,"mnt_ns":1,"uts_ns":1,"ipc_ns":1,"pivot_root":1,"procfs":1,"sysfs":1,"seccomp":1,"user_ns":1,"cgroup2":1,"cgroup_ns":1,"net_ns":1,"veth":1,"bridge":0,"pty":1,"devpts":1,"ext4":1,"loop":1,"idmapped_binds":1}""")
    private val target = SetupTarget(ProjectsShare("/data/local/linux", "ubuntu", 10459), caps,
        SetupStorage(100L shl 30, "f2fs", listOf("sdcard", "Download")))
    private val image = RootfsImage.fallback
    private val draft = target.initial(GuestSystem.NOBLE, setOf("UBUNTU-2404"))

    @Test fun allProfilesUseOneDraftAndOnlySupportedArchivesAreAccepted() {
        for (profile in GuestSystem.entries.filterNot { it.router }) {
            val item = target.initial(profile, emptySet())
            assertTrue(item.ready(target, image.copy(system = profile), emptySet()))
            assertFalse(item.privileged)
            assertTrue(item.settings.disableIpv6)
            assertEquals("nat", item.settings.network)
            assertEquals(listOf("sdcard"), item.settings.shares)
        }
        assertFalse(draft.ready(target, image.copy(system = null), emptySet()))
        val custom = image.copy(source = RootfsSource("My mirror", "https://example.org/rootfs.json"))
        assertFalse(draft.ready(target, custom, emptySet()))
        assertTrue(draft.copy(trusted = true).ready(target, custom, emptySet()))
    }

    @Test fun hostnameFollowsTheNameUntilOverridden() {
        assertEquals("ubuntu-2404-2", draft.name)
        assertFalse(draft.ready(target, image, setOf(draft.name.uppercase())))
        val renamed = draft.copy(name = "work")
        assertEquals("work", renamed.effective.hostname)
        val fixed = renamed.copy(settings = draft.settings.copy(hostname = "studio"))
        assertEquals("studio", fixed.copy(name = "lab").effective.hostname)
        assertFalse(draft.copy(settings = draft.settings.copy(hostname = "bad host")).validIdentity)
        assertFalse(draft.copy(name = "../bad").validIdentity)
        val request = Json.parseToJsonElement(fixed.request(GuestSystem.NOBLE)).jsonObject
        assertEquals("studio", request.getValue("settings").jsonObject.getValue("hostname").jsonPrimitive.content)
    }

    @Test fun noSilentTypeOrImageFallback() {
        val limited = target.copy(checks = EngineChecks(caps.passed - "user_ns" - "loop"))
        assertFalse(draft.validType(limited))
        assertFalse(draft.validStorage(limited))
        val shared = draft.copy(privileged = true, sparse = false)
        assertTrue(shared.ready(limited, image, emptySet()))
        assertFalse(shared.validType(target.copy(share = requireNotNull(target.share).copy(owner = 1000))))
        for (n in listOf("", "0", "3", "513", "-1", "5G")) assertFalse(draft.copy(sizeText = n).validStorage(target))
        for (n in listOf("4", "8", "99", "512")) assertTrue(draft.copy(sizeText = n).validStorage(target))
        assertEquals(0, shared.size)
    }

    @Test fun confirmAndSerializeIPv6RangeAsIndividualForwards() {
        val supported = target.copy(checks = EngineChecks(caps.passed + "ipv6_nat"),
            storage = target.storage.copy(hasIpv6Ports = true))
        val rules = PortBlock(PortForward(5000, 4000, "udp6"), 5002).expand()
        val edit = draft.copy(settings = draft.settings.copy(disableIpv6 = false, forwards = rules))
        assertFalse(edit.ready(supported, image, emptySet()))
        val confirmed = edit.copy(confirmation = edit.name)
        assertTrue(confirmed.ready(supported, image, emptySet()))
        assertFalse(confirmed.ready(supported.copy(storage = target.storage), image, emptySet()))
        assertFalse(confirmed.ready(supported.copy(checks = caps), image, emptySet()))
        val encoded = Json.parseToJsonElement(confirmed.request(GuestSystem.NOBLE)).jsonObject
            .getValue("settings").jsonObject.getValue("forwards").jsonArray
        assertEquals(3, encoded.size)
        assertEquals(5001, encoded[1].jsonObject.getValue("host").jsonPrimitive.int)
        assertEquals(4001, encoded[1].jsonObject.getValue("guest").jsonPrimitive.int)
        assertEquals("udp6", encoded[1].jsonObject.getValue("protocol").jsonPrimitive.content)
    }

    @Test fun confirmForwardingAndRecheckCapabilities() {
        val rules = listOf(PortForward(8282, 80, "tcp"))
        val item = draft.copy(settings = draft.settings.copy(forwards = rules))
        assertFalse(item.ready(target, image, emptySet()))
        val confirmed = item.copy(confirmation = item.name)
        assertTrue(confirmed.ready(target, image, emptySet()))
        assertFalse(confirmed.copy(name = "renamed").ready(target, image, emptySet()))
        assertFalse(confirmed.copy(settings = item.settings.copy(network = "none")).validConfig(target))
        assertFalse(draft.copy(settings = draft.settings.copy(memoryMiB = 1024)).validConfig(target))
        assertFalse(draft.copy(settings = draft.settings.copy(disableIpv6 = false)).validConfig(target))
        assertFalse(draft.copy(settings = draft.settings.copy(shares = listOf("Movies"))).validConfig(target))
    }
}
