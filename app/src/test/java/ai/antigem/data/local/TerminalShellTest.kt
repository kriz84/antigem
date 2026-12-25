package ai.antigem.data.local

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TerminalShellTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyKnownChoicesCanBecomeCommands() {
        assertEquals(TerminalShell.SYSTEM, TerminalShell.fromSaved(null))
        assertEquals(TerminalShell.SYSTEM, TerminalShell.fromSaved("bash; echo unexpected"))
        for (shell in TerminalShell.entries) assertEquals(shell, TerminalShell.fromSaved(shell.name))
        assertEquals("", TerminalShell.SYSTEM.tmuxArgs)
        assertEquals("", TerminalShell.SYSTEM.resolveArgs)
    }

    @Test fun localChoiceSurvivesMissingBinaryAndPicksUpLaterInstallation() {
        val shell = TerminalShell.fromSaved("NUSHELL")
        val dir = temp.newFolder("local bin")
        assertNull(shell.termuxBinary(dir.path))
        val binary = File(dir, "nu")
        binary.writeText("#!/bin/sh\n")
        assumeTrue(binary.setExecutable(true) && binary.canExecute())
        assertEquals(binary.absolutePath, shell.termuxBinary(dir.path))
        assertNull(TerminalShell.SYSTEM.termuxBinary(dir.path))
    }

    @Test fun remoteMissingShellLeavesTmuxDefaultsAndPlainSshFallsBack() {
        val bin = temp.newFolder("remote bin")
        val shell = TerminalShell.FISH
        // A shell function captures argv without needing a network connection or a tmux server.
        val tmux = "tmux() { printf '%s' \"\$#|\$1|\$2\"; }; tmux${shell.tmuxArgs}"
        assertEquals("0||", remote(bin, shell.resolveArgs + tmux))
        assertEquals("fallback -i", remote(bin, shell.resolveArgs + shell.plainSsh))
        val fish = File(bin, "fish")
        fish.writeText("#!/bin/sh\necho fish \"\$@\"\n")
        assumeTrue(fish.setExecutable(true) && fish.canExecute())
        assertEquals("2|${fish.absolutePath}|-l", remote(bin, shell.resolveArgs + tmux))
        assertEquals("fish -l", remote(bin, shell.resolveArgs + shell.plainSsh))
    }

    @Test fun chrootLoginSeesItsOwnShellOrTheDefaultAndNoExtraArgs() {
        val bin = temp.newFolder("guest bin")
        val login = "exec \"\$SHELL\" -l \"\$#\""
        assertEquals(login, TerminalShell.SYSTEM.withLogin(login))
        val script = TerminalShell.FISH.withLogin(login)
        assertEquals("fallback -l 0", remote(bin, script))
        val fish = File(bin, "fish")
        fish.writeText("#!/bin/sh\necho fish \"\$@\"\n")
        assumeTrue(fish.setExecutable(true) && fish.canExecute())
        assertEquals("fish -l 0", remote(bin, script))
    }

    private fun remote(bin: File, script: String): String {
        assumeTrue(File("/bin/sh").canExecute())
        val fallback = File(bin, "login")
        fallback.writeText("#!/bin/sh\necho fallback \"\$@\"\n")
        assumeTrue(fallback.setExecutable(true) && fallback.canExecute())
        val process = ProcessBuilder("/bin/sh", "-c", script).apply {
            environment()["PATH"] = bin.absolutePath
            environment()["SHELL"] = fallback.absolutePath
        }.redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        assertEquals(output, 0, process.waitFor())
        return output
    }
}
