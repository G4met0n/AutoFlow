package com.meatproxy.autoflow.data.di

import android.content.Context
import android.os.Debug
import androidx.room.Room
import androidx.room.RoomDatabase
import com.meatproxy.autoflow.data.db.AutoFlowDatabase
import com.meatproxy.autoflow.data.db.dao.AutomationDao
import com.meatproxy.autoflow.data.db.dao.ContinuationDao
import com.meatproxy.autoflow.data.db.dao.ExecutionLogDao
import com.meatproxy.autoflow.data.db.dao.ProfileStateDao
import com.meatproxy.autoflow.data.db.dao.RestoreStackDao
import com.meatproxy.autoflow.data.db.dao.TelemetryDao
import com.meatproxy.autoflow.data.db.dao.TriggerIndexDao
import com.meatproxy.autoflow.data.db.dao.VariableDao
import com.meatproxy.autoflow.data.repo.DeviceStateCacheImpl
import com.meatproxy.autoflow.data.repo.RoomAutomationRepository
import com.meatproxy.autoflow.data.repo.RoomContinuationRepository
import com.meatproxy.autoflow.data.repo.RoomExecutionJournal
import com.meatproxy.autoflow.data.repo.RoomProfileStateRepository
import com.meatproxy.autoflow.data.repo.RoomTelemetryReadRepository
import com.meatproxy.autoflow.data.repo.RoomVariableRepository
import com.meatproxy.autoflow.data.security.SecretsVault
import com.meatproxy.autoflow.data.security.TinkSecretsVault
import com.meatproxy.autoflow.engine.runtime.SystemFactsProvider
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ContinuationRepository
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.ProfileStateRepository
import com.meatproxy.autoflow.engine.spi.TelemetryReadRepository
import com.meatproxy.autoflow.engine.spi.VariableInspectorPort
import com.meatproxy.autoflow.engine.spi.VariableRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "ntype"
    }

    @Provides
    @Singleton
    fun provideClock(): Clock = object : Clock {
        override fun nowEpochMs(): Long = System.currentTimeMillis()
        override fun nowNanoTime(): Long = System.nanoTime()
        override fun currentThreadCpuTimeNanos(): Long = Debug.threadCpuTimeNanos()
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AutoFlowDatabase =
        Room.databaseBuilder(context, AutoFlowDatabase::class.java, AutoFlowDatabase.DATABASE_NAME)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides fun provideAutomationDao(db: AutoFlowDatabase): AutomationDao = db.automationDao()
    @Provides fun provideTriggerIndexDao(db: AutoFlowDatabase): TriggerIndexDao = db.triggerIndexDao()
    @Provides fun provideVariableDao(db: AutoFlowDatabase): VariableDao = db.variableDao()
    @Provides fun provideProfileStateDao(db: AutoFlowDatabase): ProfileStateDao = db.profileStateDao()
    @Provides fun provideRestoreStackDao(db: AutoFlowDatabase): RestoreStackDao = db.restoreStackDao()
    @Provides fun provideContinuationDao(db: AutoFlowDatabase): ContinuationDao = db.continuationDao()
    @Provides fun provideExecutionLogDao(db: AutoFlowDatabase): ExecutionLogDao = db.executionLogDao()
    @Provides fun provideTelemetryDao(db: AutoFlowDatabase): TelemetryDao = db.telemetryDao()

    @Provides
    @Singleton
    fun provideSecretsVault(@ApplicationContext context: Context): SecretsVault =
        TinkSecretsVault(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindingsModule {
    @Binds abstract fun bindAutomationRepo(impl: RoomAutomationRepository): AutomationRepository
    @Binds abstract fun bindVariableRepo(impl: RoomVariableRepository): VariableRepository
    @Binds abstract fun bindVariableInspector(impl: RoomVariableRepository): VariableInspectorPort
    @Binds abstract fun bindProfileStateRepo(impl: RoomProfileStateRepository): ProfileStateRepository
    @Binds abstract fun bindContinuationRepo(impl: RoomContinuationRepository): ContinuationRepository
    @Binds abstract fun bindExecutionJournal(impl: RoomExecutionJournal): ExecutionJournal
    @Binds abstract fun bindTelemetryReadRepo(impl: RoomTelemetryReadRepository): TelemetryReadRepository
    @Binds abstract fun bindDeviceStateCache(impl: DeviceStateCacheImpl): DeviceStateCachePort
    @Binds abstract fun bindSystemFacts(impl: DeviceStateCacheImpl): SystemFactsProvider
    @Binds abstract fun bindTaskerPluginCatalog(impl: com.meatproxy.autoflow.data.plugin.TaskerPluginDiscovery): com.meatproxy.autoflow.engine.spi.TaskerPluginCatalogPort
    @Binds abstract fun bindUiPreferences(impl: com.meatproxy.autoflow.data.prefs.SharedPrefsUiPreferences): com.meatproxy.autoflow.engine.spi.UiPreferencesPort
    @Binds abstract fun bindInstalledAppCatalog(impl: com.meatproxy.autoflow.data.prefs.AndroidInstalledAppCatalog): com.meatproxy.autoflow.engine.spi.InstalledAppCatalogPort
}
