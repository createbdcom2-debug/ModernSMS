# Repository Agent Instructions

## Purpose

This repository contains **ModernSMS (NOTEPAD)**, a native Android SMS-to-Telegram
forwarder. The app receives SMS broadcasts, stores messages that cannot yet be
delivered, and uses Telegram Bot API HTTP requests to forward the oldest pending
messages.

When modifying this repository, preserve the app's core data flow:

```text
Android SMS_RECEIVED broadcast
  -> SmsReceiver
  -> PendingMessageOutbox
  -> immediate Telegram API attempt
  -> TelegramDeliveryWorker fallback/retry
  -> Telegram Bot API
```

Do not remove or bypass this flow unless the change explicitly and knowingly
replaces the delivery architecture.

## Repository Summary

- Language: Kotlin
- UI: native Android XML layouts with View Binding
- Minimum SDK: 21 (Android 5.0)
- Target SDK: 36
- Build system: Gradle Kotlin DSL
- Package: `com.tigerworkshop.sms2telegram`
- App label: `NOTEPAD`
- Distribution: debug/release APK or Android Studio
- CI: GitHub Actions
- Network library: OkHttp
- Background delivery: AndroidX WorkManager
- Local state: `SharedPreferences` plus JSON queues

Primary source directories:

- `app/src/main/java/com/tigerworkshop/sms2telegram/`
- `app/src/main/res/`
- `app/src/test/java/`
- `app/src/androidTest/java/`
- `.github/workflows/`

## Module and Package Layout

Use the existing package structure instead of introducing unrelated architecture:

- `sms/`
  - `SmsReceiver`: handles `SMS_RECEIVED` broadcasts.
  - `BootReceiver`: reschedules pending work after boot or app replacement.
- `data/`
  - `PendingMessageOutbox`: persistent SMS delivery queue and duplicate state.
  - `TelegramDeliveryWorker`: WorkManager network delivery loop.
  - `TelegramForwarder`: Telegram HTTP API requests and retry classification.
  - `SettingsRepository`: Telegram settings and forwarding preferences.
  - `TelegramDestinationDelivery`: per-destination send, success tracking, and
    retry/pause classification.
  - `PinLockRepository`: PIN storage, verification, lockout, and Android Keystore
    migration support.
  - `DeviceInfo`: manufacturer/model, Android, app version, and battery details.
  - `SmsMessageIdentity`: duplicate delivery key generation.
  - `StatusUpdateBus`: UI status update notifications.
- `ui/`
  - `HomeActivity`: PIN lock and primary app UI.
  - `MainActivity`: Telegram setup and forwarding controls.

Add new classes to the most appropriate existing package. Do not mix UI,
Android broadcast, persistent storage, and Telegram API responsibilities without
a strong architectural reason.

## Runtime Behavior

### SMS delivery

1. `SmsReceiver` verifies that the broadcast action is `SMS_RECEIVED`.
2. It checks forwarding and Telegram configuration.
3. It reconstructs multipart SMS text.
4. It builds a formatted message containing sender, SIM slot, receive time,
   optional carrier name, optional device information, and message body.
5. It writes the message to `PendingMessageOutbox`.
6. It asynchronously attempts immediate Telegram delivery using `goAsync()`.
7. Before the immediate network attempt, it schedules unique WorkManager work
   as a durable fallback in case the process is stopped or immediate delivery
   fails.

The immediate request is bounded by a six-second call timeout. The outbox
message is removed only after Telegram returns a successful response. WorkManager
and immediate sends use a shared coroutine mutex to avoid concurrent processing
within the app process.

### Offline delivery

Every received SMS must be persisted to the outbox before attempting delivery,
including when forwarding is disabled or Telegram configuration is absent.
Only remove a pending message after a successful Telegram HTTP response.
Forwarding disabled or missing configuration pauses delivery without dropping
messages; enabling forwarding or saving a valid configuration must schedule the
pending queue.

Telegram retry status handling is defined in `TelegramForwarder.shouldRetry()`.
Any worker, retry, or API change must preserve the distinction between:

- transient retryable failures (network exceptions, HTTP 408, 429, and 5xx);
- permanent API failures (keep queued and pause until retry/configuration
  correction);
- disabled forwarding;
- missing Telegram configuration.

All unsuccessful Telegram HTTP responses and request/network exceptions must
remain queued. Retry transient failures with WorkManager backoff; pause
permanent 4xx failures without removing the message. Do not use silent success
for a failed delivery. Telegram does not offer sendMessage idempotency, so a
timeout after Telegram accepts a request can produce a duplicate on retry.

Telegram settings may contain comma-separated bot tokens and chat IDs. Pair by
position, reject empty/mismatched lists, and preserve the raw pair lists when
editing. The setup chat lookup uses the first token/chat pair. Persist delivery
success per destination as `index:chatId`; remove a queued SMS only after every
currently configured destination confirms delivery. A permanent error for one
destination must not prevent attempts to other destinations or later messages.

### Duplicate protection

`SmsMessageIdentity` derives a delivery key from:

- SMS timestamp;
- sender;
- complete message body.

The outbox stores that key and also a bounded set of delivered keys. Preserve
this behavior when replacing the queue format. Delivered keys must not remove
the possibility of legitimate distinct SMS messages with identical payloads.

## Android Permissions

Declared permissions:

- `android.permission.RECEIVE_SMS`
- `android.permission.READ_PHONE_STATE`
- `android.permission.INTERNET`
- `android.permission.RECEIVE_BOOT_COMPLETED`

Runtime permission handling is currently split:

- `RECEIVE_SMS` is necessary for incoming SMS forwarding.
- `READ_PHONE_STATE` is optional and is used to display or forward SIM carrier
  information.
- `INTERNET` is normal and does not require a runtime prompt.
- `RECEIVE_BOOT_COMPLETED` is normal and does not require a runtime prompt.

Do not add `READ_SMS`, notification, storage, contacts, location, microphone,
camera, or other permissions without an explicit requirement and privacy
review.

The app can forward only SMS received after the app/receiver has become active.
It does not currently import historical SMS. It does not handle MMS or RCS.

## Configuration and Sensitive Data

`AppDefaults.kt` currently contains:

- a preconfigured app PIN;
- three preconfigured Telegram bots paired with the same recipient chat ID;
- comma-separated Telegram bot and chat-ID values.

Treat these values as sensitive deployment data. Do not copy, log, duplicate,
or expose them in test output, screenshots, documentation, issue comments, or
commit messages.

Bot tokens must be revoked after accidental publication. Never add replacement
tokens to source or Gradle files. For a real deployment, use a secret-free
configuration flow or a secure Android secret-storage solution.

The app currently stores configuration in `SharedPreferences` and PIN state in
the PIN repository. Any encrypted credential migration must preserve backward
compatibility and have a migration/reset plan. Do not silently drop existing
configuration.

## Security and Privacy Requirements

- SMS text and sender details are sensitive personal data.
- Forwarded content is sent to the Telegram Bot API and Telegram servers.
- The app must not include a message body in logs or crash reports.
- `Log.e`/logs must not include bot tokens, chat IDs, full PINs, or full SMS
  bodies.
- Do not enable backups or cloud/device-transfer for the pending SMS outbox.
- Keep forwarding off unless configuration and user intent have been confirmed
  for any future opt-in/default-security changes.
- Permanent permission denial must redirect users to application settings rather
  than repeatedly opening a system dialog that Android cannot show.
- PIN verification failures must retain lockout behavior.
- Telegram API URLs must continue to use HTTPS.
- New network code must set bounded connect/read/call timeouts.
- User-facing privacy text must match actual storage and network behavior.

The repository's privacy policy is currently outdated and is not the source of
truth for the new outbox or permission behavior. Before changing privacy
statements or adding data collection, reconcile code, `README.md`, and
`PRIVACY_POLICY.md`.

## UI Conventions

- XML layouts are under `app/src/main/res/layout/`.
- View Binding is enabled and generated bindings are used from activities.
- Preserve the existing NOTEPAD/lock-style UI unless the request explicitly
  changes the design.
- The home logo has a hidden long-press entry point to setup.
- Runtime permission UI must happen after PIN unlock.
- Use existing string resources in `app/src/main/res/values/strings.xml`.
- Avoid hardcoded user-facing text in Kotlin.
- Preserve accessibility labels and keyboard behavior in layouts.

## PIN Behavior

The PIN is currently a six-digit value.

- Store only salted hashes.
- Preserve failed-attempt lockout and Android Keystore migration behavior.
- Never implement a plain-text PIN field in a repository file or log.
- Do not use the preconfigured PIN as a production default in a future
  zero-setup/security redesign.
- Verify exact six-digit ASCII input only.
- PIN changes, reset, disable, and failed verification flows must be tested.

## Build Instructions

Run all Gradle commands from the repository root.

### Linux/macOS

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebugAndroidTest
./gradlew assembleDebug
```

### Windows

```bat
gradlew.bat testDebugUnitTest
gradlew.bat assembleDebugAndroidTest
gradlew.bat assembleDebug
```

Requirements:

- JDK 17
- Android Gradle Plugin-compatible SDK
- Android SDK Platform 36
- Internet access for uncached Maven/Gradle dependencies

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Release APK configuration is in `app/build.gradle.kts`. Release signing values
come from `local.properties` or environment variables. Do not commit keystores,
keystore passwords, aliases, private keys, API tokens, or Chat IDs.

## Tests

Unit tests are in:

```text
app/src/test/java/
```

Android instrumented tests are in:

```text
app/src/androidTest/java/
```

Minimum test expectations for code changes:

- Add focused unit tests for introduced behavior.
- Test success and failure paths.
- For SMS changes, test multipart assembly, duplicate keys, malformed payloads,
  sender fallback, and queue behavior.
- For permission changes, test allow, temporary deny, permanent deny, and app
  restart/foreground behavior.
- For outbox changes, test enqueue, peek, remove, corruption recovery, and
  duplicate delivery.
- For Telegram changes, test 2xx, timeout/network error, 400/401/403, 429,
  and 5xx responses.
- For PIN changes, test exact length, non-digits, wrong PIN, successful PIN,
  lockout, and PIN migration.

Prefer existing JUnit test conventions. Do not replace behavior tests with
trivial tests that only assert constants or framework behavior.

## GitHub Actions

The `Android Build` workflow:

1. checks out the repository;
2. installs JDK 17;
3. configures the Android SDK;
4. runs `testDebugUnitTest` and compiles Android instrumented tests;
5. runs `assembleDebug`;
6. uploads `app-debug.apk` and test reports.

Triggers:

- push to `main`;
- pull requests;
- manual `workflow_dispatch`.

Workflow artifact names:

- `ModernSMS-debug-apk`
- `ModernSMS-test-results`

A workflow that modifies security-sensitive behavior must not add secrets to
source or logs. Keep workflow permissions minimal.

## Git and Change Workflow

- Work from the repository root.
- **Whenever code or build behavior changes, update `README.md` in the same
  change to describe user-visible behavior, setup/build impact, and important
  limitations.** If no README update is appropriate, explain why in the final
  handoff.
- Preserve unrelated user changes.
- Do not revert unrelated files.
- Use focused commits.
- Include a meaningful commit subject.
- For commit messages, include the repository-standard Co-authored-by trailer
  unless the user explicitly requests otherwise.
- Review `git diff --check` and the final diff before committing.
- Run the smallest relevant test suite, then a broader suite if the change
  affects core delivery behavior.
- Do not claim build success unless Gradle/build output confirms it.
- Do not push to `main` without explicit user approval unless this repository
  has already established a separate instruction otherwise.

## Known Implementation Risks

All agents should be aware of these unresolved or sensitive areas:

1. `AppDefaults.kt` is not a secure credential or PIN strategy.
2. Bot token and chat ID are in source/application packaging.
3. Telegram configuration and PIN state are stored with SharedPreferences.
4. The outbox is JSON-backed and may need migration to Room or another database
   for robust transactional queue behavior.
5. Duplicate protection is based on sender/body/timestamp; it is not an
   Android-provided SMS database key.
6. Backup rules currently exclude the pending outbox, preventing SMS queue
   restoration across backup paths.
7. The worker retries transient failures, but the implementation should be
   verified under app termination, reboot, network loss, Telegram 429, and
   Telegram 5xx responses.
8. The privacy policy must be reconciled with actual queue and Telegram behavior.

Do not describe the app as “tracking-free” or “risk-free” solely because the
source is open. SMS content is highly sensitive and is transmitted to Telegram.
