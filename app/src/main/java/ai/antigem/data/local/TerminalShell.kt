package ai.antigem.data.local

import java.io.File

/** Only these executable names may reach a remote command, even after restoring preferences. */
enum class TerminalShell(val executable: String?) {
    SYSTEM(null), BASH("bash"), ZSH("zsh"), FISH("fish"), NUSHELL("nu");

    companion object {
        fun fromSaved(value: String?): TerminalShell = entries.firstOrNull { it.name == value } ?: SYSTEM
    }

    fun termuxBinary(path: String): String? = executable?.let { name ->
        path.splitToSequence(':').filter { it.startsWith('/') }
            .map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }

    // Resolve inside the target environment. Pass the program and login flag as separate
    // arguments so tmux doesn't run a command string. No arguments preserves tmux defaults.
    val resolveArgs: String get() {
        val name = executable ?: return ""
        return "set --; ag_shell=\$(command -v $name 2>/dev/null) || ag_shell=''; " +
            "case \"\$ag_shell\" in /*) if [ -f \"\$ag_shell\" ] && [ -x \"\$ag_shell\" ]; " +
            "then set -- \"\$ag_shell\" -l; fi ;; esac; "
    }

    // Resolve the interactive shell inside the selected chroot before the Bash-only quick command hook.
    internal fun withLogin(login: String): String = if (this == SYSTEM) login else
        resolveArgs + "if [ \"\$#\" -gt 0 ]; then export SHELL=\"\$1\"; fi; set --; " + login

    val tmuxArgs: String get() = if (this == SYSTEM) "" else " \"\$@\""

    val plainSsh: String get() = if (this == SYSTEM) "\${SHELL:-sh}"
        else "if [ \"\$#\" -gt 0 ]; then exec \"\$@\"; else exec \"\${SHELL:-sh}\" -i; fi"
}
