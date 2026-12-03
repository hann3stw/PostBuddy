package app.postbuddy.ui.common

import android.content.Context
import androidx.annotation.StringRes
import app.postbuddy.R
import app.postbuddy.analysis.RawPreviewStore
import app.postbuddy.analysis.TechFlags
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.folder.ImageKind
import java.util.Locale

/** Score 0..1 → "7,4" (Dezimaltrennzeichen je nach Sprache). */
fun formatScore(score: Float): String = String.format(Locale.getDefault(), "%.1f", score * 10f)

/** Negative Kennzeichen als Texte (RAW-Vorschau ist kein Mangel und fehlt hier). */
@StringRes
fun problemLabels(flags: Int): List<Int> = buildList {
    if (TechFlags.has(flags, TechFlags.EYES_CLOSED)) add(R.string.flag_eyes_closed)
    if (TechFlags.has(flags, TechFlags.BLURRY)) add(R.string.flag_blurry)
    if (TechFlags.has(flags, TechFlags.OVEREXPOSED)) add(R.string.flag_overexposed)
    if (TechFlags.has(flags, TechFlags.UNDEREXPOSED)) add(R.string.flag_underexposed)
    if (TechFlags.has(flags, TechFlags.NOISY)) add(R.string.flag_noisy)
}

/**
 * Was Coil laden soll: bei RAW die bei der Analyse gespeicherte Vorschau
 * (falls vorhanden), sonst das Original per Content-URI. Null = Platzhalter.
 */
fun imageModel(context: Context, photo: PhotoEntity): Any? =
    if (photo.kind == ImageKind.RAW) {
        RawPreviewStore(context).file(photo.id).takeIf { it.exists() }
    } else {
        photo.documentUri
    }
