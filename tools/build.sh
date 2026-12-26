#!/bin/bash
# Build one app, several, or all of them:  tools/build.sh [mbCal mbDrawer ...]
# "All" means the top-level app folders; archived apps build only when named (tools/build.sh archive/mbSand).
# Each app is its own Gradle project, so this runs ./gradlew assembleDebug in each folder
# and prints one line per app. Logs go to /tmp/build-<App>.log.
cd "$(dirname "$0")/.." || exit 1

if [ -z "$ANDROID_HOME" ] && [ -d /opt/android-sdk ]; then export ANDROID_HOME=/opt/android-sdk; fi
if [ -z "$ANDROID_HOME" ] && [ -d "$HOME/Library/Android/sdk" ]; then export ANDROID_HOME="$HOME/Library/Android/sdk"; fi
if [ -z "$ANDROID_HOME" ]; then
  echo "No Android SDK found: set ANDROID_HOME (cloud sessions: see tools/cloud-setup.sh)." >&2
  exit 2
fi

apps=("$@")
if [ ${#apps[@]} -eq 0 ]; then
  for d in */; do [ -f "$d/settings.gradle.kts" ] && apps+=("${d%/}"); done
fi

failed=0
for app in "${apps[@]}"; do
  if [ ! -f "$app/gradlew" ]; then echo "$app: no such app"; failed=1; continue; fi
  chmod +x "$app/gradlew"
  log="/tmp/build-${app//\//-}.log"
  start=$(date +%s)
  if (cd "$app" && ./gradlew --console=plain -q assembleDebug) >"$log" 2>&1; then
    echo "$app: ok ($(( $(date +%s) - start )) s)"
  else
    echo "$app: FAILED, see $log"
    grep -E "^e: |error:|What went wrong" -A2 "$log" | head -20
    failed=1
  fi
done
exit $failed
