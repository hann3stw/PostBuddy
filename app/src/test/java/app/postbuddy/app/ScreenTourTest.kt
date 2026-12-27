package app.postbuddy.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import app.postbuddy.PostBuddyApp
import app.postbuddy.R
import app.postbuddy.data.db.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Öffnet jeden Bildschirm einmal und sucht zerteilte Wörter und
 * abgeschnittene Texte – auf Deutsch und auf Englisch, auch mit großer Schrift.
 * Das Fenster ist extra hoch, damit alles auf einmal zu sehen ist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = PostBuddyApp::class, qualifiers = "de-w384dp-h2200dp-xhdpi")
class ScreenTourTest : AppUiTest() {

    private val problems = mutableListOf<String>()

    @Test
    fun `german`() = tour("de")

    @Test
    fun `german with large text`() {
        RuntimeEnvironment.setFontScale(1.3f)
        tour("de-gross")
    }

    @Test
    @Config(qualifiers = "en-w384dp-h2200dp-xhdpi")
    fun `english with large text`() {
        RuntimeEnvironment.setFontScale(1.3f)
        tour("en-gross")
    }

    private fun tour(name: String) {
        runBlocking {
            val event = TestData.event(container, 40, images = true)
            val me = TestData.person(1)
            for (i in 0..5) TestData.addFace(container, 5, if (i == 0) me else TestData.person(i + 50), left = i * 30)
            container.analysisRepository.setMe(setOf(container.database.analysisDao().faceEmbeddings().first().id))
            container.postPlanner.planAll()
            val post = container.database.postDao().suggested(event, Platform.INSTAGRAM).first { it.slot == 0 && it.variant == 0 }
            container.postEditor.setCustomCaption(post.id, CAPTION)
            container.postEditor.setHashtags(post.id, "sommer garten lichterketten")
        }
        launch()
        waitForText("Sommerfest")
        look("$name-01-start")
        tap("Sommerfest"); waitForText(text(R.string.new_post_button)); look("$name-02-ereignis")
        tap(text(R.string.post_open)); waitForText("Kuchen"); look("$name-03-instagram")
        tap("TikTok"); look("$name-04-tiktok")
        icon(R.string.post_edit); waitForIcon(R.string.editor_crop); look("$name-05-editor")
        ui.onAllNodesWithContentDescription(text(R.string.editor_crop)).onFirst().performClick(); look("$name-06-zuschnitt")
        back(); back(); back(); back()
        waitForText(text(R.string.nav_gallery))
        tap(text(R.string.nav_gallery), last = true); waitForText(if (name.startsWith("en")) "7.0" else "7,0"); look("$name-07-galerie")
        icon("IMG_005.jpg"); waitForIcon(R.string.detail_me_face_you); look("$name-07b-foto")
        icon(R.string.detail_me_face_you); waitForText(text(R.string.detail_me_ask_title)); look("$name-07c-frage", dialog = true)
        tap(text(R.string.detail_me_no)); waitForIcon(R.string.detail_me_face_other); waitForText(text(R.string.detail_me_mark_no_face)); look("$name-07d-korrigiert")
        back()
        tap(text(R.string.nav_settings), last = true); waitForText(text(R.string.rules_open)); look("$name-08-einstellungen")
        tap(text(R.string.rules_open)); look("$name-09-regeln")
        assertEquals("Zerteilte oder abgeschnittene Texte", "", problems.distinct().joinToString("\n"))
    }

    private fun text(id: Int) = activity.getString(id)

    private fun tap(text: String, last: Boolean = false) {
        val nodes = ui.onAllNodesWithText(text)
        (if (last) nodes.onLast() else nodes.onFirst()).performClick()
        ui.waitForIdle()
    }

    private fun icon(id: Int) = icon(text(id))

    private fun icon(description: String) {
        ui.onAllNodesWithContentDescription(description).onFirst().performClick()
        ui.waitForIdle()
    }

    private fun waitForIcon(id: Int) = ui.waitUntil(10_000) {
        ui.onAllNodesWithContentDescription(text(id)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun back() {
        ui.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
    }

    private fun look(name: String, dialog: Boolean = false) {
        ui.waitForIdle()
        shot(name, dialog)
        val texts = ui.onAllNodes(SemanticsMatcher("Text") { it.config.contains(SemanticsActions.GetTextLayoutResult) }, useUnmergedTree = true)
        for (node in texts.fetchSemanticsNodes()) {
            val result = mutableListOf<TextLayoutResult>()
            ui.runOnUiThread { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(result) }
            val layout = result.firstOrNull() ?: continue
            val s = layout.layoutInput.text.text
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                if (end in 1 until s.length && s[end - 1].isLetterOrDigit() && s[end].isLetterOrDigit()) problems += "$name: Wort zerteilt: $s"
            }
            val cut = layout.multiParagraph.didExceedMaxLines || layout.isLineEllipsized(layout.lineCount - 1) ||
                layout.multiParagraph.height > node.size.height + 2
            if (cut && s != CAPTION) problems += "$name: abgeschnitten: $s"
        }
    }

    private companion object {
        const val CAPTION = "Ein langer Abend im Garten, mit Lichterketten und viel zu viel Kuchen."
    }
}
