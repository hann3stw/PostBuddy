package app.postbuddy.app

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.db.Platform
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.inTikTokOrder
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

    /** Fotos lassen sich nicht mehr austauschen, die Gepostete nicht umsortieren. */
    private suspend fun assertPhotosFixed(id: Long, posted: Platform) {
        val before = photos(id)
        val other = (1L..40).first { n -> before.none { it.photoId == n } }
        assertFalse(editor.reorder(id, before.map { it.photoId }.reversed(), posted))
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
        assertPhotosFixed(id, Platform.INSTAGRAM)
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
        assertPhotosFixed(id, Platform.TIKTOK)
        assertFalse(editor.setTikTokCrop(id, 0, crop))
        assertTrue(editor.setCrop(id, 0, crop))
        assertEquals(crop.left, photos(id)[0].cropLeft)
        assertEquals("TikTok-Ausschnitte bleiben wie veröffentlicht", published, frames(id))
    }

    private suspend fun instagram(id: Long) = photos(id).map { it.photoId }
    private suspend fun tiktok(id: Long) = dao.photosOf(id).inTikTokOrder().map { it.photo.id }

    @Test
    fun `each version keeps its own order after posting`() = runBlocking {
        // Vor dem Posten gilt die Reihenfolge für beide.
        val id = firstPost().id
        val shared = instagram(id).reversed()
        assertTrue(editor.reorder(id, shared, Platform.TIKTOK))
        assertEquals(shared, instagram(id))
        assertEquals(shared, tiktok(id))

        // Instagram gepostet → nur TikTok ändert sich, samt Ausschnitt am richtigen Bild.
        container.eventCoordinator.setPosted(id, true)
        val moved = shared.drop(1) + shared.first()
        assertTrue(editor.reorder(id, moved, Platform.TIKTOK))
        assertEquals(shared, instagram(id))
        assertEquals(moved, tiktok(id))
        editor.setTikTokCrop(id, shared.indexOf(moved[0]), crop)
        val photos = dao.photosOf(id)
        assertEquals(crop, frames(id)[photos.inTikTokOrder().first().position])
        val files = container.postExporter.exportTikTok(id, photos, frames(id)).map { it.lastPathSegment!! }
        assertEquals(List(moved.size) { "postbuddy_tiktok_${id}_${it + 1}.jpg" }, files)

        // Andersherum: TikTok gepostet → nur Instagram ändert sich.
        container.eventCoordinator.setPosted(id, false)
        container.eventCoordinator.setTikTokPosted(id, true)
        val before = photos.inTikTokOrder().map { frames(id)[it.position] }
        assertTrue(editor.reorder(id, shared.reversed(), Platform.INSTAGRAM))
        assertEquals(shared.reversed(), instagram(id))
        assertEquals(moved, tiktok(id))
        assertEquals(before, dao.photosOf(id).inTikTokOrder().map { frames(id)[it.position] })

        // Nirgends mehr gepostet → wieder eine gemeinsame Reihenfolge.
        container.eventCoordinator.setTikTokPosted(id, false)
        editor.reorder(id, shared, Platform.INSTAGRAM)
        assertEquals(shared, tiktok(id))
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
        waitForText("Schon auf Instagram gepostet")
        shot("tt-3-editor")
        assertEquals(0, count("Foto tauschen") + count("Entfernen"))
        assertEquals(runBlocking { photos(id).size }, count("Ziehen zum Verschieben"))
        assertEquals(runBlocking { photos(id).size }, count("Ausschnitt"))
    }

    private fun count(description: String) = ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size
}
