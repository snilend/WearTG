#!/usr/bin/env bash
# Pair once, install the signed release, then enable self-updates on the selected watch.
set -euo pipefail
cd "$(dirname "$0")"
adb=${ADB:-adb}
if [[ "$adb" == adb && -x "$HOME/.local/share/weartg/platform-tools/adb" ]]; then adb="$HOME/.local/share/weartg/platform-tools/adb"; fi
if ! command -v "$adb" >/dev/null; then
    adb="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
fi
[[ -x "$adb" ]] || command -v "$adb" >/dev/null || { echo "Install Android SDK Platform Tools and add adb to PATH."; exit 1; }
sha256sum -c build/WearTG.apk.sha256
read -rp 'Pair new device IP:port (Enter if paired): ' pair
if [[ -n "$pair" ]]; then "$adb" pair "$pair"; fi
read -rp 'Main Wireless debugging screen IP:port: ' watch
[[ "$watch" =~ ^[0-9.]+:[0-9]+$ ]] || { echo 'Enter an IPv4 address and connection port.'; exit 1; }
"$adb" connect "$watch"
trap '"$adb" disconnect "$watch" >/dev/null || true' EXIT
device() { "$adb" -s "$watch" "$@"; }
device shell pm list features | tr -d '\r' | grep -Fx 'feature:android.hardware.type.watch' >/dev/null || { echo 'No Wear OS watch at this address.'; exit 1; }
device install --no-incremental -r build/WearTG.apk
pkg=dev.snilend.weartg
echo "Enabling package installation for WearTG and update notifications."
device shell appops set "$pkg" REQUEST_INSTALL_PACKAGES allow || echo "Install permission unavailable on this firmware."
device shell appops get "$pkg" REQUEST_INSTALL_PACKAGES
if (( $(device shell getprop ro.build.version.sdk | tr -d '\r') >= 33 )); then
    device shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS || echo "Enable update alerts in WearTG."
fi
device shell am start -W -n "$pkg/.MainActivity"
echo 'Check Updates on the watch, then turn off Wireless debugging and ADB debugging.'
