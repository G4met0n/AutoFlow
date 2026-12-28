# Contributing to AutoFlow

Thanks for contributing! AutoFlow enforces strict modularity and battery-efficiency guarantees across all 8 Gradle modules.

## Architectural Guardrails

All PRs must pass [`ArchitectureGuardTest`](core-engine/src/test/kotlin/com/meatproxy/autoflow/engine/ArchitectureGuardTest.kt):

1. **Pure-JVM Engine:** `:core-engine/src/main` must contain **zero** `import android.*` statements.
2. **Zero-Polling Policy:** `:triggers/src/main` and `:constraints/src/main` must contain **zero** `while (true)`, `Thread.sleep(`, `java.util.Timer`, or `ScheduledExecutorService` usages. Always use OS callbacks, `BroadcastReceiver`s, `NetworkCallback`s, `AlarmManager`, `GeofencingClient`, or `WorkManager`.
3. **Decoupled UI:** `:ui` must **not** depend on `:triggers`, `:actions`, or `:constraints` at compile time. Communicate through `:core-engine` SPIs and Hilt multibindings.
4. **Dynamic Component Lifecycle:** Any new manifest-declared receiver/activity/service used by a trigger must default to `android:enabled="false"` in `app/src/main/AndroidManifest.xml` and declare `manifestComponentName` on its `BlockDescriptor`.
5. **Accessibility Discipline:** Never set `android:isAccessibilityTool="true"`. Keep `eventTypes = 0` when idle and restore inspection flags inside `try/finally`.

## Adding a Trigger, Action, or Constraint

1. Implement the SPI interface (`TriggerAdapter`, `ActionExecutor`, or `ConstraintEvaluator`) and a matching `BlockDescriptor` in `:triggers`, `:actions`, or `:constraints`.
2. Propagate `containsSecret` whenever interpolating user/variable templates into outputs, logs, or external requests.
3. Bind both classes via Hilt `@Binds @IntoMap @StringKey(...)` and `@Binds @IntoSet` in `TriggersModule`, `ActionsModule`, or `ConstraintsModule`.
4. Add unit tests (Robolectric or pure JVM) covering normal, error, and secret-taint paths.

## Verification Checklist

Run the full test suite and both APK builds before opening a PR:

```bash
./gradlew :core-engine:test :core-data:testDebugUnitTest :privilege-bridge:testDebugUnitTest \
  :triggers:testDebugUnitTest :actions:testDebugUnitTest :constraints:testDebugUnitTest \
  :ui:testDebugUnitTest :app:assemblePlayDebug :app:assembleDirectDebug
```

Also ensure R8 minification stays clean:

```bash
./gradlew :app:assemblePlayRelease :app:assembleDirectRelease
```

## Dependency Pinning Note

Keep AGP `8.13.2` aligned with Hilt `2.58`, `hiltAndroidx` `1.3.0`, and Compose BOM `2026.06.01` unless upgrading the full toolchain together (newer versions require AGP 9.x / `compileSdk 37`).
