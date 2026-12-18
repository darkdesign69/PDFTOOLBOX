#!/bin/sh
# Minimal wrapper: downloads the Gradle version named in gradle/wrapper/gradle-wrapper.properties
# and runs it. Replaces the usual gradle-wrapper.jar so the repo has no binary files.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
VER=$(sed -n 's/.*gradle-\([0-9.]*\)-bin.zip/\1/p' "$HERE/gradle/wrapper/gradle-wrapper.properties")
BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/minimal-wrapper/gradle-$VER"
if [ ! -x "$BASE/gradle-$VER/bin/gradle" ]; then
  echo "Downloading Gradle $VER ..."
  mkdir -p "$BASE"
  curl -fsSL --retry 3 -o "$BASE/dist.zip" "https://services.gradle.org/distributions/gradle-$VER-bin.zip"
  unzip -q -o "$BASE/dist.zip" -d "$BASE"
  rm -f "$BASE/dist.zip"
fi
exec "$BASE/gradle-$VER/bin/gradle" -p "$HERE" "$@"
