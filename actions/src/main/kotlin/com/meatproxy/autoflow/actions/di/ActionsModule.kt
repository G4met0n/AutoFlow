package com.meatproxy.autoflow.actions.di

import com.meatproxy.autoflow.actions.LogActionDescriptor
import com.meatproxy.autoflow.actions.LogActionExecutor
import com.meatproxy.autoflow.actions.ShowNotificationActionDescriptor
import com.meatproxy.autoflow.actions.ShowNotificationActionExecutor
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey

@Module
@InstallIn(SingletonComponent::class)
abstract class ActionsModule {
    @Binds @IntoSet abstract fun bindLogDesc(impl: LogActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindNotifyDesc(impl: ShowNotificationActionDescriptor): BlockDescriptor

    @Binds @IntoMap @StringKey(LogActionExecutor.TYPE_ID)
    abstract fun bindLogExec(impl: LogActionExecutor): ActionExecutor

    @Binds @IntoMap @StringKey(ShowNotificationActionExecutor.TYPE_ID)
    abstract fun bindNotifyExec(impl: ShowNotificationActionExecutor): ActionExecutor
}
