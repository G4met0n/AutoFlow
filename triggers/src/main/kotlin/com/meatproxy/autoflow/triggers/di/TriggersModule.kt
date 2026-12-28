package com.meatproxy.autoflow.triggers.di

import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.ResourcePlanSource
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import com.meatproxy.autoflow.triggers.DynamicTriggerManager
import com.meatproxy.autoflow.triggers.ManualTriggerAdapter
import com.meatproxy.autoflow.triggers.ManualTriggerDescriptor
import com.meatproxy.autoflow.triggers.WakeLockLeaseManagerImpl
import com.meatproxy.autoflow.triggers.work.ContinuationSchedulerImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey

@Module
@InstallIn(SingletonComponent::class)
abstract class TriggersModule {
    @Binds abstract fun bindWakeLockLeaseManager(impl: WakeLockLeaseManagerImpl): WakeLockLeaseManager
    @Binds abstract fun bindContinuationScheduler(impl: ContinuationSchedulerImpl): ContinuationSchedulerPort
    @Binds abstract fun bindResourcePlanSource(impl: DynamicTriggerManager): ResourcePlanSource

    @Binds @IntoSet abstract fun bindManualDesc(impl: ManualTriggerDescriptor): BlockDescriptor

    @Binds @IntoMap @StringKey(ManualTriggerAdapter.TYPE_ID)
    abstract fun bindManualAdapter(impl: ManualTriggerAdapter): TriggerAdapter
}
