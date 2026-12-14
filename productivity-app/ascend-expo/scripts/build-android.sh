#!/usr/bin/env bash
# Builds the About Ascend screen as an Android library and publishes it to
# ascend-expo/build/maven, where the native app (android/) picks it up.
#
# usage: scripts/build-android.sh [api-base-url]
#   api-base-url  The same URL you pass to the app as ascend.apiBaseUrl, for
#                 example https://api.example.com/. The screen links to its
#                 /privacy and /delete-account pages. Without it the links are
#                 left out (fine for local builds, not for a store release).
#
# Needs Node 22+, JDK 17 and the Android SDK (ANDROID_HOME or android/local.properties).
set -euo pipefail
cd "$(dirname "$0")/.."

base="${1:-}"
if [[ -n "$base" ]]; then
  if [[ "$base" != https://* ]]; then
    echo "The API base URL must start with https://" >&2
    exit 1
  fi
  base="${base%/}"
  export EXPO_PUBLIC_PRIVACY_POLICY_URL="$base/privacy"
  export EXPO_PUBLIC_ACCOUNT_DELETION_URL="$base/delete-account"
else
  echo "No API base URL given: the privacy and deletion links will be left out." >&2
  unset EXPO_PUBLIC_PRIVACY_POLICY_URL EXPO_PUBLIC_ACCOUNT_DELETION_URL
fi
export NODE_ENV=production CI=1

npm ci --no-fund --no-audit
# The android/ folder is generated from app.json (it is not committed).
npx expo prebuild --platform android --no-install --clean
npx expo-brownfield build:android --release --repo ascendExpoLocal
echo "Published to $(pwd)/build/maven"
