package app.postbuddy.ui.common

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * Sprache der App-Oberfläche, unabhängig von der Systemsprache.
 * Nutzt die Android-Funktion „App-Sprachen“ (ab Android 13); die Wahl
 * erscheint auch in den Systemeinstellungen der App.
 */
object AppLanguage {
    /** Leer = Systemsprache. */
    val choices = listOf("", "de", "en")

    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun current(context: Context): String {
        if (!isSupported) return ""
        val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
        return if (locales.isEmpty) "" else locales[0].language
    }

    /** Setzt die Sprache; Android baut die Oberfläche danach selbst neu auf. */
    fun set(context: Context, tag: String) {
        if (!isSupported) return
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }
}
