package app.postbuddy.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import app.postbuddy.AppContainer
import app.postbuddy.MainActivity
import app.postbuddy.PostBuddyApp
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Startet die echte App ohne Handy. Mit PB_SHOTS_DIR=/pfad entstehen Screenshots. */
abstract class AppUiTest {

    @get:Rule(order = 0)
    val work = WorkRule()

    @get:Rule(order = 1)
    val ui = createEmptyComposeRule()

    protected lateinit var activity: MainActivity

    protected val container: AppContainer get() = (RuntimeEnvironment.getApplication() as PostBuddyApp).container

    protected fun launch() {
        // Einmalige Arbeiten nach einem Update vorziehen: Sie bauen die Vorschläge
        // neu und würden sonst je nach Rechner mitten in den Test fallen.
        runBlocking { container.eventCoordinator.onAppForeground() }
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity = it }
    }

    protected fun shot(name: String, dialog: Boolean = false) {
        val dir = System.getenv("PB_SHOTS_DIR")?.let(::File) ?: return
        ui.waitForIdle()
        dir.mkdirs()
        val window = if (dialog) ShadowDialog.getLatestDialog().window!! else activity.window
        val view = window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(image)) }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun waitForText(text: String) = ui.waitUntil(10_000) {
        ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    protected fun waitGone(text: String) = ui.waitUntil(10_000) {
        ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()
    }
}
