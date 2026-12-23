package ai.antigem.data.local.droidspaces

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal fun stopClient(execute: suspend (String, Long) -> String) =
    Droidspaces(stopTool = { it("tool=/test/guestctl\n") }, execute = execute)

internal fun emptyReview(guest: Droidspaces.Container) = GuestProcesses.parse(guest,
    """{"name":"${guest.name}","pid":${guest.pid},"init":"${if (guest.router) "procd" else "systemd"}","complete":true,"processes":[],"revision":"${"b".repeat(64)}"}""")

class GuestProcessesTest {
    private val guest = Droidspaces.Container("lab", 123, profile = GuestSystem.TRIXIE)
    private val hash = "a".repeat(64)
    private val data = """{"name":"lab","pid":123,"init":"systemd","complete":true,"revision":"$hash","processes":[{"pid":7,"name":"tmux"},{"pid":19,"name":"codex"}]}"""

    @Test fun newAppProcessReadsOnlyTheCurrentGuestWithNoRecordedTerminals() = runBlocking {
        val calls = mutableListOf<String>()
        val client = stopClient { cmd, _ -> calls += cmd; data }
        val view = client.processes(guest)
        assertTrue(view.needsConfirmation)
        assertTrue(view.complete)
        assertEquals(listOf(1,7,19), view.entries.map { it.pid })
        assertEquals(listOf("systemd","tmux","codex"), view.entries.map { it.name })
        assertEquals("tool=/test/guestctl\n\"\$tool\" processes 'lab' 123",calls.single())
        assertFalse(emptyReview(guest).needsConfirmation)
    }

    @Test fun incompleteOrInvalidOutputNeverMeansAnIdleGuest() {
        val partial = data.substringBefore("[{").replace("true","false") + "[]}"
        val view = GuestProcesses.parse(guest,partial)
        assertEquals(1,view.entries.single().pid)
        assertFalse(view.complete)
        assertTrue(view.needsConfirmation)
        for (invalid in listOf(data.replace("123","124"), data.replace("lab","test"),
            data.replace(hash,"'; exit 0"), data.replace("19","7"), data.replace("19","1"),
            data.replace("tmux","bad\\nline"), data.replace("tmux","x".repeat(33)), data.dropLast(1))) {
            assertTrue(runCatching { GuestProcesses.parse(guest,invalid) }.isFailure)
        }
    }

    @Test fun processFilterUsesOnlyGuestPidsAndProgramNames() {
        val entries = GuestProcesses.parse(guest,data).entries
        assertEquals("codex", entries.single { it.matches("CoDe") }.name)
        assertEquals("codex", entries.single { it.matches("19") }.name)
        assertTrue(entries.none { it.matches("123") })
        assertTrue(entries.none { it.matches("lab") })
        assertTrue(entries.all { it.matches("") })
    }

    @Test fun stopRechecksTheReviewAndPidBeforeCallingTheEngine() = runBlocking {
        val commands = mutableListOf<String>()
        val client = stopClient { cmd, _ -> commands += cmd; "" }
        val view = GuestProcesses.parse(guest,data.replace("tmux","bad; echo fake"))
        for (other in listOf(guest.copy(pid=124),guest.copy(name="two"),guest.copy(profile=GuestSystem.NOBLE))) {
            val failure = runCatching { client.stop(other, view) }.exceptionOrNull()
            assertEquals(Droidspaces.Problem.CHANGED,(failure as Droidspaces.Failure).problem)
        }
        assertTrue(commands.isEmpty())
        client.stop(guest,view)
        val cmd = commands.single()
        assertTrue(cmd.indexOf("processes 'lab' 123 '$hash' || exit \$?; ") in 0 until cmd.indexOf(" pid)"))
        assertTrue(cmd.indexOf(" pid)") < cmd.indexOf("'lab' stop"))
        assertFalse(cmd.contains("echo fake"))
        assertFalse(cmd.contains("codex"))
    }

    @Test fun changedReviewPreventsStopInAndroidShell() = runBlocking {
        val client = stopClient { cmd, _ ->
            val script = cmd.replace("/test/guestctl", "false").replace(Droidspaces.BINARY, "echo")
            val process = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
            assertEquals(1,process.waitFor())
            assertEquals("", process.inputStream.bufferedReader().readText())
            ""
        }
        client.stop(guest,emptyReview(guest))
    }

    @Test fun routerStillChecksItsClientsUnderTheLock() = runBlocking {
        val router = guest.copy(name="router", profile=GuestSystem.OPENWRT)
        val commands = mutableListOf<String>()
        stopClient { cmd, _ -> commands += cmd; "" }.stop(router,emptyReview(router))
        val cmd = commands.single()
        assertTrue(cmd.indexOf("flock -n 8") in 0 until cmd.indexOf("check-stop 'router'"))
        assertTrue(cmd.indexOf("check-stop 'router'") in 0 until cmd.indexOf("processes 'router' 123"))
        assertTrue(cmd.indexOf("processes 'router' 123") in 0 until cmd.indexOf("'router' stop"))
    }
}
