package ai.antigem.data.local.droidspaces

import ai.antigem.data.ide.RunCommand
import ai.antigem.data.local.waitForCompat
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.apache.commons.io.output.CountingOutputStream

internal class ArchiveFailure(val code: Int) : Exception()

/** Only the app opens Android documents. Do not mix diagnostics with the binary pipe. */
internal class ArchiveDocuments(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    private suspend fun transfer(action: String, request: String, guard: String = "", stream: (Process) -> Unit) =
        withGuestTool(app) { setup ->
            val script = "[ \"\$(id -u)\" = 0 ] || exit 43; exec 2>/dev/null; " +
                guard + setup + "\"\$tool\" $action " + RunCommand.quote(request)
            val process = ProcessBuilder("su", "-c", script).start()
            try {
                var failure: Exception? = null
                try {
                    stream(process)
                } catch (e: Exception) {
                    failure = e
                } finally {
                    try { process.outputStream.close() } catch (_: IOException) { }
                    try { process.inputStream.close() } catch (_: IOException) { }
                }
                // The worker may still be syncing the image or rolling back an interrupted import.
                if (!process.waitForCompat(5, TimeUnit.MINUTES)) throw ArchiveFailure(45)
                currentCoroutineContext().ensureActive()
                if (failure is CancellationException) throw failure
                val code = process.exitValue()
                if (code != 0 && (failure == null || code != 45)) throw ArchiveFailure(code)
                failure?.let { throw it }
            } finally {
                process.destroy()
                process.errorStream.close()
            }
        }

    private fun input(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("document")

    suspend fun preview(uri: Uri) = withContext(Dispatchers.IO) {
        input(uri).use(ArchivePreview::read)
    }

    suspend fun export(guest: Droidspaces.Container, share: ProjectsShare?, options: GuestOptions,
                       uri: Uri, format: GuestCompression, level: Int, progress: (Long, Long) -> Unit, finish: () -> Unit) =
        withContext(Dispatchers.IO) {
            var finished = false
            try {
                val status = Engine(app).status()
                if (!guest.router && status.projects != share) throw ArchiveFailure(49)
                require(guest.pid == null && guest.router == options.router)
                val guard = Droidspaces.workspaceGuard(guest, share)
                val request = buildJsonObject {
                    put("name", guest.name)
                    put("profile", requireNotNull(guest.system).key)
                    put("action", "export")
                    put("revision", options.revision)
                }
                if (!format.fits(level)) throw ArchiveFailure(70)
                val report = reporter(progress)
                val raw = resolver.openOutputStream(uri, "wt") ?: throw IOException("document")
                val count = CountingOutputStream(raw.buffered(256 * 1024))
                count.use {
                    transfer("export", request.toString(), guard) { process ->
                        process.outputStream.close()
                        format.encoder(count, level).use { encoded ->
                            GuestArchive.copy(process.inputStream, encoded, 514L shl 30) { bytes ->
                                report(bytes, count.byteCount)
                            }
                            finish()
                        }
                    }
                }
                finished = true
                count.byteCount
            } finally {
                // URI comes exclusively from ACTION_CREATE_DOCUMENT, never the input picker.
                if (!finished && !runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false))
                    throw ArchiveFailure(71)
            }
        }

    suspend fun restore(uri: Uri, preview: ArchivePreview, target: SetupTarget, name: String, size: Int,
                        progress: (Long, Long) -> Unit, finish: () -> Unit) = withContext(Dispatchers.IO) {
        val engine = Engine(app)
        val now = engine.setupTarget(engine.check())
        if (!preview.system.router && target.share != now.share) throw ArchiveFailure(49)
        if (!preview.supported(now)) throw ArchiveFailure(72)
        val request = preview.request(now, name, size)
        val report = reporter(progress)
        input(uri).use { raw ->
            transfer("import", request) { process ->
                process.outputStream.buffered(256 * 1024).use { out ->
                    GuestArchive.send(raw, out, size, preview.compression, finish) { report(it, 0) }
                }
            }
        }
    }

    private suspend fun reporter(update: (Long, Long) -> Unit): (Long, Long) -> Unit {
        val context = currentCoroutineContext()
        var last = 0L
        return { processed, written ->
            context.ensureActive()
            val now = SystemClock.elapsedRealtime()
            if (now - last >= 250) {
                last = now
                update(processed, written)
            }
        }
    }
}
