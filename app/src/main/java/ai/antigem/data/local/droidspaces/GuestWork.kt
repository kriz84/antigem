package ai.antigem.data.local.droidspaces

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One object per PTY launch, even when Run restarts the same profile in the same tab.
 * Keep no command, user-supplied title, terminal contents or reference to the PTY. */
internal class GuestWork(
    guest: Droidspaces.Container,
    val kind: Kind,
    val agent: GuestAgent? = null
) {
    enum class Kind { TERMINAL, RUN, INSTALL, SERVICE, PASSWORD }

    val instance = Instance(guest)

    data class Instance(val name: String, val pid: Int) {
        constructor(guest: Droidspaces.Container) : this(guest.name, requireNotNull(guest.pid))
    }
}

internal fun Set<GuestWork>.forGuest(guest: Droidspaces.Container): Set<GuestWork> =
    filterTo(mutableSetOf()) { it.instance.name == guest.name && it.instance.pid == guest.pid }

/** The confirmation covers precisely the launches shown to the user. Other guests stay usable. */
internal class GuestWorkTracker {
    private val tasks = MutableStateFlow<Set<GuestWork>>(emptySet())
    val active = tasks.asStateFlow()
    private val stops = mutableSetOf<GuestWork.Instance>()

    @Synchronized
    fun requireAvailable(instance: GuestWork.Instance) {
        if (instance in stops) throw Droidspaces.Failure(Droidspaces.Problem.IN_USE)
    }

    fun launch(work: GuestWork, start: () -> Unit) {
        synchronized(this) {
            requireAvailable(work.instance)
            check(work !in tasks.value)
            tasks.value += work
        }
        try {
            start()
        } catch (e: Throwable) {
            finished(work)
            throw e
        }
    }

    @Synchronized
    fun finished(work: GuestWork) {
        tasks.value -= work
    }

    suspend fun stopping(guest: Droidspaces.Container, reviewed: Set<GuestWork>, stop: suspend () -> Unit) {
        val key = GuestWork.Instance(guest)
        synchronized(this) {
            if (tasks.value.forGuest(guest) != reviewed)
                throw Droidspaces.Failure(Droidspaces.Problem.WORK_CHANGED)
            if (!stops.add(key)) throw Droidspaces.Failure(Droidspaces.Problem.IN_USE)
        }
        try {
            stop()
        } finally {
            synchronized(this) { stops.remove(key) }
        }
    }

    companion object {
        val live = GuestWorkTracker()
    }
}
