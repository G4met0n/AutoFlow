package com.meatproxy.autoflow.privilege.di

import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.privilege.StandardAndroidProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class PrivilegeModule {
    @Binds
    @IntoSet
    abstract fun bindStandardProvider(impl: StandardAndroidProvider): PrivilegeProvider
}
