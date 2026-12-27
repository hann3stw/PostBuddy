package app.postbuddy.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import app.postbuddy.data.db.PostBuddyDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** App-Update: Die Datenbank der vorigen Version lässt sich öffnen, die Daten bleiben. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpgradeTest {

    @Test
    fun `database of version 13 opens with all data`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val schema = JSONObject(File("schemas/app.postbuddy.data.db.PostBuddyDatabase/13.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("postbuddy.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", e.getString("tableName")))
                run(e.getString("createSql"))
                e.optJSONArray("indices")?.let { idx -> for (k in 0 until idx.length()) run(idx.getJSONObject(k).getString("createSql")) }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO events (id, tree_uri, name, created_at) VALUES (1, 'content://x', 'Fest', 1)")
            db.execSQL(
                "INSERT INTO photos (id, document_uri, display_name, mime_type, kind, size_bytes, last_modified, discovered_at, analysis_state, missing, event_id) " +
                    "VALUES (5, 'content://x/5', 'a.jpg', 'image/jpeg', 'JPEG', 1, 1, 1, 'DONE', 0, 1)",
            )
            db.execSQL("INSERT INTO photo_face (photo_id, box_left, box_top, box_right, box_bottom, embedding, thumbnail) VALUES (5, 0, 0, 9, 9, x'00', x'00')")
            db.version = 13
        }
        val room = PostBuddyDatabase.create(context)
        try {
            assertEquals("Fest", room.eventDao().get(1)!!.name)
            assertEquals(listOf(false), room.analysisDao().faceEmbeddings().map { it.isMe })
            assertEquals(0, room.analysisDao().meLabels().size)
        } finally {
            room.close()
        }
    }
}
