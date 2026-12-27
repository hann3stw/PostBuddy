package app.postbuddy.app

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.postbuddy.PostBuddyApp
import app.postbuddy.analysis.PhotoAnalyzer
import app.postbuddy.data.db.PhotoFaceEntity
import app.postbuddy.analysis.EmbeddingCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * "Du bist drauf" am Foto korrigieren, mit echter Datenbank.
 * Fotos 1–12: ich, 13–20: jemand, der mir ähnlich sieht, 21–30: Fremde, 31+: ohne Gesicht.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = PostBuddyApp::class, qualifiers = "de-w384dp-h1600dp-xhdpi")
class MeCorrectionTest : AppUiTest() {

    private val dao get() = container.database.analysisDao()
    private val repo get() = container.analysisRepository
    private val coordinator get() = container.eventCoordinator

    private suspend fun setUp(choose: Boolean = true): Long {
        val event = TestData.event(container, 40, images = true)
        val me = TestData.person(1)
        val lookalike = TestData.face(me, seed = 500, noise = 1f)
        for (id in 1L..12) TestData.addFace(container, id, TestData.face(me, id.toInt()))
        for (id in 13L..20) TestData.addFace(container, id, TestData.face(lookalike, id.toInt()))
        for (id in 21L..30) TestData.addFace(container, id, TestData.person(id.toInt() + 50))
        if (choose) repo.setMe((1L..6).map { faceOf(it) }.toSet())
        return event
    }

    private suspend fun faceOf(photo: Long) = dao.faceEmbeddings().single { it.photoId == photo }.id
    private suspend fun withMe() = dao.photosWithMe().toSet()

    @Test
    fun `a correction also fixes similar photos`() = runBlocking {
        setUp()
        val before = withMe()
        assertTrue("alle eigenen erkannt", before.containsAll((1L..12).toList()))
        val wrong = before.filter { it in 13L..20 }
        assertTrue("Ausgangslage: Verwechslungen, war $wrong", wrong.size >= 3)

        val others = coordinator.markFace(faceOf(wrong.first()), isMe = false)
        val after = withMe()
        assertFalse(wrong.first() in after)
        assertTrue("auch andere Fotos der Person", after.count { it in 13L..20 } < wrong.size - 1)
        assertTrue("ich bleibe erkannt", after.containsAll((1L..12).toList()))
        assertEquals(others, ((before - after) + (after - before) - wrong.first()).size)

        // Doch ich: die spätere Antwort zählt, die frühere wirkt nicht mehr nach.
        coordinator.markFace(faceOf(wrong.first()), isMe = true)
        assertTrue(wrong.first() in withMe())
        assertEquals(1, dao.meLabels().size)
    }

    @Test
    fun `corrections survive a new analysis and removing the event`() = runBlocking {
        val event = setUp()
        coordinator.markFace(faceOf(3), isMe = false)
        coordinator.markFace(faceOf(25), isMe = true)
        coordinator.markWithoutFace(35, onPhoto = true)
        fun check(step: String, photos: Set<Long>) {
            assertFalse("$step: abgelehnt bleibt abgelehnt", 3L in photos)
            assertTrue("$step: bestätigt bleibt bestätigt", 25L in photos)
            assertTrue("$step: ohne Gesicht markiert", 35L in photos)
        }
        check("nach der Korrektur", withMe())

        // Neu-Analyse: neue Gesichter mit neuen Nummern und leicht anderen Werten.
        for (id in listOf(3L, 25L, 35L)) {
            val faces = dao.faceEmbeddings().filter { it.photoId == id }.map {
                PhotoFaceEntity(
                    photoId = id, boxLeft = 0, boxTop = 0, boxRight = 100, boxBottom = 100, thumbnail = ByteArray(0),
                    embedding = EmbeddingCodec.encode(TestData.face(EmbeddingCodec.decode(it.embedding), 77, noise = 0.2f)),
                )
            }
            repo.saveResult(PhotoAnalyzer.Result(dao.observeAnalysis(id).first()!!, faces))
        }
        repo.regroup()
        check("nach der Neu-Analyse", withMe())

        coordinator.removeEvent(event)
        assertEquals("Beispiele zum Lernen bleiben", 2, dao.meLabels().count { it.embedding != null && it.photoId == null })
        repo.setMe(null)
        assertTrue("Zurücksetzen löscht auch die Korrekturen", dao.meLabels().isEmpty())
    }

    @Test
    fun `it also works without choosing faces first`() = runBlocking {
        setUp(choose = false)
        assertTrue(withMe().isEmpty())
        coordinator.markFace(faceOf(1), isMe = true)
        assertTrue(withMe().count { it in 1L..12 } >= 9)
        assertTrue(container.settingsRepository.current().meEmbedding != null)
        repo.setMe(null)
        assertTrue(withMe().isEmpty())
    }

    @Test
    fun `correct it in the photo screen`() {
        val wrong = runBlocking { setUp(); withMe().first { it in 13L..20 } }
        launch()
        waitForText("Galerie")
        ui.onAllNodesWithText("Galerie").onLast().performClick()
        openPhoto(wrong)
        waitForText("Du bist drauf")
        shot("me-1-falsch")
        ui.onNodeWithContentDescription("Gesicht: du").performScrollTo().performClick()
        waitForText("Bist du das?")
        shot("me-2-frage", dialog = true)
        ui.onNodeWithText("Das bin ich nicht").performClick()
        waitForText("Gemerkt")
        waitForText("Du bist nicht drauf")
        shot("me-3-korrigiert")
        assertFalse(wrong in runBlocking { withMe() })

        // Foto ganz ohne Gesicht: von Hand markieren und wieder zurücknehmen.
        ui.onAllNodesWithContentDescription("Zurück").onFirst().performClick()
        openPhoto(35)
        waitForText("Ich bin auf diesem Foto")
        shot("me-4-ohne-gesicht")
        ui.onNodeWithText("Ich bin auf diesem Foto").performScrollTo().performClick()
        // Während gespeichert wird, ist der Knopf gesperrt.
        waitForText("Gemerkt")
        assertTrue(35L in runBlocking { withMe() })
        ui.onNodeWithText("Doch nicht drauf").performScrollTo().performClick()
        waitForText("Du bist nicht drauf")
        ui.waitUntil(10_000) { 35L !in runBlocking { withMe() } }
    }

    private fun openPhoto(id: Long) {
        // Kachel mit der Fotonummer; die Galerie zeigt alle 40 Fotos im hohen Fenster.
        val name = "IMG_%03d.jpg".format(id)
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodesWithContentDescription(name).onFirst().performClick()
        waitForText(name)
    }
}
