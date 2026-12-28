package app.postbuddy.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.db.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Klickt sich durch die echte App: Post löschen, ersetzen und anlegen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = PostBuddyApp::class, qualifiers = "de-w384dp-h832dp-xhdpi")
class PostFlowTest : AppUiTest() {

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
        launch()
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
    fun `the delete dialog survives a rebuild of the suggestions`() {
        val event = openEvent(60)
        waitForText("Post 1")
        fun openDialog() {
            ui.onAllNodesWithContentDescription("Löschen").onFirst().performClick()
            waitForText("Post löschen?")
        }
        // Neu gebaut mit denselben Fotos (z. B. beim Start nach einem Update): Der Dialog gilt weiter.
        openDialog()
        val before = ids(event)
        runBlocking {
            container.database.eventDao().setPlanSignature(event, null)
            container.postPlanner.planAll()
        }
        val rebuilt = ids(event)
        assertTrue("wirklich neu angelegt", rebuilt.none { it in before })
        ui.onNodeWithText("Nur löschen").performClick()
        waitGone("Post löschen?")
        ui.waitUntil(10_000) { ids(event) == rebuilt.drop(1) }
        ui.waitUntil(10_000) { !scrollTo("Post 3") } // Liste ist aktualisiert
        assertTrue(scrollTo("Post 1"))

        // Den Post gibt es gar nicht mehr: Der Dialog schließt sich.
        openDialog()
        runBlocking { container.postPlanner.delete(ids(event).first(), replace = false) }
        waitGone("Post löschen?")
        assertEquals(1, suggestions(event))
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
