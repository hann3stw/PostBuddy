package app.postbuddy.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.postbuddy.data.db.PostPhotoWithPhoto
import app.postbuddy.posts.PostRules
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

/**
 * Zeigt ein Post-Bild genau so zugeschnitten, wie es exportiert wird
 * (größtmöglicher 4:5-Ausschnitt → entspricht ContentScale.Crop mit der
 * passenden Ausrichtung).
 */
@Composable
fun CroppedPhoto(item: PostPhotoWithPhoto, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val context = LocalContext.current
    val w = item.cropRight - item.cropLeft
    val h = item.cropBottom - item.cropTop
    val hBias = if (w < 0.999f) 2f * item.cropLeft / (1f - w) - 1f else 0f
    val vBias = if (h < 0.999f) 2f * item.cropTop / (1f - h) - 1f else 0f
    Box(modifier.aspectRatio(PostRules.ASPECT).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(imageModel(context, item.photo)).crossfade(true).build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            alignment = BiasAlignment(hBias.coerceIn(-1f, 1f), vBias.coerceIn(-1f, 1f)),
            modifier = Modifier.fillMaxSize(),
        )
    }
}
