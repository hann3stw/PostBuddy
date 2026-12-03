package app.postbuddy.ui.rules

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.posts.PostRulesConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PostRulesViewModel(private val container: AppContainer) : ViewModel() {

    val rules: StateFlow<PostRulesConfig> = container.postRules.rules

    /** Regeln speichern und Vorschläge neu bauen (bearbeitete Posts bleiben). */
    fun update(config: PostRulesConfig) = viewModelScope.launch {
        if (config.sanitized() == rules.value) return@launch
        container.postRules.save(config)
        container.eventCoordinator.replan()
    }

    fun reset() = update(PostRulesConfig())

    fun export(uri: Uri, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = runCatching {
            withContext(Dispatchers.IO) {
                container.appContext.contentResolver.openOutputStream(uri, "wt")!!.use {
                    it.write(rules.value.toJson().toByteArray())
                }
            }
        }.isSuccess
        onResult(ok)
    }

    fun import(uri: Uri, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val config = runCatching {
            withContext(Dispatchers.IO) {
                val text = container.appContext.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                PostRulesConfig.fromJson(text)
            }
        }.getOrNull()
        if (config != null) update(config)
        onResult(config != null)
    }
}
