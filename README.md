# ModernSMS (NOTEPAD)

An Android app that forwards incoming SMS messages to a Telegram chat using the Telegram Bot API.

> **Important:** This repository currently contains preconfigured Telegram bot credentials, a chat ID, and a default app PIN in `AppDefaults.kt`. A fresh install uses those defaults. Verify the destination before granting SMS access, and replace the deployment values before distributing your own build. Anyone with access to the bot token may control that bot. SMS content is sent to Telegram and is therefore not kept only on the device.

## Features

- Receives incoming SMS messages, including multipart SMS, after SMS permission is granted.
- Saves each SMS received by Android's SMS broadcast to a local queue first—even when forwarding is disabled or Telegram setup is incomplete—then immediately attempts Telegram delivery when forwarding is enabled and settings are available. WorkManager is also scheduled as a durable fallback.
- Keeps queued messages until every configured Telegram destination confirms delivery. Network failures and transient Telegram API responses are retried with WorkManager backoff whenever a network connection is available. Messages paused because forwarding is off or Telegram setup is incomplete resume after forwarding is enabled or configuration is saved.
- Avoids re-queuing matching SMS broadcasts using a sender/body/timestamp-based delivery key.
- Includes the sender, SIM slot, and receive time in forwarded messages.
- Can optionally include the SIM carrier name and device details (manufacturer/model, Android version, app version, and battery level).
- Provides forwarding controls, Telegram configuration and test-message functionality, a pending-message queue, and a PIN lock.
- Reschedules pending delivery after boot or app replacement. Immediate delivery has a bounded six-second network timeout; failures leave the message queued for background retry.
- Supports three preconfigured Telegram bots by default, each paired with the same recipient chat ID. It also supports additional comma-separated bot tokens and chat IDs in matching order, including legacy single-token/single-chat settings. Existing installations from earlier releases may keep their saved settings; changing source defaults does not overwrite them, so update those in the app's setup screen.
- Tracks successful delivery per destination, so retries only resend to destinations that have not yet confirmed the SMS.

Enter matching lists such as `token1, token2` and `chat1, chat2`; each token is paired with the chat ID at the same position, and the same chat ID may be repeated for multiple bots. Start a conversation with each bot before sending to a personal chat. The setup form rejects different list lengths. The Get Chat ID helper uses the first token and updates the first chat ID. Setup test messages are sent to each pair; settings remain saved if an individual destination fails, so other destinations can still receive messages. If multiple bots share one chat, each successful bot sends a separate copy.

The SIM carrier name requires `READ_PHONE_STATE`. Device details and SIM-name forwarding can be controlled in the app settings. The app does not import SMS messages that arrived before installation or permission was granted, and it does not handle MMS or RCS messages. Transient network errors and Telegram 408/429/5xx responses are retried with WorkManager backoff. Other Telegram API errors (typically invalid credentials or chat IDs) stay queued but are paused until settings are corrected or delivery is manually retried. If Telegram accepts a message but the response is lost, a later retry can result in a duplicate because the Bot API does not provide an idempotency key for `sendMessage`.

Android cannot deliver SMS broadcasts while the app is force-stopped or lacks SMS permission. The local queue survives ordinary process termination and device reboot, but it is excluded from cloud backup and device transfer; uninstalling the app or clearing its data removes queued messages.

## Permissions

- **Receive SMS** (`RECEIVE_SMS`): required to detect incoming SMS.
- **Phone state** (`READ_PHONE_STATE`): requested for SIM information; the carrier name is omitted when unavailable.
- **Internet** (`INTERNET`): used to contact the Telegram Bot API; Android grants this normal permission automatically.
- **Receive boot completed** (`RECEIVE_BOOT_COMPLETED`): lets the app reschedule pending deliveries after a reboot.

The app requests SMS and phone-state permissions after the app is unlocked. If a permission is permanently denied, Android requires the user to enable it from the app's system settings.

## Configure Telegram

Open the app's setup screen to review or change the bot token and chat ID. On the home screen, long-press the logo to open setup. Create a bot with [@BotFather](https://t.me/BotFather), start a conversation with that bot, enter its token, find/select the destination chat, and validate the settings with a test message.

Treat the bot token as a password. Do not publish it or share an APK containing credentials you do not control. Every forwarded SMS is sent to the configured Telegram chat through Telegram's Bot API.

## Build from source

Requirements: JDK 17 and Android SDK components installed by Android Studio or the Android command-line tools.

```bash
git clone https://github.com/createbdcom2-debug/ModernSMS.git
cd ModernSMS
./gradlew testDebugUnitTest assembleDebugAndroidTest assembleDebug
```

The debug APK is generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The project targets Android API 36 and supports Android 5.0 (API 21) and later. Gradle downloads the project's Android, Kotlin, AndroidX, WorkManager, and OkHttp dependencies during the build.

## Documentation maintenance

When code or build behavior changes, update this README in the same change so
its feature, setup, build, and limitation descriptions remain accurate.

## GitHub Actions

The `Android Build` workflow runs on pushes to `main`, pull requests, and manual dispatch. It runs unit tests, compiles instrumented tests, builds a debug APK, and uploads the APK and test reports as workflow artifacts. Open the repository's **Actions** tab, select a completed run, and download `ModernSMS-debug-apk`. This is a debug build, not a Play Store release.

## License

This project is distributed under the MIT License; see [LICENSE.md](LICENSE.md).
