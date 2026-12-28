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
}
