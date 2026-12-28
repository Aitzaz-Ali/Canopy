#!/usr/bin/env bash
# Usage: ./build-debug.sh <gradle task>...   Builds outside AppData-length paths; see build.gradle.kts.
export ANDROID_HOME="${ANDROID_HOME:-$LOCALAPPDATA\\Android\\Sdk}"
S="$(cygpath -m "$USERPROFILE")/.gradle/sock"; mkdir -p "$S"
export JAVA_TOOL_OPTIONS="\"-Djdk.net.unixdomain.tmpdir=$S\""
G="$(ls -d "$USERPROFILE"/.gradle/wrapper/dists/gradle-8.14.3-all/*/gradle-8.14.3/bin/gradle)"
exec "$G" "$@" "-PbuildRoot=${BUILD_ROOT:?set BUILD_ROOT to a short folder}" --console=plain
