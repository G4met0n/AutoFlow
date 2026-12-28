package com.meatproxy.autoflow.triggers.di

import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ContinuationSchedulerPort
import com.meatproxy.autoflow.engine.spi.NotificationListenerControllerPort
import com.meatproxy.autoflow.engine.spi.ResourcePlanSource
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.engine.spi.WakeLockLeaseManager
import com.meatproxy.autoflow.triggers.DynamicTriggerManager
import com.meatproxy.autoflow.triggers.ManualTriggerAdapter
import com.meatproxy.autoflow.triggers.ManualTriggerDescriptor
import com.meatproxy.autoflow.triggers.WakeLockLeaseManagerImpl
import com.meatproxy.autoflow.triggers.connectivity.*
import com.meatproxy.autoflow.triggers.device.*
import com.meatproxy.autoflow.triggers.input.*
import com.meatproxy.autoflow.triggers.location.*
import com.meatproxy.autoflow.triggers.schedule.*
import com.meatproxy.autoflow.triggers.sensor.*
import com.meatproxy.autoflow.triggers.system.*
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
    @Binds abstract fun bindAccessibilityController(impl: AccessibilityControllerImpl): AccessibilityControllerPort
    @Binds abstract fun bindUiAutomationPort(impl: AccessibilityControllerImpl): UiAutomationPort
    @Binds abstract fun bindNotificationListenerController(impl: NotificationListenerControllerImpl): NotificationListenerControllerPort

    // Descriptors
    @Binds @IntoSet abstract fun bindManualDesc(impl: ManualTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBootDesc(impl: BootTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindScreenDesc(impl: ScreenStateTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBatteryDesc(impl: BatteryTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindHeadsetDesc(impl: HeadsetTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindCalendarDesc(impl: CalendarTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindIntentDesc(impl: IntentReceivedTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWifiDesc(impl: WifiTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindCellDesc(impl: CellNetworkTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBtDesc(impl: BluetoothTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindAirplaneDesc(impl: AirplaneModeTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindNfcDesc(impl: NfcTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindGeofenceDesc(impl: GeofenceTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindLowPowerLocDesc(impl: LowPowerLocationTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindShakeDesc(impl: ShakeTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindFlipDesc(impl: FlipTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindProximityDesc(impl: ProximityTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindLightDesc(impl: LightTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindStepsDesc(impl: StepCounterTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTimeDesc(impl: TimeTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindIntervalDesc(impl: IntervalTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindCronDesc(impl: CronTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindSunDesc(impl: SunTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindNotifRecvDesc(impl: NotificationReceivedDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindNotifDismDesc(impl: NotificationDismissedDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindAppLaunchDesc(impl: AppLaunchTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindHwKeyDesc(impl: HardwareKeyTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindUiClickDesc(impl: UiClickTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindScreenContentDesc(impl: ScreenContentTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindQsTileDesc(impl: QsTileTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWidgetDesc(impl: WidgetTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindShortcutDesc(impl: ShortcutTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindFabDesc(impl: FloatingButtonTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWebhookDesc(impl: com.meatproxy.autoflow.triggers.network.WebhookTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindMqttDesc(impl: com.meatproxy.autoflow.triggers.network.MqttTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTaskerCondDesc(impl: com.meatproxy.autoflow.triggers.plugin.TaskerConditionTriggerDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTaskerEventDesc(impl: com.meatproxy.autoflow.triggers.plugin.TaskerEventTriggerDescriptor): BlockDescriptor
    @Binds abstract fun bindWebhookServerPort(impl: com.meatproxy.autoflow.triggers.network.LocalWebhookServerManager): com.meatproxy.autoflow.engine.spi.WebhookServerPort

    // Adapters
    @Binds @IntoMap @StringKey(ManualTriggerAdapter.TYPE_ID) abstract fun bindManualAdapter(impl: ManualTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(BootTriggerAdapter.TYPE_ID) abstract fun bindBootAdapter(impl: BootTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScreenStateTriggerAdapter.TYPE_ID) abstract fun bindScreenAdapter(impl: ScreenStateTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(BatteryTriggerAdapter.TYPE_ID) abstract fun bindBatteryAdapter(impl: BatteryTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(HeadsetTriggerAdapter.TYPE_ID) abstract fun bindHeadsetAdapter(impl: HeadsetTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(CalendarTriggerAdapter.TYPE_ID) abstract fun bindCalendarAdapter(impl: CalendarTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(IntentReceivedTriggerAdapter.TYPE_ID) abstract fun bindIntentAdapter(impl: IntentReceivedTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(WifiTriggerAdapter.TYPE_ID) abstract fun bindWifiAdapter(impl: WifiTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(CellNetworkTriggerAdapter.TYPE_ID) abstract fun bindCellAdapter(impl: CellNetworkTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(BluetoothTriggerAdapter.TYPE_ID) abstract fun bindBtAdapter(impl: BluetoothTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(AirplaneModeTriggerAdapter.TYPE_ID) abstract fun bindAirplaneAdapter(impl: AirplaneModeTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(NfcTriggerAdapter.TYPE_ID) abstract fun bindNfcAdapter(impl: NfcTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(GeofenceTriggerAdapter.TYPE_ID) abstract fun bindGeofenceAdapter(impl: GeofenceTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ShakeTriggerAdapter.TYPE_ID) abstract fun bindShakeAdapter(impl: ShakeTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(FlipTriggerAdapter.TYPE_ID) abstract fun bindFlipAdapter(impl: FlipTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ProximityTriggerAdapter.TYPE_ID) abstract fun bindProximityAdapter(impl: ProximityTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(LightTriggerAdapter.TYPE_ID) abstract fun bindLightAdapter(impl: LightTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(StepCounterTriggerAdapter.TYPE_ID) abstract fun bindStepsAdapter(impl: StepCounterTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScheduleAlarmCoordinator.TYPE_TIME) abstract fun bindTimeAdapter(impl: TimeTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScheduleAlarmCoordinator.TYPE_INTERVAL) abstract fun bindIntervalAdapter(impl: IntervalTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScheduleAlarmCoordinator.TYPE_CRON) abstract fun bindCronAdapter(impl: CronTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScheduleAlarmCoordinator.TYPE_SUN) abstract fun bindSunAdapter(impl: SunTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(NotificationReceivedTriggerAdapter.TYPE_ID) abstract fun bindNotifRecvAdapter(impl: NotificationReceivedTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(NotificationDismissedTriggerAdapter.TYPE_ID) abstract fun bindNotifDismAdapter(impl: NotificationDismissedTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(AppLaunchTriggerAdapter.TYPE_ID) abstract fun bindAppLaunchAdapter(impl: AppLaunchTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(HardwareKeyTriggerAdapter.TYPE_ID) abstract fun bindHwKeyAdapter(impl: HardwareKeyTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(UiClickTriggerAdapter.TYPE_ID) abstract fun bindUiClickAdapter(impl: UiClickTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ScreenContentTriggerAdapter.TYPE_ID) abstract fun bindScreenContentAdapter(impl: ScreenContentTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(QsTileTriggerAdapter.TYPE_ID) abstract fun bindQsTileAdapter(impl: QsTileTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(WidgetTriggerAdapter.TYPE_ID) abstract fun bindWidgetAdapter(impl: WidgetTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(ShortcutTriggerAdapter.TYPE_ID) abstract fun bindShortcutAdapter(impl: ShortcutTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(FloatingButtonTriggerAdapter.TYPE_ID) abstract fun bindFabAdapter(impl: FloatingButtonTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(com.meatproxy.autoflow.triggers.network.WebhookTriggerAdapter.TYPE_ID) abstract fun bindWebhookAdapter(impl: com.meatproxy.autoflow.triggers.network.WebhookTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(com.meatproxy.autoflow.triggers.network.MqttTriggerAdapter.TYPE_ID) abstract fun bindMqttAdapter(impl: com.meatproxy.autoflow.triggers.network.MqttTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(com.meatproxy.autoflow.triggers.plugin.TaskerConditionTriggerAdapter.TYPE_ID) abstract fun bindTaskerCondAdapter(impl: com.meatproxy.autoflow.triggers.plugin.TaskerConditionTriggerAdapter): TriggerAdapter
    @Binds @IntoMap @StringKey(com.meatproxy.autoflow.triggers.plugin.TaskerEventTriggerAdapter.TYPE_ID) abstract fun bindTaskerEventAdapter(impl: com.meatproxy.autoflow.triggers.plugin.TaskerEventTriggerAdapter): TriggerAdapter
}
