# WearTG

WearTG is an unofficial, standalone Telegram client for Wear OS 3 and newer (Android API 30+). It connects through TDLib without a phone relay. This is a developer preview for existing Telegram accounts.

## On the watch

- Turn the crown or swipe vertically to scroll. Use Back or swipe right from the left edge to return one screen at a time.
- Search chats, open Saved Messages, or use the menu for notifications, updates and sign-out. The chat list shows the latest message and unread count.
- Chats open at the newest message. Scroll up to load earlier messages in place. Tap the pill at the top (avatar and name) to open the profile, **Message** to type, or **+** for stickers and quick replies. Tap a text bubble or hold a media preview for message actions.
- Send text using the system keyboard or its dictation feature. Enter on the keyboard sends the message. Send a quick reply with one tap, edit plain text, forward or pin. Some actions depend on Telegram permissions.
- **Delete** removes a message for everyone when Telegram allows it, otherwise for you only, after confirmation.
- Pick stickers from a grid with Recent, Favorites and installed-pack tabs. Tap a sticker to send it immediately. Animated stickers use a static thumbnail when available.
- Tap photos to open them. Double-tap, pinch or use rotary input to zoom. Tap a video or voice message to play it. Drag the timeline, skip ten seconds in either direction or use rotary input for five-second steps.
- Choose **+ → Voice note** to record up to 60 seconds. Grant microphone permission if prompted, tap Record, stop and review, then send or discard. Leaving the recording screen stops and discards the recording.
- The profile is split into blocks: avatar, name and status; round Search, Mute and Pin buttons; an Info section (username, phone, bio); a Chat section (pinned message, quick replies, mark as read, voice reply); and a separate Delete or Leave row.
- On round screens rows narrow and fade towards the top and bottom of the circle; the whole UI is drawn at 80% size to match the official apps.
- Use chat options for message search, pinned messages, pinning chats, muting or unmuting, and deleting or leaving a chat.
- Swipe the tabs at the top of the chat list: the gold Archive tab comes first, then All chats and your Telegram folders. Polls show as a Poll label; open them on the phone.
- Location messages show a map preview; tap it for coordinates.
- **+ → Location** shares the watch position (precise location permission). Nothing is read until you open that screen, and nothing is sent until you tap Send.
- Message notifications come from Telegram on the phone; WearTG does not check for messages in the background. Downloaded files are kept under 20 MB.

## Self-updates

One APK contains the Telegram client, update settings, scheduler, download verifier and installer. There is no companion app, separate installer app or permanent ADB connection. Signed updates replace the existing package and preserve its private data.

### One-time installation

Use the signed WearTG.apk with the same signing identity as the previous watch installation. On the watch, enable ADB and wireless debugging and select **Pair new device**. With the watch and computer on the same trusted Wi-Fi network, run the following command from a checkout with the release build and matching checksum.

```sh
./install-watch.sh
```

Enter the pairing address and code, then enter the separate connection address from the main wireless debugging screen. The script runs an in-place install and enables package installation for WearTG and update notifications. This is a powerful Android permission. Grant it only to a trusted build. Never uninstall to resolve a signer mismatch unless you intend to erase local data. Disable both debugging switches afterwards.

Open **Updates** from setup or the chat menu. If **Allow installs** appears, the watch still needs permission. Some watches do not expose that system settings screen. Run the setup script again for the same package if the permission was reset. A firmware or device policy can still prohibit installation.

### Update preferences

By default Android schedules a GitHub check about every 12 hours. It can defer background jobs to save power. WearTG downloads stable APKs over Wi-Fi, then requests automatic installation when charging at 30% or higher with the app in the background. The watch may ask for approval. Tap the update notification or open **Updates → Install update**. On a paired watch, the Bluetooth internet proxy may not count as Wi-Fi. Connect directly to Wi-Fi or turn off the Wi-Fi-only setting to use other connections.

**Updates → Settings** lets you disable scheduled checks, downloads or installs, choose 6, 12, 24 or 48 hours, change the battery threshold, relax network and charging restrictions, or opt into beta releases. **Check now** checks and optionally downloads. Manual installation bypasses the charging preference and keeps the battery minimum. Turning off automatic checks leaves manual checks available. No update may downgrade the installed version code.

Checks use GitHub's public releases API for snilend/WearTG. GitHub receives ordinary connection information such as the IP address. WearTG sends no Telegram data or credentials to GitHub. All releases require a detached signature over the APK, version name and code using the installed APK signer's RSA key. The client also checks Android package identity and signer, then hands the verified file to Android's package installer. Release notes are plain text from GitHub and are not authenticated by the detached signature. See [release instructions](UPDATES.md).

## Telegram setup

1. Set a PIN or pattern on your watch. Use a trusted keyboard.
2. Get your own application ID and hash from [Telegram API development tools](https://my.telegram.org/apps). See [Telegram’s instructions](https://core.telegram.org/api/obtaining_api_id). You need an existing Telegram account. Never post credentials or login codes in GitHub issues.
3. Install as described above, or build a local development copy below.
4. Enter the numeric API ID and 32-character API hash once on the watch. Choose QR login and scan from **Telegram → Settings → Devices → Link Desktop Device** on the phone, or use a phone number with country code. Telegram may ask for a login code, email verification or two-step password.
5. Check the new session in Telegram Devices. If the watch is lost, terminate that session from a trusted device.

## Build and test

Use Linux with JDK 17, Android SDK Platform 35, Build Tools 35.0.0, platform-tools, Bash, curl, zip, unzip and sha256sum. The scripts use the Android SDK directly. No Gradle installation or Telegram credentials are needed to compile.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
./build.sh
./test.sh
adb install -r build/WearTG-debug.apk
```

The default debug build uses a different, local identity and cannot accept official release updates. The build pins Maven Central artifacts by SHA-256, compiles Java, packages four ABIs, and generates a local development signing key under the ignored build directory. Keep that key private and retain it for updates. This key is for local testing only. Use separate production signing infrastructure for distribution.

The test script runs host-side request tests against the compiled classes and checks APK signatures, alignment, permissions, watch metadata and native libraries. Rebuild before testing changed source. See [the device checklist](TESTING.md) for live checks.

## Privacy and limitations

- The app requires a secure device lock. Android Keystore protects a local AES-GCM key used to encrypt the API credentials and a random 256-bit TDLib database key. The TDLib database is encrypted. The Keystore key requires an unlocked device for use.
- Media and voice drafts use private app storage and rely on Android device encryption. They do not have a separate application encryption layer. Unsent voice files may survive a crash. Stale recordings older than one day are cleaned up on a subsequent cold start.
- Android backup and cleartext HTTP are disabled; screenshots are allowed. The app disables TDLib logging and includes no advertising SDK or analytics service. The network stack is native TDLib. Normal Telegram cloud chats retain Telegram’s cloud-chat security model. Secret chats are disabled.
- Network access is required. The updater uses network-state access, persistent scheduled jobs, installation permissions and optional notification access. Microphone permission is optional. No contacts permission is requested. Photo, video and audio read permissions are asked only when you open the built-in file browser to attach a file. Sign-out ends the Telegram session. Clear app data in watch settings to erase local configuration.
- Native TDLib comes from a [third-party Android build](https://github.com/g000sha256/tdl-coroutines). Hash checks pin the bytes, but do not independently verify their source. See [notices](notices/NOTICE.txt). The client has not had an independent security audit.
- This version focuses on foreground messaging. It lacks background push notifications, calls, stories, multi-account support, general attachment uploads, full rich text rendering, topic navigation and account registration. Editing converts text to plain text. Some messages show a type label or caption only. Playback depends on watch codecs. GIF images display a still frame. The viewer excludes secret and self-destructing media.
- This is not a production release. Review [Telegram’s API terms](https://core.telegram.org/api/terms) before distribution.

## License

The [WearTG Personal Use License](LICENSE) allows personal, non-commercial use of official, unmodified releases. The source is available for inspection. Reusing the code, repackaging the app or publishing modified versions requires written permission unless another applicable right permits it. GitHub's viewing and forking rights are preserved.

[Third-party notices](notices/NOTICE.txt) cover TDLib, the Android TDLib build and ZXing.
