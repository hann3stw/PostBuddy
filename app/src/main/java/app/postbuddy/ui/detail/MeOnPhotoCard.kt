package app.postbuddy.ui.detail

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.postbuddy.R
import app.postbuddy.ui.common.PbCard

/**
 * "Du bist drauf" samt Korrektur: Gesicht antippen und sagen, ob du das bist.
 * Die App lernt daraus auch für ähnliche Gesichter auf anderen Fotos.
 */
@Composable
fun MeOnPhotoCard(
    hasMe: Boolean,
    state: MeOnPhotoState,
    onMarkFace: (faceId: Long, isMe: Boolean) -> Unit,
    onMarkWithoutFace: (onPhoto: Boolean) -> Unit,
) {
    var asking by remember { mutableStateOf<FaceUi?>(null) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    PbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Person,
                contentDescription = null,
                tint = if (hasMe) MaterialTheme.colorScheme.secondary else muted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (hasMe) R.string.detail_me_badge else R.string.detail_me_not),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(if (state.faces.isEmpty()) R.string.detail_me_no_faces else R.string.detail_me_hint),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        if (state.faces.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.faces.forEach { face -> FaceButton(face, enabled = !state.saving, onClick = { asking = face }) }
            }
        }
        // Nur anbieten, wenn du sonst nicht erkannt bist (oder es von Hand so eingestellt hast).
        if (state.markedWithoutFace || !hasMe) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { onMarkWithoutFace(!state.markedWithoutFace) }, enabled = !state.saving) {
                Text(
                    stringResource(
                        when {
                            state.markedWithoutFace -> R.string.detail_me_undo
                            state.faces.isEmpty() -> R.string.detail_me_mark
                            else -> R.string.detail_me_mark_no_face
                        },
                    ),
                )
            }
        }
        if (state.saving) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.result?.let { r ->
            Spacer(Modifier.height(8.dp))
            Text(
                if (r.otherPhotos == 0) {
                    stringResource(R.string.detail_me_saved)
                } else {
                    pluralStringResource(R.plurals.detail_me_saved_others, r.otherPhotos, r.otherPhotos)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }

    asking?.let { face ->
        AskDialog(face, onAnswer = { isMe -> onMarkFace(face.id, isMe); asking = null }, onDismiss = { asking = null })
    }
}

@Composable
private fun FaceButton(face: FaceUi, enabled: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Box(
        Modifier
            .size(72.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(if (face.isMe) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        val description = stringResource(if (face.isMe) R.string.detail_me_face_you else R.string.detail_me_face_other)
        if (face.image != null) {
            Image(face.image, contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Filled.Person, contentDescription = description, modifier = Modifier.align(Alignment.Center))
        }
        if (face.isMe) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(20.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun AskDialog(face: FaceUi, onAnswer: (isMe: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_me_ask_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                face.image?.let {
                    Image(
                        it,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(140.dp)
                            .clip(MaterialTheme.shapes.medium),
                    )
                }
                Text(stringResource(R.string.detail_me_ask_body))
                OutlinedButton(onClick = { onAnswer(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.detail_me_yes))
                }
                OutlinedButton(onClick = { onAnswer(false) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.detail_me_no))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
