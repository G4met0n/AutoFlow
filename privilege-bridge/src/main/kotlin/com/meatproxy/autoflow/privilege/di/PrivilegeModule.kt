package com.meatproxy.autoflow.privilege.di

import com.meatproxy.autoflow.engine.spi.PrivilegeProvider
import com.meatproxy.autoflow.privilege.AccessibilityFallbackProvider
import com.meatproxy.autoflow.privilege.AdbWifiPrivilegeProvider
import com.meatproxy.autoflow.privilege.RootPrivilegeProvider
import com.meatproxy.autoflow.privilege.ShizukuPrivilegeProvider
import com.meatproxy.autoflow.privilege.StandardAndroidProvider
import com.meatproxy.autoflow.privilege.UserAssistedIntentFallback
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class PrivilegeModule {
    @Binds @IntoSet abstract fun bindRootProvider(impl: RootPrivilegeProvider): PrivilegeProvider
    @Binds @IntoSet abstract fun bindShizukuProvider(impl: ShizukuPrivilegeProvider): PrivilegeProvider
    @Binds @IntoSet abstract fun bindAdbWifiProvider(impl: AdbWifiPrivilegeProvider): PrivilegeProvider
    @Binds @IntoSet abstract fun bindStandardProvider(impl: StandardAndroidProvider): PrivilegeProvider
    @Binds @IntoSet abstract fun bindAccessibilityFallback(impl: AccessibilityFallbackProvider): PrivilegeProvider
    @Binds @IntoSet abstract fun bindUserAssistedFallback(impl: UserAssistedIntentFallback): PrivilegeProvider
}
