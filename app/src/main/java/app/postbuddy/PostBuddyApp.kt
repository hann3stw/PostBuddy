package app.postbuddy

import android.app.Application

class PostBuddyApp : Application() {

    /** Zentrale Abhängigkeiten, siehe [AppContainer]. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
