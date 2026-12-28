# Security Policy

## Reporting a Vulnerability

Please do **not** open public GitHub issues for security vulnerabilities. Report issues privately via GitHub Security Advisories on this repository with:

- A clear description of the vulnerability and impact.
- Steps or a minimal automation JSON fixture to reproduce the issue.
- Affected AutoFlow version, flavor (`play` / `direct`), and Android API level.

## Security Architecture & Threat Model

AutoFlow handles privileged device actions, local networking, shell commands, and user-imported automations. The following defenses are enforced by design:

- **No Backups & Encrypted Secrets:** `android:allowBackup="false"` is set on the application. Secret variables are stored in `TinkSecretsVault` (AES-256-GCM backed by Android Keystore), stripped on JSON export, and taint-tracked across expressions, templates, HTTP headers, MQTT credentials, SSH credentials, and Tasker plugin variables.
- **Safe Import Auditing:** Imported automation JSON passes through `TemplateRiskAnalyzer` and forces all imported rules to `enabled = false` until reviewed and enabled by the user.
- **Command Injection Mitigation:** Privileged system actions in `PrivilegedCommandTranslator` compile to parameterized `argv` arrays for Shizuku/ADB and POSIX-single-quoted tokens for persistent `su` sessions. Only explicit user-authored `action.shell` scripts invoke `sh -c`.
- **On-Demand Network Surface:** The local Ktor CIO webhook server stays stopped unless an enabled `trigger.webhook` rule exists, and enforces optional Bearer token authentication.
- **Bounded IPC & Parcel Decoding:** `PluginBundleCodec` enforces a 512 KB cap on Locale/Tasker plugin bundles and recycles every `Parcel` inside `finally`.
- **Minimal Accessibility Footprint:** The `AccessibilityService` never sets `android:isAccessibilityTool="true"`, keeps `eventTypes = 0` when idle, and elevates inspection flags only inside `try/finally` blocks.

## Scope Reminder

AutoFlow intentionally exposes powerful automation capabilities (root/Shizuku shell, HTTP/SSH, UI automation). Users are responsible for reviewing automations they import or enable.
