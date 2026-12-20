# Device checklist

Run on a disposable emulator or a development watch with an existing test account. Avoid personal chats. Use a second consenting test account for two-user checks.

1. With no device lock, verify setup is blocked. Enable a PIN, unlock, reopen and check setup. Check that screenshots conceal the app.
2. Confirm invalid API IDs and malformed hashes stay local. Save valid credentials, force-stop and relaunch. Check that credentials are not requested a second time. Check Android logs for accidental disclosure without uploading logs.
3. Test QR renewal, phone login, wrong codes, two-step login, network loss and reconnection. Verify the watch session from the phone.
4. In Saved Messages send text, a reply, a recent sticker, a favorite and an installed-pack sticker. Verify each on the phone. Check that leaving sticker confirmation sends nothing.
5. In a disposable chat compare deletion options with TDLib permissions. Cancel once, then delete a test message locally and verify the peer retains it. Delete a different message for everyone and verify both devices. Check a read-only channel.
6. Try an edit, reaction toggle, poll vote, forwarding confirmation, mark read, pinning and unpinning, and archive browsing. Scroll while updates arrive. Confirm navigating away never sends a draft.
7. Deny microphone access and verify text still works. Record, play, discard, then record and send. Check the peer can play the audio. Interrupt recording by switching apps.
8. Check 192 dp and larger round screens, rotary scrolling, large text, physical back and touch targets. Verify transitions after sleep and unlock.
9. Sign out and confirm session removal on the phone. Clear local app data before returning a borrowed watch.

## Self-update checks

- Run `./test.sh --release` after a release build. Verify the channel, signature, wrong-version, tampered APK, URL, rollback and manifest checks.
- On a disposable watch, install an earlier signed version with the one-time setup script. Check that the installer permission is enabled and turn off debugging. Check the stable and beta selectors, release notes, download and install.
- Use mobile data with Wi-Fi-only enabled, then reconnect to Wi-Fi. Test low battery, off charger, active app and a charging background watch. Check the pending confirmation fallback on a device that requires approval.
- Verify that the new build preserves the account, chat database and preferences, and schedules the next check. Decline an install and confirm it is not retried until requested or a different release appears.

## Round-screen conversations

- Open a long conversation at its newest message. Scroll up through two history loads with touch and rotary input. Verify the visible message stays anchored, the boundary message is unique and the oldest page has no loading row. Check a short chat and an offline retry.
- Open a photo, zoom and pan it, then swipe back from the left edge. Check that the same bubble stays in view. Test a spoiler and verify that no preview appears before tapping.
- Play a video larger than 4 MiB. Scrub past the first downloaded range, use both ten-second buttons and turn the bezel while paused. Test playback after losing connectivity, returning from sleep and receiving an audio interruption.
- Open a chat, then **+**, then **Quick replies**. Use hardware Back and the edge gesture on successive screens. Verify the sequence returns through **Message**, the same chat and the chat list.
