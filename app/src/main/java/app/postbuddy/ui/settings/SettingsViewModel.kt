package app.postbuddy.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    /** null = lädt noch. */
    val settings: StateFlow<AppSettings?> = container.settingsRepository.settings
        .map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun onFolderPicked(uri: Uri) = viewModelScope.launch {
        container.folderCoordinator.onFolderPicked(uri)
    }

    fun setIncludeSubfolders(value: Boolean) = viewModelScope.launch {
        container.folderCoordinator.setIncludeSubfolders(value)
    }

    fun setHeavyWorkOnlyWhileCharging(value: Boolean) = viewModelScope.launch {
        container.settingsRepository.setHeavyWorkOnlyWhileCharging(value)
    }
}
