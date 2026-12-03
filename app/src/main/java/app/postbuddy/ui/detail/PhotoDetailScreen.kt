package app.postbuddy.ui.detail

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.R
import app.postbuddy.data.db.AnalysisState
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoWithAnalysis
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.appViewModel
import app.postbuddy.ui.common.formatScore
import app.postbuddy.ui.common.imageModel
import app.postbuddy.ui.common.problemLabels
import coil3.compose.AsyncImage
import java.util.Locale

/** Detailansicht: großes Bild, Score-Aufschlüsselung, Serie, Rohmesswerte. */
@Composable
fun PhotoDetailScreen(photoId: Long, onBack: () -> Unit, onOpenPhoto: (Long) -> Unit) {
    val vm = appViewModel(key = "detail-$photoId") { PhotoDetailViewModel(it, photoId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val photo = state.photo
    val context = LocalContext.current

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.padding(4.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.detail_back))
        }
        if (photo == null) return@Column

        AsyncImage(
            model = imageModel(context, photo),
            contentDescription = photo.displayName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .background(Color.Black),
        )

        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val captured = state.analysis?.capturedAt ?: photo.lastModified
            Column {
                Text(photo.displayName, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(
                        R.string.detail_captured,
                        DateUtils.formatDateTime(
                            context, captured,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
                        ),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val analysis = state.analysis
            when {
                // Auch während einer anstehenden Neu-Analyse die bisherigen Werte zeigen.
                analysis != null && photo.analysisState in setOf(AnalysisState.DONE, AnalysisState.PENDING) -> {
                    if (photo.analysisState == AnalysisState.PENDING) {
                        InfoText(stringResource(R.string.detail_reanalysis_pending))
                    }
                    ScoreCard(analysis)
                    if (state.series.size > 1) SeriesStrip(state.series, currentId = photo.id, onOpenPhoto = onOpenPhoto)
                    MeasurementsCard(analysis)
                }
                photo.analysisState == AnalysisState.SKIPPED ->
                    InfoText(stringResource(R.string.detail_skipped, photo.analysisError.orEmpty()))
                photo.analysisState == AnalysisState.FAILED ->
                    InfoText(stringResource(R.string.detail_failed, photo.analysisError.orEmpty()))
                else -> InfoText(stringResource(R.string.detail_not_analyzed))
            }
        }
    }
}

@Composable
private fun InfoText(text: String) {
    PbCard {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ScoreCard(a: PhotoAnalysisEntity) {
    PbCard {
        SectionLabel(stringResource(R.string.detail_technical_score))
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(formatScore(a.technicalScore), style = MaterialTheme.typography.displaySmall)
            Text(
                " / 10",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        ScoreBar(stringResource(R.string.detail_sharpness), a.sharpnessScore)
        ScoreBar(stringResource(R.string.detail_exposure), a.exposureScore)
        ScoreBar(stringResource(R.string.detail_noise), a.noiseScore)

        Spacer(Modifier.height(8.dp))
        Text(
            text = if (a.faceCount == 0) {
                stringResource(R.string.detail_no_faces)
            } else {
                pluralStringResource(R.plurals.detail_faces, a.faceCount, a.faceCount) + " · " +
                    stringResource(if (a.closedEyesCount > 0) R.string.detail_eyes_closed else R.string.detail_eyes_open)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (a.closedEyesCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )

        val problems = problemLabels(a.flags)
        if (problems.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                problems.forEach { label ->
                    AssistChip(
                        onClick = {},
                        label = { Text(stringResource(label)) },
                        colors = AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ScoreBar(label: String, value: Float) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(formatScore(value), style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { value },
            modifier = Modifier.fillMaxWidth(),
            color = if (value >= 0.5f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun SeriesStrip(series: List<PhotoWithAnalysis>, currentId: Long, onOpenPhoto: (Long) -> Unit) {
    val context = LocalContext.current
    Column {
        SectionLabel(stringResource(R.string.detail_series_title, series.size))
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(series, key = { it.photo.id }) { item ->
                val selected = item.photo.id == currentId
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(84.dp)
                            .then(
                                if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.secondary) else Modifier,
                            )
                            .clickable { if (!selected) onOpenPhoto(item.photo.id) },
                    ) {
                        AsyncImage(
                            model = imageModel(context, item.photo),
                            contentDescription = item.photo.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val a = item.analysis
                    Text(
                        text = when {
                            a == null -> ""
                            a.isGroupBest -> "${formatScore(a.technicalScore)} · ${stringResource(R.string.detail_best_in_series)}"
                            else -> formatScore(a.technicalScore)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (a?.isGroupBest == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Rohwerte zum Kalibrieren der Schwellen (technisch, bewusst nicht übersetzt). */
@Composable
private fun MeasurementsCard(a: PhotoAnalysisEntity) {
    val l = Locale.getDefault()
    PbCard {
        SectionLabel(stringResource(R.string.detail_measurements))
        Spacer(Modifier.height(8.dp))
        val lines = listOfNotNull(
            if (a.edgeRatio >= 0f) "Kantenschärfe: %.2f".format(l, a.edgeRatio) else "Kantenschärfe: –",
            "Laplace: %.0f (gesamt %.0f)".format(l, a.sharpnessRaw, a.sharpnessGlobalRaw),
            "Lichter ≥250: %.1f %% · Tiefen ≤5: %.1f %%".format(l, a.highlightsClipped * 100, a.shadowsCrushed * 100),
            "Helligkeit Ø: %.0f · Rauschen σ: %.1f".format(l, a.meanLuma, a.noiseSigma),
            "Sättigung Ø: %.2f · Lächeln: %s".format(l, a.meanSaturation, a.maxSmile?.let { "%.2f".format(l, it) } ?: "–"),
            a.faceMeanLuma?.let {
                "Gesicht: Helligkeit %.0f · Lichter %.1f %%".format(l, it, (a.faceHighlightsClipped ?: 0f) * 100)
            },
            a.eyeOpenMin?.let {
                "Augen offen: %.2f · Kopfneigung: %.0f°".format(l, it, a.headPitch ?: 0f)
            },
            "Original: %d × %d%s".format(l, a.width, a.height, if (a.fromRawPreview) " (RAW-Vorschau)" else ""),
        )
        lines.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
