package app.postbuddy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.postbuddy.ui.PostBuddyRoot
import app.postbuddy.ui.theme.PostBuddyTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Helle Symbole auf dunklem Hintergrund, unabhängig vom System-Theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            PostBuddyTheme { PostBuddyRoot() }
        }
    }

    override fun onStart() {
        super.onStart()
        // Bei jedem Öffnen kurz nach neuen Fotos sehen (sehr günstig, nur Metadaten).
        val coordinator = (application as PostBuddyApp).container.folderCoordinator
        lifecycleScope.launch { coordinator.onAppForeground() }
    }
}
