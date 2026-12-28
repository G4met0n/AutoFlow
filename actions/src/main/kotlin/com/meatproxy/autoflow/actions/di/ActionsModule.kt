package com.meatproxy.autoflow.actions.di

import com.meatproxy.autoflow.actions.*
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
    @Binds @IntoSet abstract fun bindVolumeDesc(impl: VolumeActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBrightnessDesc(impl: BrightnessActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindDndDesc(impl: DndActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindRotationDesc(impl: RotationActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindFlashlightDesc(impl: FlashlightActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTtsDesc(impl: TtsActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindMediaDesc(impl: MediaControlActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindFileDesc(impl: FileActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindClipboardDesc(impl: ClipboardActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindSendIntentDesc(impl: SendIntentActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindLaunchAppDesc(impl: LaunchAppActionDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWifiDesc(impl: WifiControlDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindMobileDataDesc(impl: MobileDataControlDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindBtCtrlDesc(impl: BluetoothControlDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindLocModeDesc(impl: LocationModeControlDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindAirplaneDesc(impl: AirplaneModeControlDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindLockDesc(impl: LockScreenDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindForceStopDesc(impl: ForceStopDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindShellDesc(impl: ShellCommandDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindUiClickDesc(impl: UiClickDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindUiGestureDesc(impl: UiGestureDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindUiInputDesc(impl: UiTextInputDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindUiReadDesc(impl: UiReadScreenDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindHttpDesc(impl: HttpRequestDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindMqttPubDesc(impl: MqttPublishDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindSshDesc(impl: SshCommandDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindWolDesc(impl: WakeOnLanDescriptor): BlockDescriptor
    @Binds @IntoSet abstract fun bindTaskerPluginDesc(impl: TaskerSettingActionDescriptor): BlockDescriptor

    @Binds @IntoMap @StringKey(LogActionExecutor.TYPE_ID) abstract fun bindLogExec(impl: LogActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(ShowNotificationActionExecutor.TYPE_ID) abstract fun bindNotifyExec(impl: ShowNotificationActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(VolumeActionExecutor.TYPE_ID) abstract fun bindVolumeExec(impl: VolumeActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(BrightnessActionExecutor.TYPE_ID) abstract fun bindBrightnessExec(impl: BrightnessActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(DndActionExecutor.TYPE_ID) abstract fun bindDndExec(impl: DndActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(RotationActionExecutor.TYPE_ID) abstract fun bindRotationExec(impl: RotationActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(FlashlightActionExecutor.TYPE_ID) abstract fun bindFlashlightExec(impl: FlashlightActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(TtsActionExecutor.TYPE_ID) abstract fun bindTtsExec(impl: TtsActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(MediaControlActionExecutor.TYPE_ID) abstract fun bindMediaExec(impl: MediaControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(FileActionExecutor.TYPE_ID) abstract fun bindFileExec(impl: FileActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(ClipboardActionExecutor.TYPE_ID) abstract fun bindClipboardExec(impl: ClipboardActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(SendIntentActionExecutor.TYPE_ID) abstract fun bindSendIntentExec(impl: SendIntentActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(LaunchAppActionExecutor.TYPE_ID) abstract fun bindLaunchAppExec(impl: LaunchAppActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(WifiControlActionExecutor.TYPE_ID) abstract fun bindWifiExec(impl: WifiControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(MobileDataControlActionExecutor.TYPE_ID) abstract fun bindMobileDataExec(impl: MobileDataControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(BluetoothControlActionExecutor.TYPE_ID) abstract fun bindBtCtrlExec(impl: BluetoothControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(LocationModeControlActionExecutor.TYPE_ID) abstract fun bindLocModeExec(impl: LocationModeControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(AirplaneModeControlActionExecutor.TYPE_ID) abstract fun bindAirplaneExec(impl: AirplaneModeControlActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(LockScreenActionExecutor.TYPE_ID) abstract fun bindLockExec(impl: LockScreenActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(ForceStopAppActionExecutor.TYPE_ID) abstract fun bindForceStopExec(impl: ForceStopAppActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(ShellCommandActionExecutor.TYPE_ID) abstract fun bindShellExec(impl: ShellCommandActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(UiClickActionExecutor.TYPE_ID) abstract fun bindUiClickExec(impl: UiClickActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(UiGestureActionExecutor.TYPE_ID) abstract fun bindUiGestureExec(impl: UiGestureActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(UiTextInputActionExecutor.TYPE_ID) abstract fun bindUiInputExec(impl: UiTextInputActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(UiReadScreenActionExecutor.TYPE_ID) abstract fun bindUiReadExec(impl: UiReadScreenActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(HttpRequestActionExecutor.TYPE_ID) abstract fun bindHttpExec(impl: HttpRequestActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(MqttPublishActionExecutor.TYPE_ID) abstract fun bindMqttPubExec(impl: MqttPublishActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(SshCommandActionExecutor.TYPE_ID) abstract fun bindSshExec(impl: SshCommandActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(WakeOnLanActionExecutor.TYPE_ID) abstract fun bindWolExec(impl: WakeOnLanActionExecutor): ActionExecutor
    @Binds @IntoMap @StringKey(TaskerSettingActionExecutor.TYPE_ID) abstract fun bindTaskerPluginExec(impl: TaskerSettingActionExecutor): ActionExecutor
}
