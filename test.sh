#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
bt="$sdk/build-tools/35.0.0"
source version.properties
apk=build/WearTG-debug.apk
if [[ "${1:-}" == "--release" ]]; then apk=build/WearTG.apk; fi
[[ -f "$apk" ]] || ./build.sh "$@"
json=build/deps/json.jar
if [[ ! -f "$json" ]]; then
    curl -fsSL --retry 3 https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar -o "$json"
fi
echo "3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796  $json" | sha256sum --check
cp="$json:build/work/classes:$sdk/platforms/android-35/android.jar"
javac --release 11 -encoding UTF-8 -cp "$cp" -d build/tests tests/*.java
java -ea -cp "build/tests:$cp" dev.snilend.weartg.RequestTest
java -ea -cp "build/tests:$cp" dev.snilend.weartg.MediaTest
"$bt/apksigner" verify "$apk"
"$bt/zipalign" -c -P 16 4 "$apk"
"$bt/aapt" dump badging "$apk" > build/badging.txt
grep -q "android.hardware.type.watch" build/badging.txt
grep -q "dev.snilend.weartg.MainActivity" build/badging.txt
for abi in x86 x86_64 armeabi-v7a arm64-v8a; do
    unzip -tq "$apk" "lib/$abi/libtdjsonjava.so"
done
test "$(grep -c '^uses-permission:' build/badging.txt)" = 12
grep -q 'android.permission.ACCESS_FINE_LOCATION' build/badging.txt
! grep -q 'android.permission.ACCESS_BACKGROUND_LOCATION' build/badging.txt
grep -q 'android.permission.INTERNET' build/badging.txt
grep -q 'android.permission.RECORD_AUDIO' build/badging.txt
echo "APK packaging checks passed"
"$bt/aapt" dump xmltree "$apk" AndroidManifest.xml > build/manifest.txt
grep -Eq 'android:allowBackup.*0x0$' build/manifest.txt
grep -Eq 'android:usesCleartextTraffic.*0x0$' build/manifest.txt
grep -q 'com.google.android.wearable.standalone' build/manifest.txt
unzip -tq "$apk" assets/notices/TDLib.txt
echo "Manifest privacy and bundled notice checks passed"

for permission in REQUEST_INSTALL_PACKAGES UPDATE_PACKAGES_WITHOUT_USER_ACTION ACCESS_NETWORK_STATE RECEIVE_BOOT_COMPLETED POST_NOTIFICATIONS; do
    grep -q "android.permission.$permission" build/badging.txt
done
if [[ "${1:-}" == "--release" ]]; then
    "$bt/apksigner" verify --print-certs-pem "$apk" | sed -n '/BEGIN CERTIFICATE/,/END CERTIFICATE/p' > build/signer.pem
    java -ea -cp "build/tests:$cp" dev.snilend.weartg.ReleaseTest "$apk" build/signer.pem "$VERSION_CODE" "$VERSION_NAME" build/WearTG.sig
fi
