package ai.antigem.data.local.droidspaces

import org.junit.Assert.*
import org.junit.Test

class GuestPortsTest {
    private val first = PortForward(8080, 80, "tcp6")
    private val block = PortBlock(first, 8082)
    private val settings = GuestSettings("ubuntu-2404", "", 0, emptyList())
    private val nat = GuestOptions("test", settings, false, emptyList(), true, 1, 0, 0, 0, 0,
        canNetwork = true, hasIpv6 = true, hasIpv6Ports = true)

    @Test fun oneToOneMappingAndStableReviewOrder() {
        assertEquals("TCP · IPv6  8080–8082 → 80–82", block.label)
        assertEquals("TCP · IPv6  8080 → 80", first.label)
        assertEquals(PortForward(8081, 81, "tcp6"), block.expand()[1])
        val blocks = listOf(block, PortBlock(PortForward(8083, 83, "tcp")),
            PortBlock(PortForward(8084, 85, "tcp")), PortBlock(PortForward(8086, 86, "tcp")))
        val rules = blocks.flatMap { it.expand() }
        assertEquals(blocks, rules.portBlocks())
        assertEquals(rules, rules.portBlocks().flatMap { it.expand() })
        assertEquals(emptyList<PortBlock>(), emptyList<PortForward>().portBlocks())
    }

    @Test fun emptyGuestUsesThePhonePortsAndAnUnfinishedRangeIsInvalid() {
        val same = PortBlock.fromFields("udp6", "9000", "9002", "")
        assertEquals(listOf(9000, 9001, 9002), same.expand().map { it.guest })
        assertEquals(PortForward(53, 53, "udp"), PortBlock.fromFields("udp", "53", null, "").first)
        assertEquals(block, PortBlock.fromFields("tcp6", "8080", "8082", "80"))
        assertFalse(PortBlock.fromFields("tcp", "80", "", "").valid())
        assertFalse(PortBlock.fromFields("tcp", "", "8082", "80").valid())
        assertFalse(PortBlock.fromFields("tcp", "8080", null, "0").valid())
    }

    @Test fun checkBothEndsBeforeExpansion() {
        for (invalid in listOf(block.copy(lastHost = 8079), block.copy(lastHost = 65536),
            block.copy(first = first.copy(guest = 65534)), block.copy(first = first.copy(host = 0)),
            block.copy(first = first.copy(protocol = "udp66")))) {
            assertFalse(invalid.valid())
            assertTrue(runCatching { invalid.expand() }.isFailure)
        }
        val max = PortBlock(PortForward(65504, 65504, "udp6"), 65535)
        assertEquals(32, max.expand().size)
        assertEquals(65535, max.expand().last().guest)
        assertTrue(runCatching { block.copy(lastHost = 8112).expand() }.isFailure)
        assertTrue(block.overlaps(first.copy(host = 8081, guest = 1)))
        assertTrue(block.overlaps(first.copy(host = 1, guest = 82)))
        assertFalse(block.overlaps(first.copy(protocol = "udp6")))
        assertFalse(block.overlaps(first.copy(protocol = "tcp")))
    }

    @Test fun ipv6NeedsNatAndFiltersAndCanBeRemovedAfterAKernelChange() {
        val rules = block.expand() + first.copy(protocol = "tcp") + first.copy(protocol = "udp6")
        val edit = settings.copy(forwards = rules)
        assertTrue(edit.valid(nat))
        assertTrue(nat.needsName(GuestAction.SAVE, edit))
        assertFalse(edit.valid(nat.copy(hasIpv6Ports = false)))
        assertFalse(edit.valid(nat.copy(hasIpv6 = false)))
        assertFalse(edit.copy(disableIpv6 = true).valid(nat.copy(settings = edit)))
        assertFalse(edit.copy(network = "none").valid(nat))
        val changed = nat.copy(settings = edit, hasIpv6Ports = false)
        assertTrue(edit.copy(hostname = "other").valid(changed))
        assertTrue(settings.copy(disableIpv6 = true).valid(changed))
        assertFalse(changed.needsName(GuestAction.SAVE, settings))
        assertFalse(edit.copy(forwards = rules + first.copy(host = 8081)).valid(nat))
    }
}
