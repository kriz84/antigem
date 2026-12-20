package ai.antigem.data.local.droidspaces

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GuestMountTest {
    private val share = ProjectsShare("/data/local/ubuntu", "ubuntu", 10459)
    private val target = SetupTarget(share, EngineChecks(setOf("idmapped_binds")),
        SetupStorage(16L shl 30, "f2fs", listOf("sdcard", "Music", "Download", "Movies")))
    private val state = target.limits(true)
    private val draft = target.initial(GuestSystem.NOBLE, emptySet())
    private val settings = draft.effective
    private val item = GuestMount("/storage/emulated/0/Download/My Music", "/mnt/My Music")
    private val guest = Droidspaces.Container("ubuntu-2404", profile = GuestSystem.NOBLE)

    @Test fun shorterShareReplacesBroadPresetAndNeverChangesProjects() {
        val edited = settings.withMount(null, item)
        assertTrue(edited.shares.isEmpty())
        assertTrue(edited.valid(state))
        assertTrue(edited.withFolder("Music", true).valid(state))
        assertFalse(edited.withFolder("Download", true).valid(state))
        assertFalse(edited.withFolder("sdcard", true).valid(state))
        assertFalse(edited.withMount(null, item.copy(target = "/media/x")).valid(state))
        val preset = edited.withMount(0, GuestMount.preset("Music"))
        assertTrue(preset.mounts.isEmpty())
        assertEquals(listOf("Music"), preset.shares)
        assertTrue(preset.valid(state))
        assertEquals(listOf("sdcard"), settings.shares)
    }

    @Test fun allowOnlyPublicFoldersAndDedicatedMountLocations() {
        assertEquals(item.source, GuestMount.phonePath("/sdcard/Download/My Music"))
        assertTrue(GuestMount.validSource("/storage/0A1B-66ef/Meine Bücher"))
        assertTrue(GuestMount.validSource("/storage/emulated/0/Android/media/example"))
        for (path in listOf("/", "/storage/emulated/0", "/data/adb", "/storage/emulated/1/tmp",
            "/storage/emulated/0/Android/data/secret", "/storage/0A1B-66ef", item.source + "/../escape",
            item.source + ":ro", item.source + "\\test", item.source + ",another", item.source + "\noption=1",
            item.source + "\u202e")) assertFalse(path, GuestMount.validSource(path))
        for (path in listOf("/mnt", "/etc", "/sdcard", "/home/ubuntu/projects", "/mnt/.", "/srv/../etc",
            "/mnt//music", "/mnt/a:rw", "/srv/x ", "/media/ test")) assertFalse(path, GuestMount.validTarget(path))
        assertFalse(GuestMount.fits(List(17) { item }))
        assertFalse(GuestMount.fits(listOf(item.copy(source = item.source + "ä".repeat(700)))))
    }

    @Test fun rejectEitherOverlappingSideWithCaseInsensitivePhoneStorage() {
        for (other in listOf(item.copy(source = item.source.lowercase() + "/Child", target = "/mnt/other"),
            item.copy(source = "/storage/emulated/0/DCIM", target = "/mnt/My Music/Subfolder"))) {
            assertFalse(settings.withMount(null, item).withMount(null, other).valid(state))
        }
        val sibling = item.copy(source = item.source + "2", target = item.target + "2")
        assertTrue(settings.withMount(null, item).withMount(null, sibling).valid(state))
    }

    @Test fun requireExplicitWriteConfirmationAndOwnerSupport() {
        val ro = settings.withMount(null, item)
        val rw = ro.withMount(0, item.copy(readOnly = false, owner = 1000))
        assertTrue(ro.valid(state))
        assertTrue(rw.valid(state))
        assertFalse(rw.valid(target.limits(false)))
        assertFalse(rw.valid(state.copy(canMapOwner = false)))
        assertFalse(ro.withMount(0, item.copy(owner = 65536)).valid(state))
        assertFalse(ro.withMount(0, item.copy(owner = -1)).valid(state))
        for (id in listOf(0, 1000, 65535)) assertTrue(ro.withMount(0, item.copy(owner = id)).valid(state))
        val before = state.copy(settings = ro)
        assertFalse(before.allows(GuestAction.SAVE, "", guest, rw))
        assertTrue(before.allows(GuestAction.SAVE, guest.name, guest, rw))
        assertFalse(state.copy(settings = rw).needsName(GuestAction.SAVE, rw.copy(hostname = "renamed")))
        assertFalse(draft.copy(settings = ro).needsConfirmation)
        val writable = draft.copy(settings = rw)
        assertTrue(writable.needsConfirmation)
        val root = Json.parseToJsonElement(writable.request(GuestSystem.NOBLE)).jsonObject
        assertEquals(rw, Json.decodeFromJsonElement<GuestSettings>(root.getValue("settings")))
    }

    @Test fun accessChecksQuotePathsAndParseVisibleUid() {
        val running = guest.copy(pid = 65)
        val details = Droidspaces.Details(running, "NAT", "systemd", true, false, listOf(GuestSystem.NOBLE.account))
        val path = "/mnt/Chris's Music"
        val cmd = GuestVitals.command(details, share, state.copy(settings = settings.withMount(null, item.copy(target = path))))
        assertTrue(cmd.contains("--user=ubuntu run"))
        assertTrue(cmd.contains("grep -Fxq"))
        assertTrue(cmd.contains("Music"))
        assertTrue(runCatching { GuestVitals.command(details, share,
            state.copy(settings = settings.withMount(null, item.copy(target = "/etc")))) }.isFailure)
        val output = """{"name":"ubuntu-2404","pid":65}
owner 65534 $path
access $path ro
access /home/ubuntu/projects rw
"""
        val live = GuestVitals.parse(running, output)
        assertEquals(65534, live.owners[path])
        assertEquals("ro", live.access[path])
        assertEquals("rw", live.access["/home/ubuntu/projects"])
    }
}
