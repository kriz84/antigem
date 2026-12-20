package ai.antigem.data.local.droidspaces

import kotlinx.serialization.Serializable

@Serializable
internal data class CpuCore(val id: Int, val maxMHz: Int = 0)

@Serializable
internal data class ResourceCaps(
    val online: List<CpuCore> = emptyList(),
    val pinning: Boolean = false,
    val swap: Boolean = false,
    val quota: Boolean = false,
    val pids: Boolean = false,
    val custom: Boolean = false
) {
    val canPin get() = pinning && online.isNotEmpty()
    val canLimitTime get() = quota && online.isNotEmpty()
}

/** Empty cores lets the kernel schedule the guest freely, including on CPUs coming online later. */
@Serializable
internal data class ResourceLimits(
    val cores: List<Int> = emptyList(),
    val allowSwap: Boolean = false,
    val halfCores: Int = 0,
    val tasks: Int = 0
) {
    fun toggleCore(id: Int) = copy(cores = if (id in cores) cores - id else (cores + id).sorted())

    val cpuList: String get() = buildString {
        var i = 0
        while (i < cores.size) {
            if (i > 0) append(',')
            val start = cores[i]
            while (i < cores.lastIndex && cores[i + 1] == cores[i] + 1) i++
            append(start)
            if (cores[i] != start) append("-${cores[i]}")
            i++
        }
    }

    fun valid(initial: GuestOptions, memoryMiB: Long): Boolean {
        val caps = initial.resources
        val old = initial.settings.limits
        if (caps.custom) return this == old && memoryMiB == initial.settings.memoryMiB
        if (allowSwap && (memoryMiB == 0L || !old.allowSwap && !caps.swap)) return false
        if (tasks != old.tasks && tasks != 0 && (!caps.pids || tasks !in taskRange)) return false
        if (halfCores != old.halfCores && halfCores != 0 &&
            (!caps.canLimitTime || halfCores !in 1..(caps.online.size * 2))) return false
        return cores == old.cores || validCores(caps)
    }

    fun validCores(caps: ResourceCaps): Boolean {
        if (cores.isEmpty()) return true
        return caps.canPin && cores.size <= caps.online.size && cores.zipWithNext().all { (a, b) -> a < b } &&
            cores.all { id -> id in 0..1023 && caps.online.any { it.id == id } } && cpuList.length < 128
    }

    companion object {
        val taskRange = 16..4_194_304
    }
}
