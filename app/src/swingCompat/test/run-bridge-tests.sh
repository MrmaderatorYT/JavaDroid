#!/bin/sh
# Tests Android bridge session handling on the host with minimal app stubs.
set -eu
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
PROJECT_DIR=$(CDPATH= cd -- "$SCRIPT_DIR/../../../.." && pwd)
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-"$HOME/Library/Android/sdk"}}
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
if [ ! -f "$ANDROID_JAR" ]; then echo "Android SDK 36 not found: $ANDROID_JAR" >&2; exit 1; fi
SCRATCH=$(mktemp -d "${TMPDIR:-/tmp}/javadroid-swing-bridge.XXXXXX")
trap 'rm -rf "$SCRATCH"' EXIT HUP INT TERM
javac -cp "$ANDROID_JAR" -d "$SCRATCH" \
    "$SCRIPT_DIR/bridge-android-stubs/com/ccs/javadroid/swing/SwingViewerActivity.java" \
    "$SCRIPT_DIR/bridge-android-stubs/com/ccs/javadroid/tools/compilers/RunCancellation.java" \
    "$PROJECT_DIR/app/src/main/java/com/ccs/javadroid/swing/SwingBridge.java" \
    "$SCRIPT_DIR/bridge-android-stubs/BridgeTest.java"
java -cp "$SCRATCH:$ANDROID_JAR" BridgeTest
