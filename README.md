# AutoFlow

[![Android CI](https://github.com/G4met0n/AutoFlow/actions/workflows/ci.yml/badge.svg)](https://github.com/G4met0n/AutoFlow/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
![Android API 29+](https://img.shields.io/badge/API-29%2B-3DDC84.svg)

**Zero-polling native Android automation combining Tasker-grade programmability with MacroDroid-simple UX.**

AutoFlow (`com.meatproxy.autoflow`) is a modern, modular Android automation engine built with Kotlin, Jetpack Compose (Material 3), Room (WAL), Hilt, and Coroutines/Flow. It targets Android 10–16 (`minSdk 29`, `compileSdk 36`, `targetSdk 36`) with Android 17 `ACCESS_LOCAL_NETWORK` readiness.

---

## Key Features

- **Zero-Polling Architecture:** Strictly event-driven — no background polling loops, no `Thread.sleep`, no `Timer`, no `ScheduledExecutorService`. Enforced automatically by [`ArchitectureGuardTest`](core-engine/src/test/kotlin/com/meatproxy/autoflow/engine/ArchitectureGuardTest.kt).
- **Dynamic OS Component Lifecycle:** [`ResourceGraphPlanner`](core-engine/src/main/kotlin/com/meatproxy/autoflow/engine/runtime/ResourceGraphPlanner.kt) and [`DynamicTriggerManager`](triggers/src/main/kotlin/com/meatproxy/autoflow/triggers/DynamicTriggerManager.kt) dynamically enable/disable manifest receivers, narrow `AccessibilityService` event masks (`eventTypes = 0` when idle), bind/unbind `NotificationListenerService` on API 30+, and run the single adaptive Foreground Service (`specialUse|connectedDevice`) *only* when active rules require it.
- **Dual Automation Model:**
  - **Event Macros:** Trigger → Nested Constraint Tree (`AND`/`OR`/`NOT`, cost-sorted short-circuiting) → Action AST.
  - **State Profiles:** Continuous OS-event state tracking with automatic **Entry Tasks**, **Exit Tasks**, and priority-ordered setting restoration stack.
- **Unified `{{ expr }}` Expression & Template Syntax:**
  - Scoped variables (`local.`, `profile.`, `global.`, `sys.`, `trigger.`) with bare fallback `local → profile → global → null`.
  - 0-indexed and negative array indexing (`arr[0]`, `arr[-1]`), Pratt parser with full operator precedence, 40+ pure built-ins (math, string, regex, JSONPath, date/time, Base64/URL encoding).
  - Secret taint propagation prevents Tink-vaulted credentials from leaking into logs or summaries.
- **Full Control-Flow AST:** Iterative heap-stack interpreter supporting `If / Else If / Else`, `ForEach`, `While`, `Try / Catch` (`Continue on Error`), subroutines with parameters, and checkpointed `Wait` / `WaitUntil` via `WorkManager`.
- **6-Tier Privilege Bridge (`:privilege-bridge`):** Capability-negotiating `PrivilegeRouter` spanning `ROOT` (persistent `su` shell with UUID sentinel framing) → `SHIZUKU` (AIDL `UserService`) → `ADB_WIFI` (`NsdManager`) → `STANDARD_ANDROID` → `ACCESSIBILITY_FALLBACK` → `USER_ASSISTED_INTENT`.
- **UI Automation (AutoInput Equivalent):** Click/long-click by text, view ID, content description, or coordinates; swipe gestures; text input; screen hierarchy dumps; and a floating `UiElementPickerOverlay`.
- **Networking, IoT & Plugins:**
  - Full OkHttp REST client with JSONPath extraction, on-demand Ktor CIO local HTTP webhook server (Bearer auth), MQTT pub/sub (shared socket + `+`/`#` wildcards), SSH (JSch), and Wake-on-LAN.
  - Legacy **Locale / Tasker Plugin API** compatibility: discovery, safe Parcel bundle codec (`MAX_BUNDLE_BYTES = 512 KB`), sync & async `RESULT_CODE_PENDING` actions, dynamically enabled `REQUEST_QUERY` condition/event triggers, and `%var` + `{{ expr }}` replacement.
- **Debugger, Logs & Battery Profiler:** Real-time execution step waterfall, live variable inspector, interactive step-by-step debugger with breakpoints and mock payloads, JSON import/export with risk audit, and per-macro WakeLock/CPU/wakeup leaderboards.

---

## Architecture

```mermaid
flowchart TD
    app[":app (Shell, Manifest, Flavors)"]
    ui[":ui (Compose Material 3)"]
    triggers[":triggers (Adapters, FGS, WorkManager)"]
    actions[":actions (Executors, UI, IoT, Plugins)"]
    constraints[":constraints (Zero-Polling Evaluators)"]
    priv[":privilege-bridge (Shizuku / Root / ADB / Fallbacks)"]
    data[":core-data (Room WAL, Tink Vault, Plugin Codec)"]
    engine[":core-engine (Pure Kotlin/JVM Engine & SPIs)"]

    app --> ui
    app --> triggers
    app --> actions
    app --> constraints
    app --> priv
    app --> data
    app --> engine

    ui --> engine
    ui --> priv
    triggers --> engine
    triggers --> data
    triggers --> priv
    actions --> engine
    actions --> data
    actions --> priv
    constraints --> engine
    constraints --> data
    priv --> engine
    data --> engine
```

- `:core-engine` has **zero** `import android.*` dependencies.
- `:ui` is completely decoupled from `:triggers`, `:actions`, and `:constraints` via `:core-engine` SPIs and Hilt multibindings.

---

## Download

Pre-built **R8-minified alpha APKs** are published on [GitHub Releases](https://github.com/G4met0n/AutoFlow/releases):

| Flavor | Package ID | Notes |
| --- | --- | --- |
| `play` | `com.meatproxy.autoflow` | Play-policy-aligned flavor (`IS_DIRECT_FLAVOR = false`) |
| `direct` | `com.meatproxy.autoflow.direct` | Direct sideload flavor (`IS_DIRECT_FLAVOR = true`) |

> **Note:** Alpha pre-releases are signed with a debug keystore for testing. Do not install alpha builds over future production-signed releases without uninstalling first. Verify downloads with the attached `SHA256SUMS.txt`.

---

## Build from Source

Prerequisites: **JDK 21**, **Android SDK 36** (`platforms;android-36`, `build-tools;35.0.0`).

```bash
# Run all unit tests (including ArchitectureGuardTest)
./gradlew :core-engine:test :core-data:testDebugUnitTest :privilege-bridge:testDebugUnitTest \
  :triggers:testDebugUnitTest :actions:testDebugUnitTest :constraints:testDebugUnitTest :ui:testDebugUnitTest

# Build debug APKs
./gradlew :app:assemblePlayDebug :app:assembleDirectDebug

# Build R8-minified release APKs (unsigned unless env vars or debug-sign opt-in are provided)
./gradlew :app:assemblePlayRelease :app:assembleDirectRelease
```

### Release Signing

Provide these environment variables to sign release builds with your keystore:

- `AUTOFLOW_KEYSTORE_PATH`
- `AUTOFLOW_KEYSTORE_PASSWORD`
- `AUTOFLOW_KEY_ALIAS`
- `AUTOFLOW_KEY_PASSWORD`

For local testing only, pass `-Pautoflow.debugSignRelease=true` to sign release builds with the debug keystore.

---

## Permissions, Accessibility & Privacy

- **100% Local & Private:** AutoFlow includes no analytics, ads, cloud sync, or telemetry uploads. All rules, logs, and variables stay on device (`android:allowBackup="false"`).
- **Encrypted Secrets:** Sensitive variables are encrypted at rest with **Google Tink AES-256-GCM** backed by the Android Keystore, redacted on JSON export, and taint-tracked at runtime.
- **Accessibility Disclosure:** AutoFlow does **not** declare `android:isAccessibilityTool="true"`. The AccessibilityService is strictly optional and used only for user-configured app launch triggers, hardware key triggers, UI actions, and element capture. Event masks remain `0` when idle.
- **Foreground Service Disclosure:** Uses `specialUse|connectedDevice` (never `dataSync`) strictly while enabled triggers legally require it.

---

## Contributing & Security

- See [CONTRIBUTING.md](CONTRIBUTING.md) for architectural guardrails and how to add triggers, actions, or constraints.
- See [SECURITY.md](SECURITY.md) for vulnerability reporting and our threat model.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
