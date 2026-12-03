package app.postbuddy.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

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
 *  4 – Etappe 3: KI-Urteil (photo_ai), Gesamtwert (final_score)
 *  5 – "Das bin ich": Gesichter (photo_face), has_me
 */
@Database(
    entities = [PhotoEntity::class, PhotoAnalysisEntity::class, PhotoAiEntity::class, PhotoFaceEntity::class],
    version = 5,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = PostBuddyDatabase.Migration3To4::class),
        AutoMigration(from = 4, to = 5),
    ],
)
abstract class PostBuddyDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun analysisDao(): AnalysisDao

    /** Bisherige Fotos: Gesamtwert = technischer Score, bis die KI sie bewertet hat. */
    class Migration3To4 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE photo_analysis SET final_score = technical_score WHERE final_score < 0")
        }
    }

    companion object {
        fun create(context: Context): PostBuddyDatabase =
            Room.databaseBuilder(context, PostBuddyDatabase::class.java, "postbuddy.db")
                .build()
    }
}
