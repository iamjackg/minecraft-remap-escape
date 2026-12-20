#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# ---------------------------------------------------------------------------
# Find javac/jar — Java 24+ required for java.lang.classfile
# ---------------------------------------------------------------------------
find_java_bin() {
    # 1. Prefer Minecraft's own bundled JDK — it's the same JVM that will run the
    #    agent, so the class file version is guaranteed compatible.
    local mc_bin="$HOME/.minecraft/runtime/java-runtime-epsilon/linux/java-runtime-epsilon/bin"
    if [ -x "$mc_bin/javac" ]; then
        local ver
        ver=$("$mc_bin/javac" -version 2>&1 | grep -oE '[0-9]+' | head -1)
        if [ "${ver:-0}" -ge 24 ]; then
            echo "$mc_bin"
            return
        fi
    fi

    # 2. Fall back to system Java if it's new enough
    if command -v javac &>/dev/null; then
        local ver
        ver=$(javac -version 2>&1 | grep -oE '[0-9]+' | head -1)
        if [ "${ver:-0}" -ge 24 ]; then
            echo ""   # empty means use PATH
            return
        fi
    fi

    echo "ERROR: Java 24+ not found. Install Minecraft (for its bundled JDK) or" >&2
    echo "install Java 24+ system-wide (e.g. 'sudo apt install openjdk-25-jdk-headless')." >&2
    exit 1
}

JAVA_BIN=$(find_java_bin)
JAVAC="${JAVA_BIN:+$JAVA_BIN/}javac"
JAR="${JAVA_BIN:+$JAVA_BIN/}jar"

rm -rf "$SCRIPT_DIR/build"
mkdir -p "$SCRIPT_DIR/build/classes" "$SCRIPT_DIR/build/stubs"

# Compile-time stubs for the LWJGL classes we call. They are NOT packaged;
# Minecraft's real LWJGL classes are used at runtime. No LWJGL jars needed.
echo "Compiling stubs..."
"$JAVAC" --release 24 -d "$SCRIPT_DIR/build/stubs" \
    $(find "$SCRIPT_DIR/src-stubs" -name '*.java')

echo "Compiling KeyRemapAgent..."
"$JAVAC" --release 24 -cp "$SCRIPT_DIR/build/stubs" \
    -d "$SCRIPT_DIR/build/classes" \
    "$SCRIPT_DIR/src/KeyRemapAgent.java"

echo "Packaging keyremap-agent.jar..."
"$JAR" cfm \
    "$SCRIPT_DIR/keyremap-agent.jar" \
    "$SCRIPT_DIR/MANIFEST.MF" \
    -C "$SCRIPT_DIR/build/classes" .

echo ""
echo "Done: $SCRIPT_DIR/keyremap-agent.jar"
echo ""
echo "Add this to your Minecraft JVM arguments:"
echo "  -javaagent:$SCRIPT_DIR/keyremap-agent.jar"
