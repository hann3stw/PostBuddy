package app.postbuddy.app

import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment

/** WorkManager für Tests: Jobs lassen sich einplanen, tun aber nichts. */
class WorkRule : ExternalResource() {

    override fun before() {
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(context: Context, className: String, params: WorkerParameters): ListenableWorker =
                    IdleWorker(context, params)
            })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(RuntimeEnvironment.getApplication(), config)
    }

    class IdleWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }
}
