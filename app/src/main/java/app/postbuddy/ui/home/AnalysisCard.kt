package app.postbuddy.ui.home

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.postbuddy.R
import app.postbuddy.ai.AiCandidates
import app.postbuddy.data.db.AnalysisCounts
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.work.AnalysisRunState

/** Status der Bildanalyse auf der Startseite, mit "Jetzt analysieren". */
@Composable
fun AnalysisCard(
    counts: AnalysisCounts,
    run: AnalysisRunState,
    ai: AiCandidates.Selection?,
    onAnalyzeNow: () -> Unit,
) {
    val context = LocalContext.current
    // Beim ersten manuellen Start um Erlaubnis für die Fortschritts-
    // Benachrichtigung bitten; die Analyse startet so oder so.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onAnalyzeNow() }
    val startNow = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) onAnalyzeNow() else notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    PbCard {
        SectionLabel(stringResource(R.string.analysis_title))
        Spacer(Modifier.height(10.dp))

        val totalEligible = counts.analyzed + counts.pending
        Text(
            text = stringResource(R.string.analysis_progress_count, counts.analyzed, totalEligible),
            style = MaterialTheme.typography.titleMedium,
        )
        if (counts.hiddenInSeries > 0) {
            Text(
                text = pluralStringResource(R.plurals.analysis_series_hidden, counts.hiddenInSeries, counts.hiddenInSeries),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ai != null && ai.total > 0) {
            Text(
                text = stringResource(R.string.ai_progress_count, ai.done, ai.total),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(14.dp))
        val aiPending = ai?.pending?.size ?: 0

        when (run) {
            is AnalysisRunState.Running -> {
                if (run.total > 0) {
                    Text(
                        text = stringResource(
                            when {
                                run.posts -> R.string.posts_running
                                run.ai -> R.string.ai_running
                                else -> R.string.analysis_running
                            },
                            run.done,
                            run.total,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { run.done.toFloat() / run.total },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.analysis_starting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary)
                }
            }
            is AnalysisRunState.Failed, AnalysisRunState.WaitingForCharging, AnalysisRunState.Idle -> {
                if (run is AnalysisRunState.Failed) {
                    Text(
                        text = stringResource(R.string.analysis_failed, run.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                val waiting = counts.pending + aiPending
                val text = when {
                    waiting == 0 -> stringResource(R.string.analysis_all_done)
                    run == AnalysisRunState.WaitingForCharging ->
                        pluralStringResource(R.plurals.analysis_waiting_charging, waiting, waiting)
                    else -> pluralStringResource(R.plurals.analysis_pending_idle, waiting, waiting)
                }
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (waiting > 0) {
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = startNow) { Text(stringResource(R.string.analysis_start_now)) }
                }
            }
        }
    }
}
