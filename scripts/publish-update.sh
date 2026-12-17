#!/usr/bin/env bash
# Builds both editions and publishes them, with update.json, to the "updates" branch.
# The branch is replaced each time (one commit), so old APKs don't pile up in git history.
set -euo pipefail
cd "$(dirname "$0")/.."
NOTES="${1:-}"
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
./gradlew assembleFullDebug assembleLiteDebug -q
OUT=$(mktemp -d)
# Versioned file names, so GitHub's few-minute file cache can never pair new update info with an old APK.
cp app/build/outputs/apk/full/debug/app-full-debug.apk "$OUT/BrowserScrape-full-$VERSION.apk"
cp app/build/outputs/apk/lite/debug/app-lite-debug.apk "$OUT/BrowserScrape-lite-$VERSION.apk"
python3 -c 'import json,sys; v=sys.argv[1]; print(json.dumps({"version": v, "notes": sys.argv[2], "full": f"BrowserScrape-full-{v}.apk", "lite": f"BrowserScrape-lite-{v}.apk"}, indent=2))' "$VERSION" "$NOTES" > "$OUT/update.json"
cd "$OUT"
git init -q -b updates
git add .
git -c user.name="BrowserScrape publisher" -c user.email="noreply@anthropic.com" commit -qm "Update $VERSION"
git push -f "$(git -C "$OLDPWD" remote get-url origin)" updates:updates
echo "Published $VERSION"
