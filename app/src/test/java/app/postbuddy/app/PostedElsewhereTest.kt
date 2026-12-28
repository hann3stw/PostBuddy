package app.postbuddy.app

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.db.Platform
import app.postbuddy.data.db.PostEntity
import app.postbuddy.posts.SmartCrop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Auf einer Plattform gepostet, die andere Version danach noch bearbeiten. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = PostBuddyApp::class, qualifiers = "de-w384dp-h2200dp-xhdpi")
class PostedElsewhereTest : AppUiTest() {

    private val dao get() = container.database.postDao()
    private val editor get() = container.postEditor
    private val crop = SmartCrop.Rect(0.1f, 0.1f, 0.5f, 0.6f)

    private suspend fun firstPost(): PostEntity {
        val event = TestData.event(container, 40, images = true)
        container.postPlanner.planAll()
        return dao.suggested(event, Platform.INSTAGRAM).first { it.slot == 0 && it.variant == 0 }
    }

    private suspend fun photos(id: Long) = dao.rawPhotos(id).sortedBy { it.position }
    private suspend fun frames(id: Long) = container.postPlanner.tiktokFrames(dao.photosOf(id))

    /** Fotos und Reihenfolge lassen sich nicht mehr ändern. */
    private suspend fun assertPhotosFixed(id: Long) {
        val before = photos(id)
        val other = (1L..40).first { n -> before.none { it.photoId == n } }
        editor.reorder(id, before.map { it.photoId }.reversed())
        editor.swap(id, 0, other)
        editor.add(id, other)
        editor.remove(id, 0)
        assertEquals(before, photos(id))
    }

    @Test
    fun `instagram first, then only the tiktok version changes`() = runBlocking {
        val id = firstPost().id
        container.eventCoordinator.setPosted(id, true)
        val before = photos(id)
        assertPhotosFixed(id)
        assertFalse(editor.setCrop(id, 0, crop))
        assertTrue(editor.setTikTokCrop(id, 0, crop))
        editor.setTikTokTexts(id, "Titel", "Text", "sommer")
        editor.finish(id, before.map { it.photoId }.toSet())

        assertEquals(crop, frames(id)[0])
        assertEquals(before.map { listOf(it.photoId, it.cropLeft, it.cropTop, it.cropRight, it.cropBottom) },
            photos(id).map { listOf(it.photoId, it.cropLeft, it.cropTop, it.cropRight, it.cropBottom) })
        val post = dao.get(id)!!
        assertEquals("Titel", post.tiktokTitle)
        assertTrue(post.postedOn(Platform.INSTAGRAM))
        // Danach auch auf TikTok: jetzt steht alles fest.
        container.eventCoordinator.setTikTokPosted(id, true)
        assertFalse(editor.setTikTokCrop(id, 0, null))
    }

    @Test
    fun `tiktok first, then only the instagram version changes`() = runBlocking {
        val id = firstPost().id
        container.eventCoordinator.setTikTokPosted(id, true)
        val published = frames(id)
        assertPhotosFixed(id)
        assertFalse(editor.setTikTokCrop(id, 0, crop))
        assertTrue(editor.setCrop(id, 0, crop))
        assertEquals(crop.left, photos(id)[0].cropLeft)
        assertEquals("TikTok-Ausschnitte bleiben wie veröffentlicht", published, frames(id))
    }

    @Test
    fun `edit the tiktok version in the app after posting on instagram`() {
        val id = runBlocking { firstPost().id.also { container.eventCoordinator.setPosted(it, true) } }
        launch()
        waitForText("Sommerfest")
        ui.onAllNodesWithText("Sommerfest").onFirst().performClick()
        waitForText("Eigenen Post anlegen")
        // Karte unter der Überschrift "Auf Instagram gepostet"
        waitForText("Auf Instagram gepostet ")
        ui.onAllNodesWithText("Auf Instagram gepostet ", substring = true).onFirst().performClick()
        waitForText("Instagram")
        ui.waitUntil(10_000) { ui.onAllNodesWithText("TikTok").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Insta ist veröffentlicht", 0, count("Bearbeiten"))
        shot("tt-1-insta")
        ui.onAllNodesWithText("TikTok").onFirst().performClick()
        waitForText("TikTok-Version bearbeiten")
        shot("tt-2-tiktok")
        ui.onAllNodesWithContentDescription("Bearbeiten").onFirst().performClick()
        waitForText("Dieser Post ist schon auf Instagram")
        shot("tt-3-editor")
        assertEquals(0, count("Foto tauschen") + count("Entfernen") + count("Ziehen zum Verschieben"))
        assertEquals(runBlocking { photos(id).size }, count("Ausschnitt"))
    }

    private fun count(description: String) = ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size
}
