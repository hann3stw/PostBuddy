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
import app.postbuddy.ai.CaptionLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Unveränderlicher Schnappschuss aller App-Einstellungen. */
data class AppSettings(
    /**
     * Früherer einzelner Fotoordner (bis 0.1.13). Wird beim Start in ein
     * Ereignis umgewandelt und danach gelöscht.
     */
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
    /** KI-Bewertung (Etappe 3) aktiv, sobald das Modell installiert ist. */
    val aiEnabled: Boolean = true,
    /** Sprache für Beschreibung, Caption und Hashtags. */
    val captionLanguage: CaptionLanguage = defaultCaptionLanguage(),
    /**
     * GPU für das Modell meiden (automatisch gesetzt, wenn die GPU auf diesem
     * Gerät abgestürzt ist oder falsche Ergebnisse liefert).
     */
    val aiAvoidGpu: Boolean = false,
    /**
     * Ein GPU-Versuch wurde begonnen, aber nicht abgeschlossen. Steht das beim
     * nächsten Start noch, ist die App dabei abgestürzt → nur noch CPU.
     */
    val aiGpuAttemptPending: Boolean = false,
    /**
     * "Das bin ich": Mittelwert deiner Gesichts-Embeddings (Base64), oder
     * null, solange du dich nicht ausgewählt hast. Bleibt auf dem Gerät.
     */
    val meEmbedding: String? = null,
    /** Etappe 6: aus deinen Entscheidungen lernen, welche Fotos du magst. */
    val learnPhotos: Boolean = true,
    /** Etappe 6: neue Texte an deinen Caption-Stil anpassen. */
    val learnCaptions: Boolean = true,
    /** "Gelerntes zurücksetzen": nur Entscheidungen danach zählen (epoch millis). */
    val learnSince: Long = 0L,
    /** Aufnahmeort (aus den Fotos) in Captions und Hashtags verwenden. */
    val usePlace: Boolean = true,
) {
    /** Dein Gesichts-Embedding, oder null. */
    fun meVector(): FloatArray? = meEmbedding?.let {
        app.postbuddy.analysis.EmbeddingCodec.decode(android.util.Base64.decode(it, android.util.Base64.NO_WRAP))
    }

    /** Untergrenze für das Dateidatum des Altbestands (epoch millis). */
    fun analysisCutoff(now: Long = System.currentTimeMillis()): Long =
        if (analysisWindowDays <= 0) 0L else now - analysisWindowDays * 24L * 60 * 60 * 1000

    companion object {
        const val DEFAULT_ANALYSIS_WINDOW_DAYS = 30
        val ANALYSIS_WINDOW_OPTIONS = listOf(7, 30, 90, 0)

        /** Nach der Systemsprache, nicht nach der (umstellbaren) App-Sprache. */
        fun defaultCaptionLanguage(): CaptionLanguage {
            val system = android.content.res.Resources.getSystem().configuration.locales
            val language = if (system.isEmpty) java.util.Locale.getDefault().language else system[0].language
            return if (language == "de") CaptionLanguage.DE else CaptionLanguage.EN
        }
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
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val CAPTION_LANGUAGE = stringPreferencesKey("caption_language")
        val AI_AVOID_GPU = booleanPreferencesKey("ai_avoid_gpu")
        val AI_GPU_ATTEMPT = booleanPreferencesKey("ai_gpu_attempt")
        val ME_EMBEDDING = stringPreferencesKey("me_embedding")
        val LEARN_PHOTOS = booleanPreferencesKey("learn_photos")
        val LEARN_CAPTIONS = booleanPreferencesKey("learn_captions")
        val LEARN_SINCE = longPreferencesKey("learn_since")
        val USE_PLACE = booleanPreferencesKey("use_place")
        val AI_FAILURE_RETRY = intPreferencesKey("ai_failure_retry")
        val IDENTITY_VERSION = intPreferencesKey("identity_version")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { p ->
        AppSettings(
            folderUri = p[Keys.FOLDER_URI]?.let(Uri::parse),
            folderName = p[Keys.FOLDER_NAME],
            includeSubfolders = p[Keys.INCLUDE_SUBFOLDERS] ?: true,
            heavyWorkOnlyWhileCharging = p[Keys.HEAVY_ONLY_CHARGING] ?: true,
            lastScanAt = p[Keys.LAST_SCAN_AT],
            analysisWindowDays = p[Keys.ANALYSIS_WINDOW_DAYS] ?: AppSettings.DEFAULT_ANALYSIS_WINDOW_DAYS,
            aiEnabled = p[Keys.AI_ENABLED] ?: true,
            captionLanguage = CaptionLanguage.fromCode(p[Keys.CAPTION_LANGUAGE]) ?: AppSettings.defaultCaptionLanguage(),
            aiAvoidGpu = p[Keys.AI_AVOID_GPU] ?: false,
            aiGpuAttemptPending = p[Keys.AI_GPU_ATTEMPT] ?: false,
            meEmbedding = p[Keys.ME_EMBEDDING],
            learnPhotos = p[Keys.LEARN_PHOTOS] ?: true,
            learnCaptions = p[Keys.LEARN_CAPTIONS] ?: true,
            learnSince = p[Keys.LEARN_SINCE] ?: 0L,
            usePlace = p[Keys.USE_PLACE] ?: true,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setFolder(uri: Uri, name: String?) = context.settingsDataStore.edit {
        it[Keys.FOLDER_URI] = uri.toString()
        if (name != null) it[Keys.FOLDER_NAME] = name else it.remove(Keys.FOLDER_NAME)
        it.remove(Keys.LAST_SCAN_AT)
    }

    /** Früheren einzelnen Fotoordner vergessen (ist jetzt ein Ereignis). */
    suspend fun clearLegacyFolder() = context.settingsDataStore.edit {
        it.remove(Keys.FOLDER_URI)
        it.remove(Keys.FOLDER_NAME)
        it.remove(Keys.LAST_SCAN_AT)
    }

    suspend fun setIncludeSubfolders(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.INCLUDE_SUBFOLDERS] = value }

    suspend fun setHeavyWorkOnlyWhileCharging(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.HEAVY_ONLY_CHARGING] = value }

    suspend fun setAnalysisWindowDays(value: Int) =
        context.settingsDataStore.edit { it[Keys.ANALYSIS_WINDOW_DAYS] = value }

    suspend fun setAiEnabled(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.AI_ENABLED] = value }

    suspend fun setUsePlace(value: Boolean) = context.settingsDataStore.edit { it[Keys.USE_PLACE] = value }

    suspend fun setLearnPhotos(value: Boolean) = context.settingsDataStore.edit { it[Keys.LEARN_PHOTOS] = value }

    suspend fun setLearnCaptions(value: Boolean) = context.settingsDataStore.edit { it[Keys.LEARN_CAPTIONS] = value }

    suspend fun resetLearning(now: Long = System.currentTimeMillis()) = context.settingsDataStore.edit { it[Keys.LEARN_SINCE] = now }

    suspend fun setCaptionLanguage(value: CaptionLanguage) =
        context.settingsDataStore.edit { it[Keys.CAPTION_LANGUAGE] = value.code }

    suspend fun setAiAvoidGpu(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.AI_AVOID_GPU] = value }

    suspend fun setAiGpuAttemptPending(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.AI_GPU_ATTEMPT] = value }

    /** Dein Gesichts-Embedding speichern; null = "Das bin ich" zurücksetzen. */
    suspend fun setMeEmbedding(value: FloatArray?) = context.settingsDataStore.edit {
        if (value == null) {
            it.remove(Keys.ME_EMBEDDING)
        } else {
            it[Keys.ME_EMBEDDING] = android.util.Base64.encodeToString(
                app.postbuddy.analysis.EmbeddingCodec.encode(value), android.util.Base64.NO_WRAP,
            )
        }
    }

    /** Stand, bis zu dem gescheiterte KI-Bewertungen automatisch neu versucht wurden. */
    suspend fun aiFailureRetry(): Int = context.settingsDataStore.data.first()[Keys.AI_FAILURE_RETRY] ?: 0

    suspend fun setAiFailureRetry(value: Int) =
        context.settingsDataStore.edit { it[Keys.AI_FAILURE_RETRY] = value }

    /** Stand der Wiedererkennung ("Das bin ich"), mit dem alle Fotos zuletzt geprüft wurden. */
    suspend fun identityVersion(): Int = context.settingsDataStore.data.first()[Keys.IDENTITY_VERSION] ?: 0

    suspend fun setIdentityVersion(value: Int) =
        context.settingsDataStore.edit { it[Keys.IDENTITY_VERSION] = value }

    suspend fun setLastScanAt(value: Long) =
        context.settingsDataStore.edit { it[Keys.LAST_SCAN_AT] = value }
}
