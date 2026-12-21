package ai.antigem.data.local.droidspaces

import ai.antigem.data.ide.RunCommand
import kotlinx.serialization.json.*

/** A manually refreshed snapshot. Never read a root account's access bits or process arguments. */
internal data class GuestVitals(
    val uptime: String, val ip: String, val ramKb: Long?, val limitKb: Long?, val cpuPermill: Int?,
    val diskKb: Long?, val freeKb: Long?, val initState: String?, val access: Map<String, String>,
    val processes: List<String>,
    val activeCores: String? = null, val swapAllowed: Boolean? = null,
    val cpuBudget: Double? = null, val taskLimit: Long? = null,
    val owners: Map<String, Int> = emptyMap()
) {
    /** Missing fields are unknown. Do not flag them as a conflicting kernel limit. */
    fun differsFrom(saved: GuestSettings): Boolean =
        limitKb != null && limitKb != saved.memoryMiB * 1024 ||
            activeCores != null && activeCores != saved.limits.cpuList ||
            saved.memoryMiB > 0 && swapAllowed != null && swapAllowed != saved.limits.allowSwap ||
            cpuBudget != null && cpuBudget != saved.limits.halfCores / 2.0 ||
            taskLimit != null && taskLimit != saved.limits.tasks.toLong()

    companion object {
        internal fun command(details: Droidspaces.Details, share: ProjectsShare?, options: GuestOptions): String {
            val guest = details.container
            if (guest.router) {
                require(details.unprivileged == true && !details.extendedAccess && details.init == "procd")
                val script = """
                    [ "$(cat /proc/1/comm)" = procd ] || exit 45
                    printf 'init procd\n'
                    df -kP / | awk 'NR==2 {print "disk",$2,$4}'
                """.trimIndent()
                val router = Droidspaces.named(guest)
                return Droidspaces.workspaceGuard(guest, null) + Droidspaces.guard(guest) +
                    "; $router --json info && exec $router run -- /bin/sh -c ${RunCommand.quote(script)}"
            }
            val user = Droidspaces.setupAccount(details, share) ?: throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
            val named = Droidspaces.named(guest)
            val paths = listOf("/home/${user.name}/projects") + options.settings.shares.map {
                require(it in GuestSettings.folders)
                GuestSettings.mount(it)
            } + options.settings.mounts.map { require(GuestMount.validTarget(it.target)); it.target }
            val script = $$"""
                export LC_ALL=C PATH=/usr/sbin:/usr/bin:/sbin:/bin
                [ "$(id -u)" = '$${user.uid}' ] && [ "$(cat /proc/1/comm)" = systemd ] || exit 45
                df -kP / | awk 'NR==2 {print "disk",$2,$4}'
                printf 'init %s\n' "$(systemctl is-system-running 2>/dev/null)"
                mounted=$(awk '{print $5}' /proc/self/mountinfo | sed 's/\\040/ /g')
                for p in $${paths.joinToString(" ") { RunCommand.quote(it) }}; do
                    mode=absent
                    if printf '%s\n' "$mounted" | grep -Fxq -- "$p"; then
                        owner=$(stat -c %u -- "$p" 2>/dev/null) && printf 'owner %s %s\n' "$owner" "$p"
                        mode=denied
                        if [ -x "$p" ] && ls -A -- "$p" >/dev/null 2>&1; then
                            if [ -w "$p" ]; then mode=rw; else mode=ro; fi
                        fi
                    fi
                    printf 'access %s %s\n' "$p" "$mode"
                done
                ps -e -o pid=,comm= 2>/dev/null | head -n 100 | sed 's/^/pid /'
            """.trimIndent()
            return Droidspaces.workspaceGuard(guest, share) + Droidspaces.guard(guest) +
                "; $named --json info && exec $named --user=${user.name} run -- /bin/sh -c ${RunCommand.quote(script)}"
        }

        internal fun parse(guest: Droidspaces.Container, output: String): GuestVitals {
            val rows = output.trimEnd().lines()
            val info = Json.parseToJsonElement(rows.first()).jsonObject
            if (guest.pid == null || info["pid"]?.jsonPrimitive?.intOrNull != guest.pid ||
                info["name"]?.jsonPrimitive?.content != guest.name) throw Droidspaces.Failure(Droidspaces.Problem.CHANGED)
            val disk = rows.firstOrNull { it.startsWith("disk ") }?.split(' ')
            val init = rows.firstOrNull { it.startsWith("init ") }?.substringAfter(' ')
                ?.takeIf { it.matches(Regex("[a-z-]{1,24}")) }
            val permissions = rows.filter { it.startsWith("access ") }.mapNotNull { line ->
                val mode = line.substringAfterLast(' ')
                val path = line.removePrefix("access ").substringBeforeLast(' ')
                if (path.startsWith('/') && mode in listOf("ro", "rw", "denied", "absent")) path to mode else null
            }.toMap()
            val owners = rows.filter { it.startsWith("owner ") }.mapNotNull { line ->
                val parts = line.split(' ', limit = 3)
                if (parts.size != 3 || !parts[2].startsWith('/')) null
                else parts[1].toIntOrNull()?.takeIf { it >= 0 }?.let { parts[2] to it }
            }.toMap()
            val proc = rows.filter { it.startsWith("pid ") }.take(100)
                .map { it.drop(4).trim().take(32) }.filter { it.matches(Regex("[0-9]+ +[ -~]+")) }
            val quota = info["cpu_quota"]?.jsonPrimitive?.longOrNull
            val period = info["cpu_period"]?.jsonPrimitive?.longOrNull
            return GuestVitals(
                info["uptime"]?.jsonPrimitive?.content.orEmpty().take(32),
                info["ip"]?.jsonPrimitive?.content.orEmpty().take(48),
                info["ram_used_kb"]?.jsonPrimitive?.longOrNull,
                info["ram_limit_kb"]?.jsonPrimitive?.longOrNull,
                info["cpu_permill"]?.jsonPrimitive?.intOrNull,
                disk?.getOrNull(1)?.toLongOrNull(), disk?.getOrNull(2)?.toLongOrNull(), init, permissions, proc,
                activeCores = info["cpuset_cpus"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.matches(Regex("[0-9,-]{0,127}")) },
                swapAllowed = when (info["swap_allowed"]?.jsonPrimitive?.intOrNull) {
                    0 -> false
                    1 -> true
                    else -> null
                },
                cpuBudget = when {
                    quota == 0L -> 0.0
                    quota != null && quota > 0 && period != null && period > 0 -> quota.toDouble() / period
                    else -> null
                },
                owners = owners,
                taskLimit = info["pids_limit"]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 }
            )
        }
    }
}
