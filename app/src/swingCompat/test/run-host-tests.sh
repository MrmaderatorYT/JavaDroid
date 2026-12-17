#!/bin/sh
# Exercise the same patched java.desktop setup used by the Java SE runtime.
set -eu
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SCRATCH=$(mktemp -d "${TMPDIR:-/tmp}/javadroid-swing-test.XXXXXX")
trap 'rm -rf "$SCRATCH"' EXIT HUP INT TERM
mkdir -p "$SCRATCH/shim" "$SCRATCH/test"
find "$SCRIPT_DIR/../java" -name '*.java' -print > "$SCRATCH/sources.txt"
javac --release 8 -d "$SCRATCH/shim" @"$SCRATCH/sources.txt"
javac -d "$SCRATCH/test" "$SCRIPT_DIR/com/ccs/javadroid/swing/SwingBridge.java" "$SCRIPT_DIR/SwingHarness.java"
java --patch-module "java.desktop=$SCRATCH/shim" -cp "$SCRATCH/test" SwingHarness
