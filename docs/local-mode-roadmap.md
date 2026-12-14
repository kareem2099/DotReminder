# DotReminder — 100% Local-Only Mode & Import/Export Roadmap

> **Goal:** Give privacy-conscious, offline-first, and DevOps/power users a **first-class 100% Local-Only Mode** directly from the Login screen — alongside existing Cloud Sync — with **zero cloud uploads**, **encrypted & plain Import/Export**, **hardware-backed Biometric App Lock with local fallback**, **offline AI & location reminders**, and **automated CI durability guardrails**.

---

## Core Product Decision

- **Single App, Two Modes (`LOCAL` & `CLOUD`)** — NOT a separate app.
  - Preserves one Play Store listing, unified ratings/downloads, zero code duplication, and seamless optional upgrade from Local → Cloud later.
  - Entry point at the bottom of `LoginScreen`:
    - Primary button: **`Use Locally (Offline Mode)`**
    - Clear trust statement: *"Everything stays on your device. No account, no cloud upload. Export & import encrypted backups anytime. Open-source on GitHub."* + clickable GitHub repository link (`https://github.com/kareem2099/DotReminder`).
- **Optional Future Extension (Phase 6):** A `foss` Gradle Product Flavor built from the **same repository** (stripping Firebase/AdMob at compile time) for GitHub Releases / F-Droid.

---

## Architecture Overview

```mermaid
flowchart TD
    Entry["Login Screen"] --> Cloud["Cloud Mode (Firebase Auth + Firestore)"]
    Entry --> Local["Local Mode (Zero Upload · On-Device)"]

    Cloud --> Session["WorkspaceSession (Cloud uid | Local workspaceId)"]
    Local --> Session

    Session --> Repo["Unified Repositories (Reminder / Category / Template)"]
    Repo -->|Cloud| FS["Firestore Repositories"]
    Repo -->|Local| Room["Room SQLite (+ Optional SQLCipher)"]

    Session --> Lock["AppLockController + BiometricAuthManager (Keystore)"]
    Lock -->|Cloud Fallback| ReSignIn["Sign in again (Firebase + MFA)"]
    Lock -->|Local Fallback| LocalFallback["Local Passphrase / Device PIN"]

    Session --> Alarms["AlarmManager + ReminderAlarmStore + Snooze Engine"]
    Session --> Geo["GeofenceService + SavedPlacesRepository"]
    Session --> AI["AiChatGateway"]
    AI -->|Cloud| DotSuite["DotSuite Gemini Gateway"]
    AI -->|Local| LocalAI["Offline NLP (Natty + SmartSuggestions) / On-Device LLM / BYO Ollama"]

    Room --> Backup["Import / Export Engine (.dotbackup AES-256-GCM / .json / .ics)"]
```

---

## Strict Zero-Upload Contract (Local Mode Guarantees)

When `WorkspaceSession` is `Local`:
1. `FirebaseAnalytics.setAnalyticsCollectionEnabled(false)` immediately on startup and mode switch.
2. `FirebaseAuth`, `FirebaseFirestore`, `AuthSessionRecorder`, `AuthSessionMonitor`, and `DotSuiteAiTransport` are **never called**.
3. `android:allowBackup="false"` remains enforced so Android Cloud Backup never silently extracts local DB/preferences.
4. Any feature that requires network (e.g., Cloud Gemini AI, Google Map tiles, or upgrading to Cloud Sync) is **explicitly opt-in** with a clear disclosure before touching the network.

---

## Phase-by-Phase Execution Plan

### Phase 1 — Workspace Identity & Local Database Foundation
**Objective:** Decouple all ViewModels and services from `FirebaseAuth.currentUser?.uid` and introduce a rock-solid Room local store.

- [ ] **1.1 Unified Identity Layer**
  - Create `WorkspaceSession` (`SignedOut`, `Local(workspaceId = "local_default")`, `Cloud(uid, emailVerified)`) and `WorkspaceSessionManager` (backed by `UserPreferencesRepository` + `FirebaseAuthServiceInterface`).
  - Update `MainViewModel`, `AppNavGraph`, `RemindMeApp`, `NotificationUtils`, `NotificationReceiver`, `GeofenceBroadcastReceiver`, `UpcomingRemindersWidgetProvider`, and `HomeViewModel` to observe `WorkspaceSession` instead of raw `FirebaseAuth`.
- [ ] **1.2 Login Screen Entry Point**
  - Add **"Use Locally (Offline Mode)"** action at the bottom of `LoginScreenContent`.
  - Add transparent trust copy + clickable GitHub repo link (`https://github.com/kareem2099/DotReminder`).
  - Add confirmation sheet explaining: *"All data stays strictly on this device. Export backups regularly because uninstalling deletes local data."*
- [ ] **1.3 Room SQLite Database (`exportSchema = true`)**
  - Add Room (`room-runtime`, `room-ktx`, `room-compiler` via KSP) + committed `app/schemas/` directory for migration testing.
  - Define entities & DAOs for:
    - `ReminderEntity` / `ReminderDao`
    - `CategoryEntity` / `CategoryDao`
    - `TemplateEntity` / `TemplateDao`
  - Optional encryption at rest: evaluate `SQLCipher` with Android Keystore-wrapped passphrase for maximum at-rest hardening.
- [ ] **1.4 Repository Abstraction (Zero Duplication)**
  - Introduce clean interfaces: `ReminderRepository`, `CategoryRepository`, `TemplateRepository`.
  - Wrap existing `ReminderService`, `CategoryService`, `TemplateService` as `Cloud*Repository` implementations.
  - Implement `Local*Repository` backed by Room DAOs.
  - Provide a `Delegating*Repository` via Hilt that routes cleanly based on active `WorkspaceSession`.

**Exit Criteria:** A user can tap "Use Locally", create/edit/delete/snooze reminders, categories, templates, and saved places completely in Airplane Mode with zero Firebase/network calls.

---

### Phase 2 — Ironclad Import & Export Engine (Core Foundation)
**Objective:** Make local data portable, verifiable, encrypted by default, and impossible to corrupt.

- [ ] **2.1 Versioned Backup Schema (`schemaVersion = 1`)**
  - Include: `schemaVersion`, `appVersion`, `exportedAt`, `checksumSha256`, and payload (`reminders`, `categories`, `templates`, `savedPlaces`, `preferences`, plus active snooze metadata).
- [ ] **2.2 Cryptographic Container (`.dotbackup` — Recommended Default)**
  - User enters a backup passphrase (with strength meter & confirmation).
  - Key derivation: **PBKDF2-HMAC-SHA256** (210,000+ iterations) or **Argon2id** with random 16-byte salt.
  - Encryption: **AES-256-GCM** with random 12-byte IV and authenticated integrity tag (any tampered byte fails verification before touching the database).
- [ ] **2.3 Additional Interoperable Formats**
  - **Plain JSON (`.json`)**: Human-readable, diffable, DevOps-friendly (with explicit warning that it is unencrypted).
  - **iCalendar (`.ics`)**: Standard RFC 5545 export/import for interoperability with Google Calendar, Apple Calendar, Nextcloud, and Thunderbird.
- [ ] **2.4 Storage Access Framework (SAF) — Zero Dangerous Permissions**
  - Export via `ActivityResultContracts.CreateDocument`.
  - Import via `ActivityResultContracts.OpenDocument`.
  - Optional **Scheduled Auto-Backup**: `OpenDocumentTree` + `WorkManager` periodic rolling encrypted backups into a user-chosen folder (works seamlessly with Syncthing / Nextcloud / SD card).
- [ ] **2.5 Safe Atomic Import Pipeline**
  1. Enforce file size cap (e.g., 10 MB) to prevent OOM/DoS.
  2. Decrypt & verify GCM tag / SHA-256 checksum & schema version before touching Room.
  3. Display **Dry-Run Preview Dialog**: exact counts (`X reminders, Y categories, Z templates, W places`).
  4. Let user choose **Merge (skip/update duplicates)** vs **Replace All**.
  5. Execute inside a **single Room `@Transaction`** (all-or-nothing atomicity).
  6. Immediately reconcile `NotificationUtils.reconcileNotifications`, `GeofenceService.reconcile`, and `UpcomingRemindersWidgetProvider.refreshAll`.
- [ ] **2.6 Local Backup Health Nudge**
  - Track `lastBackupTimestamp` in DataStore.
  - Display a subtle reminder banner in Settings when > 30 days since last export (or never exported).

**Exit Criteria:** Export → uninstall/clear data → reinstall → import restores 100% of reminders, recurring schedules, location triggers, categories, templates, saved places, and settings losslessly.

---

### Phase 3 — Local Biometric App Lock & Fallback Recovery
**Objective:** Keep the hardware-backed `AppLockController` + `BiometricAuthManager` ironclad while eliminating permanent lockout risk when no cloud server exists.

- [ ] **3.1 Local Unlock Fallback (Prevent Permanent Lockout)**
  - In Cloud Mode, `BIOMETRIC_CHANGED` / sensor failure falls back to **"Sign in again"** (Firebase credentials + MFA).
  - In Local Mode, provide **two safe fallback options**:
    1. **Local Master PIN / Passphrase** (required before enabling App Lock in Local Mode): hashed with salted PBKDF2-HMAC-SHA256 in DataStore; verifying it unlocks the session and regenerates the Keystore biometric key (`resetBiometricKey()`).
    2. **OS Device Credential Fallback** (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`) when biometric hardware is temporarily unavailable.
- [ ] **3.2 Unified Privacy Protection**
  - `AppLockGate`, `SecureWindowEffect` (`FLAG_SECURE`), widget lock redaction, and notification lock redaction all work identically for `local_default`.
- [ ] **3.3 Account Security Screen Adaptation**
  - In Local Mode, hide Cloud-only rows (Change Password, Verify Email, Two-Step Verification, Active Sessions, Cloud Account Deletion).
  - Show Local-specific controls: **Biometric App Lock + Local PIN**, **Encrypted Backup & Restore**, **Wipe Local Data**, and **Upgrade to Cloud Account**.

**Exit Criteria:** Adding/removing a device fingerprint triggers `BIOMETRIC_CHANGED` in Local Mode and recovers cleanly via Local PIN/Passphrase without losing local reminders.

---

### Phase 4 — Offline AI Assistant (3-Tier Local Architecture)
**Objective:** Deliver a fast, helpful reminder assistant in Local Mode with zero mandatory cloud calls.

- [ ] **4.1 Tier 1 — Built-in Offline Smart Assistant (Default, 0 MB extra, 100% Offline)**
  - Extract `AiChatGateway` interface with `CloudGeminiAiGateway` and `LocalOfflineAiGateway`.
  - Upgrade existing `NLPUtils` (`Natty`) + `SmartSuggestionEngine` into a smart bilingual (Arabic + English) parser supporting:
    - Natural relative dates (`بكرة الساعة 9 الصبح`, `بعد ساعتين`, `in 30 minutes`, `every Friday at 8pm`).
    - Automatic category inference + priority/recurrence extraction + instant draft preview card.
- [ ] **4.2 Tier 2 — True On-Device LLM (Optional Opt-In)**
  - **Android AICore / Gemini Nano** (ML Kit GenAI) on supported devices (zero APK bloat, NPU-accelerated, 100% offline).
  - **MediaPipe LLM Inference (Gemma 3 1B / Qwen2.5 1.5B int4)** as an on-demand downloadable model pack stored in `filesDir/models/` with SHA-256 verification and one-tap delete.
- [ ] **4.3 Tier 3 — Power User / DevOps Local Server (Optional Opt-In)**
  - Cleanly expose the existing `CustomLLMService` behind an advanced **Developer / Local LLM** toggle in Local Mode so users can point DotReminder to their own LAN/Tailscale **Ollama** or **LM Studio** server (disabled by default; warns clearly before sending prompts to the configured URL).

**Exit Criteria:** Local Mode AI creates accurate reminders completely offline in Airplane Mode, and never attempts to contact `dotsuite.dev`.

---

### Phase 5 — Strict Local Location & Geofencing
**Objective:** Make location reminders 100% functional without any cloud account and maximally private offline.

- [ ] **5.1 Workspace-Aware Geofencing**
  - Update `GeofenceBroadcastReceiver` and `GeofenceService` to use `WorkspaceSession.workspaceId` (`"local_default"` in Local Mode).
  - Verify geofence alerts + location-only Snooze work identically in Local Mode.
- [ ] **5.2 Offline Location Entry & Fallback**
  - Add **"Use Current GPS Location"** (via native `LocationManager` / Fused Location) and **"Manual Coordinates / Saved Places"** so users never have to load Google Maps tiles if they prefer strict offline operation.
  - Keep Google Maps picker as an optional visual convenience with clear privacy notice (or swap to **MapLibre / OpenStreetMap** in a future `foss` flavor).

**Exit Criteria:** A Local Mode user can save a place via GPS, attach a location-only reminder, receive the geofence alert, and snooze it with zero Firebase/cloud dependency.

---

### Phase 6 — Mode Migration, DevOps CI/CD & Optional FOSS Flavor
**Objective:** Guarantee zero data loss across updates and provide verifiable DevOps-grade release hygiene.

- [ ] **6.1 Seamless Mode Migration**
  - **Local → Cloud Upgrade:** Sign in / create Cloud account → offer to migrate all local Room reminders/categories/templates/saved places into Firestore (with deduplication & rollback safety).
  - **Cloud → Local Detach:** Export current Cloud data into local Room DB → sign out cleanly into Local Mode.
- [ ] **6.2 GitHub Actions CI/CD Durability Suite**
  - **Unit & Integration Tests:** `./gradlew testDebugUnitTest lintRelease` on every push/PR.
  - **Room Schema Migration Matrix:** Automated tests verifying every schema upgrade (`v1 → v2 → ...`) against committed `app/schemas/*.json`.
  - **Backup Compatibility Regression Tests:** Golden fixture files (`backup_v1.dotbackup`, `backup_v1.json`, `backup_v1.ics`) tested on every build to guarantee old backups ALWAYS import cleanly in newer versions.
  - **Zero-Network-Leak Verification Test:** Instrumented/unit guard asserting zero Firebase/DotSuite calls when `WorkspaceSession.Local` is active.
  - **Firestore Rules Emulator Suite:** Run `tools/test_auth_session_rules.py` automatically in CI on every change to `firestore.rules`.
  - **Reproducible Release Artifacts:** Publish signed GitHub Releases with `SHA256SUMS.txt` so users can verify APK authenticity.
- [ ] **6.3 Optional `foss` Gradle Product Flavor**
  - `standard` flavor (Google Play): Cloud + Local modes, Play Billing, Firebase.
  - `foss` flavor (GitHub Releases / F-Droid): Local-only build with zero proprietary Firebase/AdMob SDKs compiled in.

---

## Pre-Implementation Checklist (Already Completed Foundation)
- [x] Hardened Auth Cycle & Lifecycle (Hardware Keystore `CryptoObject`, per-UID Biometric Lock, `allowBackup="false"`, Google SHA-256 nonce, modern Facebook Activity Result API, active token revocation + remote session logout, Email Verification gate, tightened `firestore.rules`).
- [x] Hardened Snoozing System (separated `snoozedUntil` from recurring `triggerAt`, 24h missed-snooze catch-up, location-only snooze support, exact button-duration matching, quiet cancelable snooze status notification, App Lock notification redaction, live Widget & Home Screen snooze indicators).
