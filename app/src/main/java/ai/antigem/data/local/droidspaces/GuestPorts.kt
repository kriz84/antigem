package ai.antigem.data.local.droidspaces

import kotlinx.serialization.Serializable

@Serializable
internal data class PortForward(val host: Int, val guest: Int, val protocol: String) {
    val ipv6 get() = protocol == "tcp6" || protocol == "udp6"
    val transport get() = protocol.removeSuffix("6")
    val family get() = if (ipv6) "IPv6" else "IPv4"
    val label get() = PortBlock(this).label
    fun overlaps(other: PortForward) = protocol == other.protocol && (host == other.host || guest == other.guest)
    fun valid() = (protocol == "tcp" || protocol == "udp" || ipv6) && host in 1..65535 && guest in 1..65535

    companion object {
        const val MAX_RULES = 32
    }
}

// 7.6.0 passes a DNAT pool without a base port to iptables. Keep one exact
// destination per source port on disk, including after a guest type change.
internal data class PortBlock(val first: PortForward, val lastHost: Int = first.host) {
    val size get() = lastHost - first.host + 1
    val lastGuest get() = first.guest + (lastHost - first.host)
    val label get() = "${first.transport.uppercase()} · ${first.family}  " +
        if (size == 1) "${first.host} → ${first.guest}"
        else "${first.host}–$lastHost → ${first.guest}–$lastGuest"

    fun valid() = first.valid() && lastHost in first.host..65535 && lastGuest <= 65535

    fun expand(): List<PortForward> {
        require(valid() && size <= PortForward.MAX_RULES)
        return List(size) { first.copy(host = first.host + it, guest = first.guest + it) }
    }

    fun overlaps(rule: PortForward) = rule.protocol == first.protocol &&
        (rule.host in first.host..lastHost || rule.guest in first.guest..lastGuest)

    companion object {
        // A missing end selects a single port. An empty end is an unfinished range.
        fun fromFields(protocol: String, host: String, end: String?, guest: String): PortBlock {
            val start = host.toIntOrNull() ?: 0
            val target = if (guest.isEmpty()) start else guest.toIntOrNull() ?: 0
            return PortBlock(PortForward(start, target, protocol), if (end == null) start else end.toIntOrNull() ?: 0)
        }
    }
}

/** Reconstruct only contiguous, same-family, same-protocol pairs in the saved order. */
internal fun List<PortForward>.portBlocks(): List<PortBlock> {
    val blocks = mutableListOf<PortBlock>()
    for (rule in this) {
        val previous = blocks.lastOrNull()
        if (previous != null && previous.first.protocol == rule.protocol &&
            previous.lastHost + 1 == rule.host && previous.lastGuest + 1 == rule.guest) {
            blocks[blocks.lastIndex] = previous.copy(lastHost = rule.host)
        } else blocks += PortBlock(rule)
    }
    return blocks
}
