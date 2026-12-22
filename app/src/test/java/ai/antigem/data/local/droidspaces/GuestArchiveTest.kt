package ai.antigem.data.local.droidspaces

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GuestArchiveTest {
    private val share = ProjectsShare("/data/local/ubuntu", "ubuntu", 10459)
    private val checks = EngineChecks(setOf("requirements_met", "root", "kernel_version", "pid_ns",
        "mnt_ns", "uts_ns", "ipc_ns", "pivot_root", "procfs", "sysfs", "seccomp", "user_ns",
        "cgroup2", "cgroup_ns", "idmapped_binds", "net_ns", "veth", "bridge", "pty", "devpts", "loop", "ext4"))
    private val target = SetupTarget(share, checks, SetupStorage(16L shl 30, "ext4", listOf("sdcard")))

    private fun sample(name: String = "guest", profile: String = "ubuntu-24.04", owner: Int = 0): ByteArray {
        val json = """{"format":"antigem-ds-v1","name":"$name","profile":"$profile","gib":4,"owner":$owner}""".toByteArray()
        val block = ByteArray(16384)
        "antigem.json".toByteArray().copyInto(block)
        json.size.toString(8).padStart(11, '0').toByteArray().copyInto(block, 124)
        block[156] = '0'.code.toByte()
        json.copyInto(block, 512)
        return block
    }

    private fun compress(bytes: ByteArray, compression: GuestCompression, level: Int): ByteArray {
        val out = ByteArrayOutputStream()
        compression.encoder(out, level).use { it.write(bytes) }
        return out.toByteArray()
    }

    @Test fun bothFormatsPreserveTheTarAndOnlySignalCompletionAfterVerifiedEof() {
        val input = sample()
        for (format in GuestCompression.entries) {
            for (level in listOf(1, format.initial)) {
                val encoded = compress(input, format, level)
                val header = ArchivePreview.read(encoded.inputStream())
                assertEquals(format, header.compression)
                assertEquals(GuestSystem.NOBLE, header.system)
                assertEquals(64, header.hash.length)
                val out = ByteArrayOutputStream()
                GuestArchive.send(encoded.inputStream(), out, 4, format) {}
                assertArrayEquals(input + 1.toByte(), out.toByteArray())
                val corrupt = encoded.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
                for (bad in listOf(corrupt, encoded.copyOf(encoded.size - 3))) {
                    val partial = ByteArrayOutputStream()
                    assertThrows(IOException::class.java) { GuestArchive.send(bad.inputStream(), partial, 4, format) {} }
                    assertTrue(partial.size() <= input.size)
                }
            }
        }
    }

    @Test fun cancellingAtTheEndStillWithholdsTheImportReceipt() {
        val input = sample()
        val out = ByteArrayOutputStream()
        val format = GuestCompression.GZIP
        val encoded = compress(input, format, 6)
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            GuestArchive.send(encoded.inputStream(), out, 4, format,
                beforePublish = { throw kotlinx.coroutines.CancellationException() }) {}
        }
        assertArrayEquals(input, out.toByteArray())
    }

    @Test fun compressionLevelChangesTheEncoderAndLimitsAreEnforced() {
        val repeated = ByteArray(65536) { (it % 13).toByte() }
        val gzip = GuestCompression.GZIP
        assertTrue(compress(repeated, gzip, 9).size < compress(repeated, gzip, 1).size)
        assertTrue(GuestCompression.XZ.encoderMiB(9) > GuestCompression.XZ.encoderMiB(3))
        for (format in GuestCompression.entries) for (level in listOf(0, 10)) {
            assertThrows(IllegalArgumentException::class.java) { compress(repeated, format, level) }
        }
        assertThrows(IOException::class.java) {
            GuestArchive.copy(repeated.inputStream(), ByteArrayOutputStream(), 1024) {}
        }
    }

    @Test fun importIsBoundToCurrentProjectsAndCannotAttachStorageToARouter() {
        val preview = ArchivePreview.read(compress(sample(), GuestCompression.GZIP, 1).inputStream())
        val request = Json.parseToJsonElement(preview.request(target, "new", 32)).jsonObject
        assertEquals(share.source, request.getValue("projects").jsonPrimitive.content)
        assertEquals("new", request.getValue("name").jsonPrimitive.content)
        assertFalse(preview.supported(target.copy(share = null)))
        assertFalse(preview.supported(target.copy(checks = EngineChecks(checks.passed - "user_ns"))))
        val router = preview.copy(system = GuestSystem.OPENWRT)
        assertTrue(router.supported(target.copy(share = null)))
        val request2 = Json.parseToJsonElement(router.request(target, "router", 4)).jsonObject
        assertFalse(request2.containsKey("projects") || request2.containsKey("user"))
        assertThrows(IllegalArgumentException::class.java) { preview.request(target, "../guest", 64) }
        assertThrows(IllegalArgumentException::class.java) { preview.request(target, "copy", 513) }
        val name = "a".repeat(32)
        val conflict = preview.copy(name = name).suggestedName(setOf(name, "a".repeat(27) + "-copy"))
        assertTrue(GuestSystem.validName(conflict) && conflict.endsWith("-copy-2"))
    }

    @Test fun foreignArchivesAndInvalidPreviewsFailBeforeImport() {
        for (input in listOf(sample("../test"), sample(profile = "alpine"), sample(owner = 1),
            sample(profile = "openwrt-24.10", owner = 10459), sample().apply { this[0] = 0 },
            sample().apply { "7777777".toByteArray().copyInto(this, 124) })) {
            val encoded = compress(input, GuestCompression.GZIP, 1)
            assertTrue(runCatching { ArchivePreview.read(encoded.inputStream()) }.isFailure)
        }
        assertThrows(IOException::class.java) { ArchivePreview.read(sample().inputStream()) }
    }
}
