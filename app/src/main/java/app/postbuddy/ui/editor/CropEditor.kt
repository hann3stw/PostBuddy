package app.postbuddy.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.postbuddy.R
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.posts.PostRules
import app.postbuddy.posts.SmartCrop
import app.postbuddy.ui.common.imageModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Zuschnitt bearbeiten: Das ganze Foto wird gezeigt, darüber der
 * 4:5-Rahmen. Ein Finger verschiebt ihn, zwei Finger ändern seine Größe.
 * Die gestrichelten Linien zeigen, was im 3:4-Profilraster sichtbar bleibt.
 */
@Composable
fun CropEditor(
    photo: PhotoEntity,
    imageWidth: Int,
    imageHeight: Int,
    initial: SmartCrop.Rect,
    autoCrop: suspend () -> SmartCrop.Rect,
    onDone: (SmartCrop.Rect) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ratio = if (imageWidth > 0 && imageHeight > 0) imageWidth.toFloat() / imageHeight else 3f / 4f
    // Breite des Rahmens (normiert) bei voller Höhe bzw. voller Breite.
    val maxW = if (ratio > PostRules.ASPECT) PostRules.ASPECT / ratio else 1f
    val minW = maxW * MIN_SCALE
    var crop by remember(photo.id) { mutableStateOf(fit(initial, ratio, minW, maxW)) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val density = LocalDensity.current
            val availW = constraints.maxWidth.toFloat()
            val availH = constraints.maxHeight.toFloat()
            val dispW = minOf(availW, availH * ratio)
            val dispH = dispW / ratio
            val current by rememberUpdatedState(crop)
            Box(Modifier.size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })) {
                AsyncImage(
                    model = imageModel(context, photo),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(ratio) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val c = current
                                val w = ((c.right - c.left) * zoom).coerceIn(minW, maxW)
                                val h = w * ratio / PostRules.ASPECT
                                val cx = (c.left + c.right) / 2f + pan.x / size.width
                                val cy = (c.top + c.bottom) / 2f + pan.y / size.height
                                crop = place(cx, cy, w, h)
                            }
                        },
                ) {
                    val l = crop.left * size.width
                    val t = crop.top * size.height
                    val r = crop.right * size.width
                    val b = crop.bottom * size.height
                    val shade = Color.Black.copy(alpha = 0.6f)
                    drawRect(shade, Offset.Zero, Size(size.width, t))
                    drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
                    drawRect(shade, Offset(0f, t), Size(l, b - t))
                    drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
                    // Drittel-Linien
                    val thin = Color.White.copy(alpha = 0.35f)
                    for (k in 1..2) {
                        val x = l + (r - l) * k / 3f
                        val y = t + (b - t) * k / 3f
                        drawLine(thin, Offset(x, t), Offset(x, b), strokeWidth = 1.dp.toPx())
                        drawLine(thin, Offset(l, y), Offset(r, y), strokeWidth = 1.dp.toPx())
                    }
                    // 3:4-Profilraster
                    val margin = (r - l) * (1f - GRID_WIDTH) / 2f
                    val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
                    val amber = Color(0xFFFFC857)
                    drawLine(amber, Offset(l + margin, t), Offset(l + margin, b), strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                    drawLine(amber, Offset(r - margin, t), Offset(r - margin, b), strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                    drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
                }
            }
        }
        Text(
            stringResource(R.string.crop_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { scope.launch { crop = fit(autoCrop(), ratio, minW, maxW) } }) {
                Text(stringResource(R.string.crop_auto), color = Color.White)
            }
            TextButton(onClick = { crop = place(0.5f, 0.5f, maxW, maxW * ratio / PostRules.ASPECT) }) {
                Text(stringResource(R.string.crop_full), color = Color.White)
            }
            Box(Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text(stringResource(R.string.dialog_cancel), color = Color.White) }
            Button(onClick = { onDone(crop) }) { Text(stringResource(R.string.crop_apply)) }
        }
    }
}

/** Kleinster Rahmen: Anteil des größtmöglichen. */
private const val MIN_SCALE = 0.35f

/** Das 3:4-Profilraster zeigt von einem 4:5-Bild die mittleren 93,75 % der Breite. */
private const val GRID_WIDTH = (3f / 4f) / PostRules.ASPECT

/** Rahmen mit Mittelpunkt (cx, cy) und Größe (w, h), ganz im Bild. */
private fun place(cx: Float, cy: Float, w: Float, h: Float): SmartCrop.Rect {
    val ww = w.coerceAtMost(1f)
    val hh = h.coerceAtMost(1f)
    val left = (cx - ww / 2f).coerceIn(0f, 1f - ww)
    val top = (cy - hh / 2f).coerceIn(0f, 1f - hh)
    return SmartCrop.Rect(left, top, left + ww, top + hh)
}

/** Gespeicherten Zuschnitt auf exakt 4:5 und erlaubte Größe bringen. */
private fun fit(r: SmartCrop.Rect, ratio: Float, minW: Float, maxW: Float): SmartCrop.Rect {
    val w = (r.right - r.left).coerceIn(minW, maxW)
    return place((r.left + r.right) / 2f, (r.top + r.bottom) / 2f, w, w * ratio / PostRules.ASPECT)
}
