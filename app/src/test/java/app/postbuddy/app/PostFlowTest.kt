package app.postbuddy.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import app.postbuddy.AppContainer
import app.postbuddy.MainActivity
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.db.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/**
 * Klickt sich durch die echte App: Post löschen, ersetzen und anlegen.
 * Mit PB_SHOTS_DIR=/pfad entstehen dabei Screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = PostBuddyApp::class, qualifiers = "de-w384dp-h832dp-xhdpi")
class PostFlowTest {

    @get:Rule(order = 0)
    val work = WorkRule()

    @get:Rule(order = 1)
    val ui = createEmptyComposeRule()

    private lateinit var activity: MainActivity

    private val container: AppContainer get() = (RuntimeEnvironment.getApplication() as PostBuddyApp).container

    private fun shot(name: String, dialog: Boolean = false) {
        val dir = System.getenv("PB_SHOTS_DIR")?.let(::File) ?: return
        ui.waitForIdle()
        dir.mkdirs()
        val window = if (dialog) ShadowDialog.getLatestDialog().window!! else activity.window
        val view = window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(image)) }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitForText(text: String) = ui.waitUntil(10_000) {
        ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitGone(text: String) = ui.waitUntil(10_000) {
        ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()
    }

    private fun ids(eventId: Long) = runBlocking {
        container.database.postDao().suggested(eventId, Platform.INSTAGRAM)
            .filter { it.variant == 0 && !it.kept }.sortedBy { it.slot }.map { it.id }
    }

    private fun suggestions(eventId: Long) = ids(eventId).size

    /** @return false, wenn es den Eintrag in der Liste nicht gibt */
    private fun scrollTo(text: String): Boolean = runCatching {
        ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
    }.isSuccess

    private fun openEvent(photos: Int): Long {
        val event = runBlocking { TestData.event(container, photos, images = true).also { container.postPlanner.planAll() } }
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity = it }
        waitForText("Sommerfest")
        ui.onAllNodesWithText("Sommerfest").onFirst().performClick()
        waitForText("Eigenen Post anlegen")
        return event
    }

    @Test
    fun `delete and replace a suggestion`() {
        val event = openEvent(60)
        assertEquals(3, suggestions(event))
        waitForText("Post 1")
        waitForText("braucht PostBuddy das KI-Modell") // nicht "schreibt gerade", wenn es kein Modell gibt
        shot("1-ereignis")

        ui.onAllNodesWithContentDescription("Löschen").onFirst().performClick()
        waitForText("Post löschen?")
        ui.waitUntil(10_000) { runCatching { ui.onNodeWithText("Durch neuen Vorschlag ersetzen").assertIsEnabled() }.isSuccess }
        shot("2-loeschen", dialog = true)
        val before = ids(event)
        ui.onNodeWithText("Durch neuen Vorschlag ersetzen").performClick()
        waitGone("Post löschen?")
        ui.waitUntil(10_000) { ids(event).let { it.size == 3 && it[0] != before[0] && it.drop(1) == before.drop(1) } }

        // Von hinten nach vorn löschen und warten, bis die Karte wirklich verschwunden ist.
        for (n in 3 downTo 1) {
            assertTrue("Post $n ist da", scrollTo("Post $n"))
            ui.onAllNodesWithContentDescription("Löschen").onLast().performClick()
            waitForText("Post löschen?")
            ui.onNodeWithText("Nur löschen").performClick()
            waitGone("Post löschen?")
            ui.waitUntil(10_000) { !scrollTo("Post $n") }
            assertEquals(n - 1, suggestions(event))
        }
        waitForText("Keine Vorschläge mehr")
        shot("3-alles-geloescht")
    }

    @Test
    fun `create an own post and delete it again`() {
        val event = openEvent(20)
        val before = suggestions(event)
        ui.onNodeWithText("Eigenen Post anlegen").performClick()
        waitForText("Fotos auswählen")
        ui.onNodeWithText("Post anlegen").assertIsNotEnabled()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("IMG_003.jpg").fetchSemanticsNodes().isNotEmpty() }
        listOf("IMG_003.jpg", "IMG_001.jpg", "IMG_005.jpg").forEach {
            ui.onNode(hasContentDescription(it)).performClick()
        }
        waitForText("Post mit 3 Fotos anlegen")
        shot("4-auswahl")
        ui.onNodeWithText("Post mit 3 Fotos anlegen").performClick()

        waitForText("Eigener Post")
        waitForText("Noch keine Texte")
        shot("5-eigener-post")
        val own = runBlocking { container.database.postDao().suggested(event, Platform.INSTAGRAM).single { it.own } }
        assertEquals(listOf(3L, 1L, 5L), runBlocking { container.database.postDao().rawPhotos(own.id).sortedBy { it.position }.map { it.photoId } })

        ui.onAllNodesWithContentDescription("Löschen").onLast().performClick()
        waitForText("Post löschen?")
        ui.onAllNodesWithText("Löschen").onLast().performClick()
        // Der Post schließt sich, darunter liegt wieder das Ereignis.
        waitForText("Eigenen Post anlegen")
        waitGone("Eigener Post")
        assertEquals(before, suggestions(event))
    }
}
