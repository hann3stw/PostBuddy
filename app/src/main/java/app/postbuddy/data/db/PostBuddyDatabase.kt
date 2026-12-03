package app.postbuddy.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Zentrale lokale Datenbank.
 *
 * Versionierung: Ab Etappe 2 kommen Tabellen hinzu (Analyse-Cache, Scores,
 * Entscheidungs-Log, Post-Historie). Jede Änderung bekommt eine echte
 * Migration, damit Lerndaten bei App-Updates nie verloren gehen.
 */
@Database(
    entities = [PhotoEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class PostBuddyDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao

    companion object {
        fun create(context: Context): PostBuddyDatabase =
            Room.databaseBuilder(context, PostBuddyDatabase::class.java, "postbuddy.db")
                .build()
    }
}
