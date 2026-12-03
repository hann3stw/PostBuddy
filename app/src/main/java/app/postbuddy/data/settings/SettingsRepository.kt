package app.postbuddy.data.settings

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Unveränderlicher Schnappschuss aller App-Einstellungen. */
data class AppSettings(
    /** Tree-URI des per SAF gewählten Fotoordners, oder null. */
    val folderUri: Uri? = null,
    /** Anzeigename des Ordners (zum Zeitpunkt der Auswahl gemerkt). */
    val folderName: String? = null,
    val includeSubfolders: Boolean = true,
    /** Schwere Arbeit (Analyse, Training) im Hintergrund nur beim Laden. */
    val heavyWorkOnlyWhileCharging: Boolean = true,
    /** Zeitpunkt des letzten erfolgreichen Ordner-Scans (epoch millis). */
    val lastScanAt: Long? = null,
    /**
     * Altbestand nur analysieren, wenn jünger als so viele Tage (0 = alle).
     * Neu hinzugekommene Fotos werden immer analysiert.
     */
    val analysisWindowDays: Int = DEFAULT_ANALYSIS_WINDOW_DAYS,
) {
    /** Untergrenze für das Dateidatum des Altbestands (epoch millis). */
    fun analysisCutoff(now: Long = System.currentTimeMillis()): Long =
        if (analysisWindowDays <= 0) 0L else now - analysisWindowDays * 24L * 60 * 60 * 1000

    companion object {
        const val DEFAULT_ANALYSIS_WINDOW_DAYS = 30
        val ANALYSIS_WINDOW_OPTIONS = listOf(7, 30, 90, 0)
    }
}

/**
 * Kleine Einstellungen liegen in DataStore (Key-Value). Größere strukturierte
 * Daten (Scores, Entscheidungen, Post-Historie) liegen in Room.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val FOLDER_URI = stringPreferencesKey("folder_uri")
        val FOLDER_NAME = stringPreferencesKey("folder_name")
        val INCLUDE_SUBFOLDERS = booleanPreferencesKey("include_subfolders")
        val HEAVY_ONLY_CHARGING = booleanPreferencesKey("heavy_only_charging")
        val LAST_SCAN_AT = longPreferencesKey("last_scan_at")
        val ANALYSIS_WINDOW_DAYS = intPreferencesKey("analysis_window_days")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { p ->
        AppSettings(
            folderUri = p[Keys.FOLDER_URI]?.let(Uri::parse),
            folderName = p[Keys.FOLDER_NAME],
            includeSubfolders = p[Keys.INCLUDE_SUBFOLDERS] ?: true,
            heavyWorkOnlyWhileCharging = p[Keys.HEAVY_ONLY_CHARGING] ?: true,
            lastScanAt = p[Keys.LAST_SCAN_AT],
            analysisWindowDays = p[Keys.ANALYSIS_WINDOW_DAYS] ?: AppSettings.DEFAULT_ANALYSIS_WINDOW_DAYS,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setFolder(uri: Uri, name: String?) = context.settingsDataStore.edit {
        it[Keys.FOLDER_URI] = uri.toString()
        if (name != null) it[Keys.FOLDER_NAME] = name else it.remove(Keys.FOLDER_NAME)
        it.remove(Keys.LAST_SCAN_AT)
    }

    suspend fun setIncludeSubfolders(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.INCLUDE_SUBFOLDERS] = value }

    suspend fun setHeavyWorkOnlyWhileCharging(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.HEAVY_ONLY_CHARGING] = value }

    suspend fun setAnalysisWindowDays(value: Int) =
        context.settingsDataStore.edit { it[Keys.ANALYSIS_WINDOW_DAYS] = value }

    suspend fun setLastScanAt(value: Long) =
        context.settingsDataStore.edit { it[Keys.LAST_SCAN_AT] = value }
}
