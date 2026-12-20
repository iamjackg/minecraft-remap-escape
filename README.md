# minecraft-remap-escape

A Java agent that makes Minecraft "respect" your CapsLock → Escape key remap on Linux.

## **HUMAN WRITTEN DISCLAIMER**

This was built entirely by Claude. I don't know a lick of Java -- I just wanted to play Minecraft in peace. If you're curious about how this came together, I wrote about it on my blog: https://blog.jackgaino.com/remapping-esc-in-minecraft

- Tested on Minecraft 26.1.2 and 26.2 snapshots with LWJGL 3.4.1 on Ubuntu 24.04.4 LTS (Wayland). Other versions probably work as long as GLFW's `glfwSetKeyCallback` signature hasn't changed.

I licensed this as MIT just in case, but honestly this was 100% written by Claude with no input whatsoever from me, so it's debatable whether me putting a license on it means anything at all.

## The problem

If you've remapped CapsLock to Escape in your desktop environment (via GNOME Tweaks, `setxkbmap`, or a Wayland compositor config), you'll find Minecraft ignores it. Pressing CapsLock still acts as CapsLock inside the game.

This happens because Minecraft uses [GLFW](https://www.glfw.org/), which reads **physical XKB key names** rather than the logical key your OS reports. No amount of desktop-level remapping will affect it — GLFW sees the hardware scancode and maps it to `GLFW_KEY_CAPS_LOCK` regardless of what your compositor thinks that key should be.

## The solution

This Java agent patches Minecraft's copy of GLFW at load time using the [Java Instrumentation API](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html) and the `java.lang.classfile` API (Java 24+). It wraps `glfwSetKeyCallback` so that any key event with keycode `GLFW_KEY_CAPS_LOCK` (280) is reported to Minecraft as `GLFW_KEY_ESCAPE` (256), and vice versa. No GLFW source modification, no native code, no mod loader.

## Requirements

- Linux (tested on Ubuntu 24.04.4 LTS, Wayland)
- Minecraft installed via the official launcher (so `~/.minecraft/libraries/` exists)
- Minecraft's own bundled JDK — `java-runtime-epsilon` — will be used automatically

## Build

```sh
git clone https://github.com/iamjackg/minecraft-remap-escape.git
cd minecraft-remap-escape
chmod +x build.sh
./build.sh
```

This produces `keyremap-agent.jar` in the project directory.

`build.sh` takes no arguments and needs no LWJGL jars (it compiles against small stubs in `src-stubs/`). It uses Minecraft's bundled JDK if it is Java 24+, otherwise a system JDK 24+.

## Usage

### Official Minecraft Launcher

1. Open the **Minecraft Launcher**.
2. Go to **Installations**, find your profile, and click the **⋮** menu → **Edit**.
3. Click **More Options** to expand the JVM arguments field.
4. Add the following at the **start** of the JVM arguments (before `-Xmx` or anything else), replacing the path with wherever you cloned this repo:

   ```
   -javaagent:/home/YOU/minecraft-remap-escape/keyremap-agent.jar
   ```

   The full JVM arguments field will look something like:

   ```
   -javaagent:/home/YOU/minecraft-remap-escape/keyremap-agent.jar -Xmx2G -XX:+UnlockExperimentalVMOptions ...
   ```

5. Click **Save** and launch the game.

To verify it's working, check the game log for:

```
[KeyRemapAgent] Active: CapsLock <-> Escape swap for GLFW
[KeyRemapAgent] Patched GLFW.glfwSetKeyCallback
```

(or press Caps Lock)

### Prism Launcher / MultiMC

In your instance settings, go to **Settings → Java → JVM arguments** and add the `-javaagent:` flag there.

## How it works

The agent uses the `java.lang.classfile` API (preview in Java 22-23, stable in Java 24) to rewrite the bytecode of `org.lwjgl.glfw.GLFW` the moment Minecraft loads it. Specifically, it injects a call at the top of `glfwSetKeyCallback` that wraps the supplied callback in a lambda which swaps the CapsLock and Escape keycodes before forwarding events. The rest of GLFW is untouched.

## License

MIT — see [LICENSE](LICENSE).


## Minecraft 26.3+ (SDL3)

Minecraft 26.3 replaced GLFW with SDL3. SDL3 reports the *physical* key as the
event's `scancode`; an xkb/desktop remap only changes the `keycode`, so the
swap never reached the game. The agent now patches LWJGL's `org.lwjgl.sdl`
event functions (`nSDL_PollEvent`, `nSDL_WaitEvent`, `nSDL_WaitEventTimeout`,
`nSDL_PeepEvents`) and swaps scancodes 57 (CapsLock) and 41 (Escape) in key
events.

- One jar supports both: SDL3 (Minecraft 26.3+) and GLFW (<= 26.2). `./build.sh` needs
  only a Java 24+ JDK; no LWJGL jars.
- Optional agent argument: `-javaagent:keyremap-agent.jar=debug` logs the first swaps.
- On startup the log should show `[KeyRemapAgent] Patched org.lwjgl.sdl.SDLEvents.nSDL_...`
  lines. If none appear, the LWJGL class/method names differ in your build.
