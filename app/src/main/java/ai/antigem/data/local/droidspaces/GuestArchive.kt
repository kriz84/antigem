package ai.antigem.data.local.droidspaces

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.*
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZInputStream
import org.tukaani.xz.XZOutputStream

/** Compression runs in AntiGem. The root helper sees an uncompressed stream, never the document URI. */
internal enum class GuestCompression(val extension: String, val mime: String, val initial: Int) {
    GZIP("tar.gz", "application/gzip", 6),
    XZ("tar.xz", "application/x-xz", 3);

    fun encoderMiB(level: Int): Int {
        require(level in 1..9)
        return if (this == XZ) (LZMA2Options(level).encoderMemoryUsage + 1023) / 1024 else 1
    }

    fun fits(level: Int, runtime: Runtime = Runtime.getRuntime()): Boolean =
        this == GZIP || (encoderMiB(level) + 48L) * 1024 * 1024 <=
            runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()

    fun encoder(output: OutputStream, level: Int): OutputStream {
        require(level in 1..9)
        return when (this) {
            GZIP -> object : GZIPOutputStream(output, 65536) {
                init { def.setLevel(level) }
            }
            XZ -> XZOutputStream(output, LZMA2Options(level))
        }
    }

    companion object {
        /** Android file providers may rename documents. Detect by magic, never by display name. */
        fun <T> decode(raw: InputStream, read: (GuestCompression, InputStream) -> T): T {
            val input = BufferedInputStream(raw, 65536)
            input.mark(6)
            val signature = ByteArray(6)
            DataInputStream(input).readFully(signature)
            input.reset()
            val format = when {
                signature[0] == 0x1f.toByte() && signature[1] == 0x8b.toByte() -> GZIP
                signature.contentEquals(byteArrayOf(-3, 55, 122, 88, 90, 0)) -> XZ
                else -> throw IOException("archive")
            }
            val decoded = when (format) {
                GZIP -> GzipCompressorInputStream(input, true)
                XZ -> XZInputStream(input, 80 * 1024)
            }
            return decoded.use { read(format, it) }
        }
    }
}

internal data class ArchivePreview(
    val name: String, val system: GuestSystem, val gib: Int, val compression: GuestCompression, val hash: String
) {
    fun suggestedName(taken: Set<String>): String {
        if (taken.none { it.equals(name, true) }) return name
        return generateSequence(1) { it + 1 }.map {
            val suffix = if (it == 1) "-copy" else "-copy-$it"
            name.take(32 - suffix.length).trimEnd('-') + suffix
        }.first { candidate -> taken.none { it.equals(candidate, true) } }
    }

    fun supported(target: SetupTarget) = target.checks.image && if (system.router)
        target.checks.routerReady else target.share != null && target.checks.ubuntuReady

    fun request(target: SetupTarget, destination: String, size: Int) = buildJsonObject {
        require(supported(target) && GuestSystem.validName(destination) && size in GuestSetup.imageRange)
        put("header", hash)
        put("profile", system.key)
        put("name", destination)
        put("gib", size)
        put("disableIpv6", !target.hasIPv6)
        if (!system.router) {
            val share = requireNotNull(target.share)
            put("projects", share.source)
            put("user", share.owner)
        }
    }.toString()

    companion object {
        /** Read only the bounded first TAR member for preview. The helper validates the full file on import. */
        fun read(raw: InputStream) = GuestCompression.decode(raw) { format, decoded ->
            val input = DataInputStream(decoded)
            val block = ByteArray(512)
            input.readFully(block)
            require(String(block, 0, 100, Charsets.US_ASCII).trimEnd('\u0000') == "antigem.json")
            val length = String(block, 124, 12, Charsets.US_ASCII).trimEnd('\u0000', ' ').toInt(8)
            require(length in 1..512 && block[156] == '0'.code.toByte())
            val meta = ByteArray(length)
            input.readFully(meta)
            val fields = Json.parseToJsonElement(meta.decodeToString()).jsonObject
            require(fields.getValue("format").jsonPrimitive.content == "antigem-ds-v1")
            val profile = fields.getValue("profile").jsonPrimitive.content
            val system = GuestSystem.entries.single { it.key == profile }
            val name = fields.getValue("name").jsonPrimitive.content
            val gib = fields.getValue("gib").jsonPrimitive.int
            val owner = fields.getValue("owner").jsonPrimitive.int
            require(GuestSystem.validName(name) && gib in GuestSetup.imageRange &&
                (owner == 0 || !system.router && owner in 10000..65533))
            val hash = MessageDigest.getInstance("SHA-256").digest(meta).joinToString("") { "%02x".format(it) }
            ArchivePreview(name, system, gib, format, hash)
        }
    }
}

internal object GuestArchive {
    fun copy(input: InputStream, out: OutputStream, limit: Long, progress: (Long) -> Unit): Long {
        val buffer = ByteArray(256 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            if (count > limit) throw IOException("archive")
            out.write(buffer, 0, n)
            progress(count)
        }
        if (count < 2048) throw IOException("archive")
        return count
    }

    fun send(raw: InputStream, output: OutputStream, size: Int, expected: GuestCompression,
             beforePublish: () -> Unit = {}, progress: (Long) -> Unit) {
        require(size in GuestSetup.imageRange)
        GuestCompression.decode(raw) { format, input ->
            require(expected == format)
            copy(input, output, (size + 2L) shl 30, progress)
        }
        // Only a successful decoder EOF permits the helper to publish the new guest.
        beforePublish()
        output.write(1)
    }
}
