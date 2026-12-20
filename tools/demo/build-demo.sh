#!/usr/bin/env bash
# Builds build/demo/demo.apk: the current app source with a fake TDLib (DemoTelegram.java), no
# FLAG_SECURE and no device-lock requirement. It keeps the real package name and a debug
# signature, so on the emulator uninstall the release app first (adb uninstall dev.snilend.weartg).
# Never install it on a real watch. Needs ANDROID_HOME and JDK 17 (see the tools README).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); root=$(cd "$here/../.." && pwd); cd "$root"
sdk=${ANDROID_HOME:?Set ANDROID_HOME}; bt="$sdk/build-tools/35.0.0"; android="$sdk/platforms/android-35/android.jar"
out=build/demo; rm -rf "$out"; mkdir -p "$out"/{classes,gen,assets/demo}
cp -r app/src/main/java "$out/java"; cp "$here/DemoTelegram.java" "$out/java/dev/snilend/weartg/Telegram.java"
python3 - "$out/java/dev/snilend/weartg/MainActivity.java" <<'PY'
import sys,re
p=sys.argv[1]; s=open(p,encoding='utf-8').read()
s=s.replace('getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);','')
s=s.replace('w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);','')
s=s.replace('if (!km.isDeviceSecure() || km.isDeviceLocked()) {','if (false) {')
s=s.replace('vault = new Vault(this);','vault = new Vault(this);\n    Telegram.instance().init(this);')
open(p,'w',encoding='utf-8').write(s)
PY
python3 - "$out/java/dev/snilend/weartg/UpdateActivity.java" <<'PY'
import sys
p=sys.argv[1]; s=open(p,encoding='utf-8').read()
s=s.replace('getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);','')
open(p,'w',encoding='utf-8').write(s)
PY
cp "$here"/assets/* "$out/assets/demo/"
"$bt/aapt2" compile --dir app/src/main/res -o "$out/resources.zip"
"$bt/aapt2" link -I "$android" --manifest app/src/main/AndroidManifest.xml \
  --version-code 1 --version-name demo --java "$out/gen" -o "$out/base.apk" "$out/resources.zip"
find "$out/java" "$out/gen" -name '*.java' > "$out/sources"
javac --release 11 -encoding UTF-8 -cp "$android:build/deps/qr.jar" -d "$out/classes" @"$out/sources" 2>&1 | grep -v "^Note:" || true
jar cf "$out/app.jar" -C "$out/classes" .
"$bt/d8" --min-api 30 --lib "$android" --output "$out" "$out/app.jar" build/deps/qr.jar
( cd "$out"; zip -q base.apk classes.dex assets/demo/* )
"$bt/zipalign" -f -P 16 4 "$out/base.apk" "$out/aligned.apk"
[[ -e build/debug.keystore ]] || { echo "run ./build.sh once first"; exit 1; }
"$bt/apksigner" sign --ks build/debug.keystore --ks-pass pass:android --out "$out/demo.apk" "$out/aligned.apk"
echo "built $out/demo.apk"
