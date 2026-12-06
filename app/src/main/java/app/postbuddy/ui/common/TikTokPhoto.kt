package app.postbuddy.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.postbuddy.data.db.PostPhotoWithPhoto
import app.postbuddy.posts.TikTokFrame
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

/** Ein Bild der TikTok-Version (9:16), so wie es exportiert wird. */
@Composable
fun TikTokPhoto(item: PostPhotoWithPhoto, layout: TikTokFrame.Layout?, modifier: Modifier = Modifier) {
    Box(
        modifier
            .aspectRatio(TikTokFrame.ASPECT)
            .clipToBounds()
            .background(Color.Black),
    ) {
        when (layout) {
            null -> Unit
            is TikTokFrame.Layout.Fill -> CroppedPhoto(item.photo, layout.crop, Modifier.fillMaxSize(), aspect = TikTokFrame.ASPECT)
            TikTokFrame.Layout.Blur -> {
                val context = LocalContext.current
                val request = remember(item.photo.id) {
                    ImageRequest.Builder(context).data(imageModel(context, item.photo)).crossfade(true).build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(28.dp),
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.27f)))
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
