package app.postbuddy.ui.home

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.R
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.model.ModelCard
import app.postbuddy.ui.me.MeCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.appViewModel
import app.postbuddy.ui.common.rememberFolderPicker
import app.postbuddy.work.ScanState

@Composable
fun HomeScreen(onOpenMe: () -> Unit, modifier: Modifier = Modifier) {
    val vm = appViewModel { HomeViewModel(it) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val pickFolder = rememberFolderPicker(vm::onFolderPicked)

    LifecycleResumeEffect(Unit) {
        vm.onResume()
        onPauseOrDispose { }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
        )

        when (val folder = state.folder) {
            FolderStatus.Loading -> Unit
            FolderStatus.NotSelected -> OnboardingCard(onChoose = pickFolder)
            is FolderStatus.AccessLost -> AccessLostCard(folder.name, onChoose = pickFolder)
            is FolderStatus.Ready -> {
                FolderStatusCard(folder.name, state, onScan = vm::scanNow)
                AnalysisCard(state.analysisCounts, state.analysis, state.ai, onAnalyzeNow = vm::analyzeNow)
                if (!state.modelInstalled) ModelCard(full = false)
                MeCard(full = false, onOpen = onOpenMe)
            }
        }

        if (state.folder is FolderStatus.Ready) {
            Spacer(Modifier.height(8.dp))
            SectionLabel(stringResource(R.string.home_suggestions_title))
            PbCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_auto_awesome),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.home_suggestions_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingCard(onChoose: () -> Unit) {
    PbCard {
        Icon(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.folder_onboarding_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.folder_onboarding_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onChoose) { Text(stringResource(R.string.folder_choose)) }
    }
}

@Composable
private fun AccessLostCard(name: String?, onChoose: () -> Unit) {
    PbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.folder_access_lost_title), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.folder_access_lost_body, name ?: stringResource(R.string.folder_unknown)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onChoose) { Text(stringResource(R.string.folder_choose)) }
    }
}

@Composable
private fun FolderStatusCard(name: String?, state: HomeUiState, onScan: () -> Unit) {
    PbCard {
        SectionLabel(stringResource(R.string.home_status_title))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = name ?: stringResource(R.string.folder_unknown),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = pluralStringResource(R.plurals.home_photo_count, state.photoCount, state.photoCount),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.home_kind_breakdown, state.jpegCount, state.heicCount, state.rawCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))

        when (val scan = state.scan) {
            is ScanState.Running -> {
                Text(
                    text = if (scan.found > 0) {
                        pluralStringResource(R.plurals.home_scanning_progress, scan.found, scan.found)
                    } else {
                        stringResource(R.string.home_scanning)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            ScanState.Failed -> Text(
                text = stringResource(R.string.home_scan_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            ScanState.Idle -> Text(
                text = state.lastScanAt?.let {
                    stringResource(
                        R.string.home_last_scan,
                        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                            .toString(),
                    )
                } ?: stringResource(R.string.home_never_scanned),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onScan, enabled = state.scan !is ScanState.Running) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.home_scan_now))
        }
    }
}
