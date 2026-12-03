package app.postbuddy.ui.settings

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.BuildConfig
import app.postbuddy.R
import app.postbuddy.data.settings.AppSettings
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.appViewModel
import app.postbuddy.ui.common.rememberFolderPicker
import app.postbuddy.ui.model.ModelCard
import app.postbuddy.ui.me.MeCard

@Composable
fun SettingsScreen(onOpenMe: () -> Unit, modifier: Modifier = Modifier) {
    val vm = appViewModel { SettingsViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val counts by vm.analysisCounts.collectAsStateWithLifecycle()
    val pickFolder = rememberFolderPicker(vm::onFolderPicked)
    val s = settings ?: return

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))

        // --- Fotoordner -----------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_folder))
        PbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = when {
                        s.folderUri == null -> stringResource(R.string.folder_none)
                        else -> s.folderName ?: stringResource(R.string.folder_unknown)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = pickFolder) {
                Text(
                    stringResource(if (s.folderUri == null) R.string.folder_choose else R.string.folder_change),
                )
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            SwitchRow(
                title = stringResource(R.string.settings_include_subfolders),
                description = stringResource(R.string.settings_include_subfolders_desc),
                checked = s.includeSubfolders,
                onCheckedChange = vm::setIncludeSubfolders,
            )
        }

        // --- Analyse --------------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_analysis), Modifier.padding(top = 8.dp))
        PbCard {
            Text(stringResource(R.string.settings_analysis_window), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.settings_analysis_window_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            val options = AppSettings.ANALYSIS_WINDOW_OPTIONS
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, days ->
                    SegmentedButton(
                        selected = s.analysisWindowDays == days,
                        onClick = { vm.setAnalysisWindowDays(days) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        icon = {},
                    ) {
                        Text(
                            if (days == 0) {
                                stringResource(R.string.settings_window_all)
                            } else {
                                stringResource(R.string.settings_window_days, days)
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
            counts?.let { c ->
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.settings_analysis_stats, c.analyzed, c.skipped, c.failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (c.failed > 0) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = vm::retryFailed) { Text(stringResource(R.string.settings_retry_failed)) }
                }
            }
        }

        // --- KI ---------------------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_ai), Modifier.padding(top = 8.dp))
        ModelCard(full = true)

        // --- Das bin ich ------------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_me), Modifier.padding(top = 8.dp))
        MeCard(full = true, onOpen = onOpenMe)

        // --- Akku -----------------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_battery), Modifier.padding(top = 8.dp))
        PbCard {
            SwitchRow(
                title = stringResource(R.string.settings_charging_only),
                description = stringResource(R.string.settings_charging_only_desc),
                checked = s.heavyWorkOnlyWhileCharging,
                onCheckedChange = vm::setHeavyWorkOnlyWhileCharging,
            )
        }

        // --- Datenschutz ----------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_privacy), Modifier.padding(top = 8.dp))
        PbCard {
            Text(
                stringResource(R.string.settings_privacy_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // --- Über -----------------------------------------------------------
        SectionLabel(stringResource(R.string.settings_section_about), Modifier.padding(top = 8.dp))
        PbCard {
            Text(
                stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
