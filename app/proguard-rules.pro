# ProGuard / R8 rules for AutoFlow

# --- Kotlinx Serialization ---
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.meatproxy.autoflow.**$$serializer { *; }
-keepclassmembers class com.meatproxy.autoflow.** {
    *** Companion;
}
-keepclasseswithmembers class com.meatproxy.autoflow.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.meatproxy.autoflow.engine.model.** { *; }
-keep class com.meatproxy.autoflow.engine.codec.** { *; }
-keep class com.meatproxy.autoflow.engine.spi.** { *; }

# --- Shizuku Binder IPC & UserService (instantiated via reflection in uid=2000/0 process) ---
-keep class com.meatproxy.autoflow.privilege.IShizukuAutomationService { *; }
-keep class com.meatproxy.autoflow.privilege.IShizukuAutomationService$** { *; }
-keep class com.meatproxy.autoflow.privilege.ShizukuAutomationUserService { *; }
-keep class rikka.shizuku.** { *; }

# --- Manifest-declared Android components (including dynamically toggled ones) ---
-keep class com.meatproxy.autoflow.AutoFlowApplication { *; }
-keep class com.meatproxy.autoflow.MainActivity { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.content.BroadcastReceiver { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.app.Service { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.app.Activity { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.service.quicksettings.TileService { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.service.notification.NotificationListenerService { *; }
-keep class com.meatproxy.autoflow.triggers.** extends android.accessibilityservice.AccessibilityService { *; }
-keep class com.meatproxy.autoflow.actions.TaskerPluginResultReceiver { *; }

# --- Room Database ---
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.meatproxy.autoflow.data.db.** { *; }

# --- Networking, SSH, MQTT & Tink ---
-keep class com.jcraft.jsch.** { *; }
-keep class org.eclipse.paho.client.mqttv3.** { *; }
-keep class io.ktor.** { *; }
-keep class okhttp3.** { *; }
-keep class com.google.crypto.tink.** { *; }

# Optional desktop/JVM-only references inside Ktor CIO, JSch, OkHttp, Paho, and Tink
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn javax.naming.**
-dontwarn java.lang.management.**
-dontwarn com.sun.jna.**
-dontwarn sun.misc.**
-dontwarn org.ietf.jgss.**
-dontwarn com.jcraft.jzlib.**
-dontwarn org.eclipse.paho.client.mqttv3.internal.websocket.**
-dontwarn android.crypto.hpke.**
-dontwarn com.sun.nio.file.SensitivityWatchEventModifier
-dontwarn org.apache.logging.log4j.**
-dontwarn org.newsclub.net.unix.**
