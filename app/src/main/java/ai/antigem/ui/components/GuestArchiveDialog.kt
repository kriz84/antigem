package ai.antigem.ui.components

import ai.antigem.data.local.droidspaces.*
import ai.antigem.i18n.L
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private class TransferState {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var read by mutableLongStateOf(0L)
    var written by mutableLongStateOf(0L)

    var cancellable by mutableStateOf(false)
        private set
    @Volatile private var cancelled = false

    @Synchronized fun cancel() {
        if (cancellable) cancelled = true
        cancellable = false
    }

    // Race cancellation against the final receipt, never against publication.
    @Synchronized fun finish() {
        cancellable = false
        if (cancelled) throw CancellationException()
    }

    fun progress(bytes: Long, output: Long) {
        if (cancelled) throw CancellationException()
        read = bytes
        written = output
    }

    suspend fun run(importing: Boolean, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        cancelled = false
        progress(0, 0)
        cancellable = true
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val t = L.droidspaces
            error = when ((e as? ArchiveFailure)?.code) {
                43 -> t.denied
                46 -> t.duplicateName
                48 -> t.optBusy
                49 -> t.changed
                50 -> t.archiveBad
                51 -> t.archiveSpace
                53 -> t.optConflict
                70 -> t.archiveRamLimit
                71 -> t.archiveCleanup
                72 -> t.archiveUnsupported
                else -> when {
                    importing && (e is IOException || e is IllegalArgumentException || e is NoSuchElementException) -> t.archiveBad
                    e is IOException || e is SecurityException -> t.archiveIO
                    else -> t.optFailed
                }
            }
        } finally {
            cancellable = false
            busy = false
        }
    }
}

@Composable
private fun ArchiveDialog(title: String, state: TransferState, onClose: () -> Unit,
                          confirm: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = L.droidspaces
    AlertDialog(
        onDismissRequest = { if (!state.busy) onClose() },
        properties = DialogProperties(dismissOnBackPress = !state.busy, dismissOnClickOutside = !state.busy),
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Metric(t.archiveRead, storage(state.read))
                    if (state.written > 0) Metric(t.archiveWritten, storage(state.written))
                } else {
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    content()
                }
            }
        },
        confirmButton = { if (!state.busy) confirm() },
        dismissButton = {
            if (!state.busy) TextButton(onClick = onClose) { Text(L.common.close) }
            else if (state.cancellable && state.read > 0) TextButton(onClick = state::cancel) { Text(L.common.cancel) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GuestExportDialog(guest: Droidspaces.Container, share: ProjectsShare?, options: GuestOptions,
                               onClose: () -> Unit) {
    val t = L.droidspaces
    val context = LocalContext.current
    val files = remember(context) { ArchiveDocuments(context) }
    val scope = rememberCoroutineScope()
    val state = remember { TransferState() }
    var format by rememberSaveable { mutableStateOf(GuestCompression.GZIP) }
    var level by rememberSaveable { mutableIntStateOf(format.initial) }
    var done by remember { mutableStateOf<Long?>(null) }
    val destination = rememberFilePickerLauncher(
        remember(format) { ActivityResultContracts.CreateDocument(format.mime) }
    ) { uri ->
        if (uri != null) scope.launch {
            state.run(false) { done = files.export(guest, share, options, uri, format, level, state::progress, state::finish) }
        }
    }
    val fits = format.fits(level)
    ArchiveDialog(t.archiveExport, state, onClose, confirm = {
        if (done == null) Button(enabled = fits, onClick = {
            val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
            destination.launch("${guest.name}-$date.${format.extension}")
        }) { Text(t.archiveChoose) }
    }) {
        Text(guest.name, style = MaterialTheme.typography.titleMedium)
        val result = done
        if (result != null) {
            Text(t.archiveDone, color = MaterialTheme.colorScheme.primary)
            Metric(".${format.extension} · $level", storage(result))
        } else {
            Text(t.archiveFormat, style = MaterialTheme.typography.labelLarge)
            Column(Modifier.selectableGroup()) {
                for (choice in GuestCompression.entries) {
                    val selected = choice == format
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, role = Role.RadioButton) {
                        if (!selected) {
                            format = choice
                            level = choice.initial
                            state.error = null
                        }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(".${choice.extension}", style = MaterialTheme.typography.titleSmall)
                            Text(if (choice == GuestCompression.GZIP) t.archiveGzip else t.archiveXz,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            HorizontalDivider()
            Column {
                Metric(t.archiveLevel, "$level / 9")
                val slider = remember { SliderState(level.toFloat(), 7, 1f..9f) }
                slider.value = level.toFloat()
                Slider(state = slider, onValueChange = { level = it.roundToInt() },
                    modifier = Modifier.semantics { contentDescription = t.archiveLevel })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(t.archiveFast, style = MaterialTheme.typography.labelSmall)
                    Text(t.archiveSmall, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (format == GuestCompression.XZ) Metric(t.archiveRam, "≈ ${format.encoderMiB(level)} MiB")
            if (!fits) Text(t.archiveRamLimit, color = MaterialTheme.colorScheme.error)
            Text(t.archivePrivate, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun GuestImportDialog(target: SetupTarget, taken: Set<String>, onClose: () -> Unit, onDone: (String) -> Unit) {
    val t = L.droidspaces
    val context = LocalContext.current
    val files = remember(context) { ArchiveDocuments(context) }
    val scope = rememberCoroutineScope()
    val state = remember { TransferState() }
    var source by remember { mutableStateOf<Pair<Uri, ArchivePreview>?>(null) }
    var name by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("") }
    var trusted by remember { mutableStateOf(false) }
    val document = rememberFilePickerLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            source = null
            trusted = false
            state.run(true) {
                val info = files.preview(uri)
                name = info.suggestedName(taken)
                size = info.gib.toString()
                source = uri to info
            }
        }
    }
    fun choose() = document.launch(arrayOf("*/*"))
    val preview = source
    val duplicate = taken.any { it.equals(name, true) }
    val valid = GuestSystem.validName(name) && !duplicate &&
        (size.toIntOrNull() ?: 0) in GuestSetup.imageRange && trusted
    ArchiveDialog(t.archiveImport, state, onClose, confirm = {
        if (preview == null) Button(onClick = ::choose) { Text(t.setupArchive) }
        else if (preview.second.supported(target)) Button(enabled = valid, onClick = {
            scope.launch {
                state.run(true) {
                    files.restore(preview.first, preview.second, target, name, size.toInt(), state::progress, state::finish)
                    onDone(name)
                }
            }
        }) { Text(t.archiveNew) }
    }) {
        if (preview == null) Text(t.archiveSelect)
        else {
            val info = preview.second
            Text("${info.name} · ${info.system.label} · .${info.compression.extension}",
                style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = ::choose) { Text(t.archiveMore) }
            if (!info.supported(target)) Text(t.archiveUnsupported, color = MaterialTheme.colorScheme.error)
            else {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(t.containerName) },
                    isError = duplicate || !GuestSystem.validName(name),
                    supportingText = { Text(if (duplicate) t.duplicateName else t.nameHint) })
                OutlinedTextField(size, { size = it }, singleLine = true, label = { Text(t.setupSize) },
                    isError = (size.toIntOrNull() ?: 0) !in GuestSetup.imageRange, supportingText = { Text("4 – 512 GiB") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Metric(t.optFree, storage(target.storage.free))
                Text(t.archiveSafety)
                if (!info.system.router) {
                    Text(t.archiveShare, color = MaterialTheme.colorScheme.primary)
                    Text(requireNotNull(target.share).source, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .toggleable(trusted, role = Role.Checkbox) { trusted = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(trusted, onCheckedChange = null)
                    Text(t.archiveTrust, Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}
