package app.postbuddy

import android.content.Context
import app.postbuddy.ai.AiService
import app.postbuddy.ai.ModelStore
import app.postbuddy.analysis.AnalysisRepository
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.folder.PhotoFolderRepository
import app.postbuddy.data.settings.SettingsRepository
import app.postbuddy.domain.EventCoordinator
import app.postbuddy.posts.PostExporter
import app.postbuddy.posts.PostPlanner
import app.postbuddy.work.WorkScheduler

/**
 * Einfache, manuelle Dependency Injection: Hier werden alle langlebigen
 * Objekte genau einmal erzeugt. Bewusst ohne Hilt/Dagger, damit der Code
 * ohne Framework-Wissen nachvollziehbar bleibt.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: PostBuddyDatabase by lazy { PostBuddyDatabase.create(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val folderRepository: PhotoFolderRepository by lazy {
        PhotoFolderRepository(appContext, settingsRepository, database)
    }
    val workScheduler: WorkScheduler by lazy { WorkScheduler(appContext, settingsRepository) }
    val analysisRepository: AnalysisRepository by lazy { AnalysisRepository(database, settingsRepository) }
    val modelStore: ModelStore by lazy { ModelStore(appContext) }
    val aiService: AiService by lazy { AiService(appContext, settingsRepository, modelStore) }
    val postPlanner: PostPlanner by lazy { PostPlanner(database, settingsRepository, analysisRepository, aiService) }
    val postExporter: PostExporter by lazy { PostExporter(appContext) }
    val eventCoordinator: EventCoordinator by lazy {
        EventCoordinator(settingsRepository, folderRepository, workScheduler, analysisRepository, database, postPlanner)
    }
}
