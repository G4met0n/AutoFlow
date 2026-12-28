package com.meatproxy.autoflow

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.meatproxy.autoflow.triggers.DynamicTriggerManager
import com.meatproxy.autoflow.triggers.work.LogPruningWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class AutoFlowApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var triggerManager: DynamicTriggerManager

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        triggerManager.start()
        LogPruningWorker.enqueuePeriodic(this)
    }
}
