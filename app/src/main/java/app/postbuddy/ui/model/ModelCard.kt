package app.postbuddy.ui.model

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.R
import app.postbuddy.ai.CaptionLanguage
import app.postbuddy.ai.ModelSpec
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.appViewModel
import app.postbuddy.ui.common.formatScore
import app.postbuddy.work.ModelTransferState
import java.util.Locale

/**
 * Einrichtung und Verwaltung des KI-Modells.
 * @param full true = Einstellungen (mit Test, Sprache, Löschen); false = Startseite (nur Einrichtung).
 */
@Composable
fun ModelCard(full: Boolean) {
    val vm = appViewModel(key = "model") { ModelViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.import(uri) {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }

    PbCard {
        SectionLabel(stringResource(R.string.model_title))
        Spacer(Modifier.height(10.dp))
        Text(ModelSpec.DISPLAY_NAME, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.model_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))

        when (val t = state.transfer) {
            is ModelTransferState.Running -> {
                val text = if (t.verifying) {
                    stringResource(R.string.model_verifying, percent(t.bytes, t.total))
                } else {
                    stringResource(
                        R.string.model_progress,
                        Formatter.formatShortFileSize(context, t.bytes),
                        if (t.total > 0) Formatter.formatShortFileSize(context, t.total) else "?",
                    )
                }
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if (t.total > 0) {
                    LinearProgressIndicator(
                        progress = { (t.bytes.toFloat() / t.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = vm::cancelTransfer) { Text(stringResource(R.string.model_cancel)) }
            }
            ModelTransferState.WaitingForWifi -> {
                Text(
                    stringResource(R.string.model_waiting_wifi),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = vm::cancelTransfer) { Text(stringResource(R.string.model_cancel)) }
            }
            else -> if (state.installed) {
                Text(
                    stringResource(R.string.model_installed, Formatter.formatShortFileSize(context, state.sizeBytes)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                AiProgressLine(state)
                if (full) {
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::runTest, enabled = test != ModelTestState.Running) {
                            Text(stringResource(R.string.model_test))
                        }
                        OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.model_delete)) }
                    }
                    TestResult(test)
                }
            } else {
                if (t is ModelTransferState.Failed) {
                    Text(
                        stringResource(R.string.model_failed, t.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    stringResource(R.string.model_not_installed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::download) { Text(stringResource(R.string.model_download)) }
                    OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }) {
                        Text(stringResource(R.string.model_pick_file))
                    }
                }
            }
        }

        val s = state.settings
        if (full && s != null) {
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.model_enabled), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.model_enabled_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Switch(checked = s.aiEnabled, onCheckedChange = vm::setAiEnabled)
            }
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.model_language), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.model_language_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            val languages = CaptionLanguage.entries
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                languages.forEachIndexed { i, lang ->
                    SegmentedButton(
                        selected = s.captionLanguage == lang,
                        onClick = { vm.setCaptionLanguage(lang) },
                        shape = SegmentedButtonDefaults.itemShape(i, languages.size),
                        icon = {},
                    ) {
                        Text(stringResource(if (lang == CaptionLanguage.DE) R.string.language_de else R.string.language_en))
                    }
                }
            }
            if (s.aiAvoidGpu) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.model_gpu_avoided),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = vm::allowGpuAgain) { Text(stringResource(R.string.model_gpu_retry)) }
            }
            if (state.failedCount > 0) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = vm::retryFailed) {
                    Text(stringResource(R.string.model_retry_failed, state.failedCount))
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.model_delete_title)) },
            text = { Text(stringResource(R.string.model_delete_text)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(stringResource(R.string.model_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.dialog_cancel)) }
            },
        )
    }
}

@Composable
private fun AiProgressLine(state: ModelUiState) {
    val sel = state.selection
    if (sel.total == 0) return
    Text(
        stringResource(R.string.model_ai_progress, sel.done, sel.total),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TestResult(test: ModelTestState) {
    val text = when (test) {
        ModelTestState.Idle -> return
        ModelTestState.Running -> stringResource(R.string.model_test_running)
        ModelTestState.Busy -> stringResource(R.string.model_test_busy)
        ModelTestState.NoPhoto -> stringResource(R.string.model_test_no_photo)
        is ModelTestState.Failed -> stringResource(R.string.model_test_failed, test.message)
        is ModelTestState.Done -> {
            val r = test.result
            stringResource(
                R.string.model_test_done,
                test.photoName,
                r.backend,
                String.format(Locale.getDefault(), "%.1f", r.durationMs / 1000f),
                formatScore(r.aesthetic / 10f),
                formatScore(r.hook / 10f),
                r.caption,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    if (test == ModelTestState.Running) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(8.dp))
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (test is ModelTestState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun percent(done: Long, total: Long): Int = if (total > 0) (done * 100 / total).toInt() else 0
