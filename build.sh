#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source version.properties
sdk=${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}
bt="$sdk/build-tools/35.0.0"
android="$sdk/platforms/android-35/android.jar"
src=app/src/main
mkdir -p build/deps
fetch() {
    if [[ ! -f build/deps/$1 ]]; then
        curl --fail --location --retry 3 "https://repo.maven.apache.org/maven2/$2" -o "build/deps/$1.tmp"
        mv "build/deps/$1.tmp" "build/deps/$1"
    fi
    echo "$3  build/deps/$1" | sha256sum --check
}
fetch td.aar dev/g000sha256/tdl-coroutines-android/19.0.0/tdl-coroutines-android-19.0.0.aar 9200c7c8ffb693f69aaae76ba87a72d1fde9980677d0290ea8d1fa151c2bfeb7
fetch qr.jar com/google/zxing/core/3.5.3/core-3.5.3.jar 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82
rm -rf build/work
out=build/work
mkdir -p "$out"/{classes,gen}
"$bt/aapt2" compile --dir "$src/res" -o "$out/resources.zip"
"$bt/aapt2" link -I "$android" --manifest "$src/AndroidManifest.xml" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --java "$out/gen" -o "$out/base.apk" "$out/resources.zip"
find "$src/java" "$out/gen" -name '*.java' > "$out/sources"
javac --release 11 -encoding UTF-8 -cp "$android:build/deps/qr.jar" -d "$out/classes" @"$out/sources"
jar cf "$out/app.jar" -C "$out/classes" .
"$bt/d8" --min-api 30 --lib "$android" --output "$out" "$out/app.jar" build/deps/qr.jar
(
    cd "$out"
    unzip -q ../deps/td.aar 'jni/*/*.so'
    mv jni lib
    mkdir -p assets/notices
    cp ../../notices/*.txt assets/notices/
    zip -q base.apk assets/notices/*.txt
    zip -q base.apk classes.dex lib/*/*.so
)
"$bt/zipalign" -f -P 16 4 "$out/base.apk" "$out/aligned.apk"
umask 077
if [[ "${1:-}" == "--release" ]]; then
    key="${WEARTG_KEY_DIR:-$HOME/.config/weartg}"
    [[ -s "$key/signing.p12" && -s "$key/password" ]] || { echo "Missing private release key"; exit 1; }
    apk=build/WearTG.apk
    "$bt/apksigner" sign --ks "$key/signing.p12" --ks-pass "file:$key/password" --out "$apk" "$out/aligned.apk"
    java tools/SignUpdate.java "$key" "$apk" "$VERSION_CODE" "$VERSION_NAME" > build/WearTG.sig
else
    apk=build/WearTG-debug.apk
    if [[ ! -e build/debug.keystore ]]; then
        keytool -genkeypair -keystore build/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=Android Debug' </dev/null
    fi
    "$bt/apksigner" sign --ks build/debug.keystore --ks-pass pass:android --out "$apk" "$out/aligned.apk"
fi
"$bt/apksigner" verify --verbose "$apk"
sha256sum "$apk" > "$apk.sha256"
