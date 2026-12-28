package app.postbuddy.ui.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.postbuddy.R
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Post löschen. Bei Vorschlägen und bearbeiteten Posts fragt der Dialog
 * jedes Mal, ob nur gelöscht oder durch einen neuen Vorschlag ersetzt wird.
 *
 * @param canReplace prüft, ob genug andere gute Fotos für einen Ersatz da sind
 */
@Composable
fun DeletePostDialog(
    post: PostEntity,
    canReplace: suspend () -> Boolean,
    onDelete: (replace: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val posted = post.status == PostStatus.POSTED || post.postedOnTikTok
    if (post.own || posted) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.post_delete_title)) },
            text = { Text(stringResource(if (posted) R.string.post_delete_body_posted else R.string.post_delete_body_own)) },
            confirmButton = { TextButton(onClick = { onDelete(false) }) { Text(stringResource(R.string.post_delete)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
        )
        return
    }

    /** null = wird noch geprüft. */
    val replaceable by produceState<Boolean?>(null, post.id) {
        val result = canReplace()
        // Ausdrücklich auf dem Haupt-Thread: In Klick-Tests käme das Ergebnis sonst direkt vom
        // Hintergrund-Thread, und mitten im Bildaufbau ging die Änderung manchmal verloren.
        withContext(Dispatchers.Main.immediate) { value = result }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.post_delete_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (post.edited) R.string.post_delete_body_edited else R.string.post_delete_body))
                OutlinedButton(onClick = { onDelete(false) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.post_delete_only))
                }
                OutlinedButton(onClick = { onDelete(true) }, enabled = replaceable == true, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.post_delete_replace))
                }
                if (replaceable == false) {
                    Text(
                        stringResource(R.string.post_delete_no_replacement),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
