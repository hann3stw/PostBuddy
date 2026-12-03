package app.postbuddy.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Zentrale lokale Datenbank.
 *
 * Jede Schemaänderung bekommt eine echte Migration (hier: automatische
 * Room-Migrationen anhand der exportierten Schemas in app/schemas), damit
 * Analyse- und Lerndaten bei App-Updates nie verloren gehen.
 *
 * Versionen:
 *  1 – Etappe 1: Fotos
 *  2 – Etappe 2: technische Analyse, Embeddings, Serien
 *  3 – Kalibrierung: Kantenschärfe, Gesichtsbelichtung, Augen-Diagnose
 */
@Database(
    entities = [PhotoEntity::class, PhotoAnalysisEntity::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class PostBuddyDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun analysisDao(): AnalysisDao

    companion object {
        fun create(context: Context): PostBuddyDatabase =
            Room.databaseBuilder(context, PostBuddyDatabase::class.java, "postbuddy.db")
                .build()
    }
}
