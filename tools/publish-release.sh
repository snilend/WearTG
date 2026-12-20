#!/usr/bin/env bash
# Run only from a reviewed, tagged-for-release checkout on the signing workstation.
set -euo pipefail
cd "$(dirname "$0")/.."
source version.properties
notes=${1:?Supply a path to the release notes}
test -s "$notes"
[[ "$VERSION_NAME" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-beta\.[0-9]+)?$ ]]
[[ "$VERSION_CODE" =~ ^[1-9][0-9]{0,8}$ ]]
[[ "$(git status --porcelain --untracked-files=no)" == "" ]] || { echo 'Commit reviewed changes first.'; exit 1; }
command -v gh >/dev/null
gh auth status
./build.sh --release
./test.sh --release
args=()
if [[ "$VERSION_NAME" == *-beta.* ]]; then args+=(--prerelease); fi
cp build/WearTG.apk "build/WearTG-$VERSION_CODE.apk"
gh release create "v$VERSION_NAME" "build/WearTG-$VERSION_CODE.apk" build/WearTG.sig \
  --repo snilend/WearTG --target "$(git rev-parse HEAD)" --title "WearTG $VERSION_NAME" \
  --notes-file "$notes" "${args[@]}"
