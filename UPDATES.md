# Publishing WearTG updates

Only a published GitHub release with matching signed assets triggers an update. A Git commit, tag alone or arbitrary APK cannot trigger one. The one-time watch setup is separate from the maintainer's release process.

## Signing identity

The release workstation uses a private directory outside the checkout, by default `~/.config/weartg`. Set `WEARTG_KEY_DIR` to choose another protected location. It contains a single-entry RSA PKCS12 keystore named `signing.p12` and a restricted password file named `password`. The current release retains the original preview certificate for in-place upgrades. Its SHA-256 fingerprint is `66a4f118dcd2865025cbcb41411897e4e4b476cf7ba95f58a8bfd3ae8266026f`.

Keep the key and its password backed up securely off-device. Never commit or upload this directory. The workstation account can read both files. Use an isolated, trusted environment and review changes to all signing and build scripts before running them. Losing the key prevents in-place updates. A compromised key would let its holder sign malicious updates.

## Release procedure

1. Increment VERSION_CODE in version.properties across **all** channels. Set VERSION_NAME to a stable version such as 0.2.1 or a beta such as 0.3.0-beta.1. A beta user can return to stable when a stable build has a higher code.
2. Commit and push the reviewed source. Prepare plain-text release notes without secrets. Set ANDROID_HOME and use JDK 17. To build and verify locally run `./build.sh --release` followed by `./test.sh --release`.
3. With the GitHub CLI authenticated for snilend/WearTG, run `./tools/publish-release.sh /path/to/notes.txt`. This builds, verifies, and publishes one APK as WearTG-CODE.apk plus the non-installable WearTG.sig. Beta tags are marked prereleases. The app reads up to 100 published releases and selects the highest eligible code. Do not edit or reuse an existing release version.
4. Verify the assets and use **Updates → Check now** on a test watch. Test an upgrade from the previous release before recommending it for daily use.

The update proof is a Base64-encoded SHA256withRSA signature over the UTF-8 header `WearTG\nCODE\nVERSION_NAME\n` followed by the exact signed APK bytes. Re-signing or modifying an APK after generating the proof invalidates it. The APK limit is 100 MiB. The update client allows only HTTPS GitHub metadata and asset endpoints, and verifies the APK again before installing a cached download.
