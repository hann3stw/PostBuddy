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
 *  6 – Etappe 4: Ereignisse (events, photos.event_id), Post-Vorschläge (posts, post_photos)
 * 12 – Ort und Uhrzeit (photo_meta), Motive für den Zuschnitt, Bildnotizen, vorläufige Vorschläge
 * 13 – Selbst angelegte Posts, gelöschte Posts (removed_posts)
 * 14 – "Das bin ich" am Foto korrigieren (me_labels, photo_face.is_me)
 * 15 – Eigene Reihenfolge für TikTok, wenn Instagram schon gepostet ist (und umgekehrt)
 */
@Database(
    entities = [
        PhotoEntity::class, PhotoAnalysisEntity::class, app.postbuddy.learning.PhotoFeedbackEntity::class, PhotoAiEntity::class, PhotoFaceEntity::class,
        EventEntity::class, PostEntity::class, PostPhotoEntity::class, PhotoMetaEntity::class, RemovedPostEntity::class,
        MeLabelEntity::class,
    ],
    version = 15,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = PostBuddyDatabase.Migration3To4::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 14, to = 15),
    ],
)
abstract class PostBuddyDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun analysisDao(): AnalysisDao
    abstract fun eventDao(): EventDao
    abstract fun postDao(): PostDao
    abstract fun photoMetaDao(): PhotoMetaDao
    abstract fun feedbackDao(): app.postbuddy.learning.FeedbackDao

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
