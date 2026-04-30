#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# ---------------------------------------------------------------------------
# Find javac/jar — Java 22+ required for java.lang.classfile
# ---------------------------------------------------------------------------
find_java_bin() {
    # 1. Prefer Minecraft's own bundled JDK — it's the same JVM that will run the
    #    agent, so the class file version is guaranteed compatible.
    local mc_bin="$HOME/.minecraft/runtime/java-runtime-epsilon/linux/java-runtime-epsilon/bin"
    if [ -x "$mc_bin/javac" ]; then
        local ver
        ver=$("$mc_bin/javac" -version 2>&1 | grep -oE '[0-9]+' | head -1)
        if [ "${ver:-0}" -ge 22 ]; then
            echo "$mc_bin"
            return
        fi
    fi

    # 2. Fall back to system Java if it's new enough
    if command -v javac &>/dev/null; then
        local ver
        ver=$(javac -version 2>&1 | grep -oE '[0-9]+' | head -1)
        if [ "${ver:-0}" -ge 22 ]; then
            echo ""   # empty means use PATH
            return
        fi
    fi

    echo "ERROR: Java 22+ not found. Install Minecraft (for its bundled JDK) or" >&2
    echo "install Java 22+ system-wide (e.g. 'sudo apt install openjdk-22-jdk')." >&2
    exit 1
}

# ---------------------------------------------------------------------------
# Find LWJGL jars — accept explicit paths or auto-detect from ~/.minecraft
# ---------------------------------------------------------------------------
if [ $# -ge 2 ]; then
    LWJGL_GLFW="$1"
    LWJGL_BASE="$2"
else
    MC_LIBS="$HOME/.minecraft/libraries/org/lwjgl"
    if [ ! -d "$MC_LIBS" ]; then
        echo "ERROR: Could not find ~/.minecraft/libraries/org/lwjgl/" >&2
        echo "Make sure Minecraft has been launched at least once, or supply jars directly:" >&2
        echo "  $0 /path/to/lwjgl-glfw-*.jar /path/to/lwjgl-*.jar" >&2
        exit 1
    fi
    LWJGL_GLFW=$(find "$MC_LIBS/lwjgl-glfw" -name "lwjgl-glfw-*.jar" ! -name "*natives*" 2>/dev/null | sort -V | tail -1)
    LWJGL_BASE=$(find "$MC_LIBS/lwjgl"      -name "lwjgl-*.jar"      ! -name "*natives*" 2>/dev/null | sort -V | tail -1)
    if [ -z "$LWJGL_GLFW" ] || [ -z "$LWJGL_BASE" ]; then
        echo "ERROR: Could not auto-detect LWJGL jars under $MC_LIBS" >&2
        echo "Supply them directly:" >&2
        echo "  $0 /path/to/lwjgl-glfw-*.jar /path/to/lwjgl-*.jar" >&2
        exit 1
    fi
    echo "Auto-detected LWJGL jars:"
    echo "  $LWJGL_GLFW"
    echo "  $LWJGL_BASE"
fi

JAVA_BIN=$(find_java_bin)
JAVAC="${JAVA_BIN:+$JAVA_BIN/}javac"
JAR="${JAVA_BIN:+$JAVA_BIN/}jar"

mkdir -p "$SCRIPT_DIR/build/classes"

echo "Compiling KeyRemapAgent..."
"$JAVAC" \
    -cp "$LWJGL_GLFW:$LWJGL_BASE" \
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
