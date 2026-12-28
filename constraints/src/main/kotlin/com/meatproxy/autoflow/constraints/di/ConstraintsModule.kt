package com.meatproxy.autoflow.constraints.di

import com.meatproxy.autoflow.constraints.*
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import dagger.multibindings.StringKey

@Module
@InstallIn(SingletonComponent::class)
abstract class ConstraintsModule {
    @Binds @IntoSet abstract fun bindExprDesc(impl: ExpressionConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindVarCompareDesc(impl: VariableCompareConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTimeDesc(impl: TimeWindowConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindDayDesc(impl: DayOfWeekConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBatteryDesc(impl: BatteryConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindScreenDesc(impl: ScreenStateConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindPowerSaveDesc(impl: PowerSaveConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindActiveAppDesc(impl: ActiveAppConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWifiDesc(impl: WifiConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBtDesc(impl: BluetoothConstraintDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindGeofenceDesc(impl: GeofencePresenceConstraintDescriptor): BlockDescriptor

    @Binds @IntoMap @StringKey(ExpressionConstraintEvaluator.TYPE_ID) abstract fun bindExprEval(impl: ExpressionConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(VariableCompareConstraintEvaluator.TYPE_ID) abstract fun bindVarCompareEval(impl: VariableCompareConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(TimeWindowConstraintEvaluator.TYPE_ID) abstract fun bindTimeEval(impl: TimeWindowConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(DayOfWeekConstraintEvaluator.TYPE_ID) abstract fun bindDayEval(impl: DayOfWeekConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(BatteryConstraintEvaluator.TYPE_ID) abstract fun bindBatteryEval(impl: BatteryConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(ScreenStateConstraintEvaluator.TYPE_ID) abstract fun bindScreenEval(impl: ScreenStateConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(PowerSaveConstraintEvaluator.TYPE_ID) abstract fun bindPowerSaveEval(impl: PowerSaveConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(ActiveAppConstraintEvaluator.TYPE_ID) abstract fun bindActiveAppEval(impl: ActiveAppConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(WifiConstraintEvaluator.TYPE_ID) abstract fun bindWifiEval(impl: WifiConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(BluetoothConstraintEvaluator.TYPE_ID) abstract fun bindBtEval(impl: BluetoothConstraintEvaluator): ConstraintEvaluator
    @Binds @IntoMap @StringKey(GeofencePresenceConstraintEvaluator.TYPE_ID) abstract fun bindGeofenceEval(impl: GeofencePresenceConstraintEvaluator): ConstraintEvaluator
}
