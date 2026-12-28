# WatchRelay

WatchRelay shows Android notifications on an Apple Watch. The phone sends each alert directly to the watch over Bluetooth, encrypted. There is no relay server and no account. The phone does not need root access.

![An Android phone sends encrypted notification packets over Bluetooth LE to the WatchRelay app on an Apple Watch.](docs/how-it-works.svg)

## Screenshots

<p>
  <img src="docs/screenshots/android-home.png" width="240" alt="Phone app Home screen: connected to Apple Watch, with the pairing code, a test message field and recent alerts.">
  <img src="docs/screenshots/android-settings.png" width="240" alt="Phone app Settings screen: app name as title, ongoing notifications, Apple Push, and setup and help.">
</p>

<p>
  <img src="docs/screenshots/watch-home.png" width="200" alt="Watch app: connected to Android, with a mirrored ChatGPT alert.">
  <img src="docs/screenshots/watch-notification.png" width="200" alt="The mirrored ChatGPT alert as a watchOS notification.">
  <img src="docs/screenshots/watch-settings.png" width="200" alt="Watch app settings: pairing code field and the Save &amp; Reconnect button.">
</p>

*The pairing code in these images is an example.*

## Features

- Sends notifications from all apps, or only from the apps you select.
- Always sends incoming call alerts.
- Skips duplicates, group summaries and, by default, ongoing notifications.
- Has a home screen widget that shows the connection and turns it on or off.
- Starts again after a phone restart.
- Optional: uses Apple Push when the watch does not answer over Bluetooth.

## Requirements

- Android 8.0 or later. The phone must support BLE advertising.
- Apple Watch with watchOS 10 or later, paired with an iPhone.
- A Mac with Xcode and a paid Apple Developer Program membership, to install the watch app.

## Install the phone app

### Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs the app from GitHub Releases and tells you about updates.

1. In Obtainium, open **Add App**.
2. Enter `https://github.com/mcnaveen/watchrelay`, then tap **Add**.
3. Tap **Install**.

If Android blocks notification access, open **Android Settings → Apps → WatchRelay**. Tap the three-dot menu, then **Allow restricted settings**.

### From source

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A source build and a release have different signatures. To change from one to the other, uninstall the app first. This deletes its settings and pairing code.

## Install the watch app

1. On the watch, turn on **Settings → Privacy & Security → Developer Mode**.
2. Connect the paired iPhone to the Mac with a cable.
3. Open `watchos/WatchRelay.xcodeproj` in Xcode.
4. Under **Signing & Capabilities**, select your developer team.
5. Select your watch as the destination, then select **Run**.

## Pair

1. On the phone, open WatchRelay and turn on the switch on **Home**. Allow the permissions.
2. On the watch, open WatchRelay. Enter the pairing code from **Home**, then tap **Connect**.
3. When the phone shows **Connected**, tap **Send** to send a test.

## Background use

watchOS limits Bluetooth apps in the background:

- **Background listening** lasts one hour. It continues after you press the Digital Crown. The watch reminds you before it ends. Open the app to start it again.
- After that, watchOS permits only a few Bluetooth alerts each day.

For alerts at all times, set up Apple Push:

1. In your Apple Developer account, create an APNs key (`.p8`).
2. On the phone, open **Settings → Apple Push** and import the key. Enter the Key ID and Team ID.
3. Keep **Sandbox** on if you installed the watch app from Xcode.
4. Open the watch app one time while it is connected. The status changes to **Ready**.

The phone tries Bluetooth first. If the watch does not confirm in 4 seconds, the phone sends the alert through Apple Push. Sometimes you can get the same alert two times.

## Limits

- You cannot reply to or dismiss phone notifications from the watch.
- The watch still needs its iPhone for setup and watchOS updates.

## Privacy

- Bluetooth alerts use AES-256-GCM. The key comes from the pairing code, so treat the code as a password.
- Apple Push is off until you add a key. Apple can process the title and text of alerts that use it.
- Keys and settings stay on the phone. There is no analytics.

## Development

| Path | Contents |
| --- | --- |
| `app/` | Phone app: Kotlin, Jetpack Compose |
| `watchos/` | Watch app: SwiftUI, Core Bluetooth |
| `docs/diagrams/` | Generator for the drawing above |

```bash
# Android tests
./gradlew :app:testDebugUnitTest

# Swift protocol tests
swiftc "watchos/WatchRelay Watch App/Protocol.swift" watchos/Tests/main.swift -o /tmp/watchrelay_tests
/tmp/watchrelay_tests
```

After a change to `watchos/project.yml`, run `xcodegen generate` in `watchos/`.

## License

Copyright (C) 2026 [MC Naveen](https://github.com/mcnaveen). WatchRelay is licensed under the [GNU AGPL v3.0](LICENSE).

The Schibsted Grotesk font has its own license, the [SIL Open Font License](docs/licenses/SchibstedGrotesk-OFL.txt).
