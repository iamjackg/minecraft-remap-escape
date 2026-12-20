import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.classfile.*;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.*;
import java.security.ProtectionDomain;
import org.lwjgl.glfw.GLFWKeyCallbackI;
import org.lwjgl.system.MemoryUtil;

/**
 * Swaps CapsLock and Escape for Minecraft 26.3+ (SDL3 backend).
 *
 * SDL3 reports the *physical* key as event.key.scancode. A desktop-level xkb
 * remap only changes event.key.key (the keycode), and Minecraft 26.3 binds
 * keys by scancode, so the remap never reaches the game. This agent patches
 * LWJGL's SDL event functions so key events come back with CapsLock and
 * Escape scancodes exchanged.
 *
 * Agent argument (optional): "debug" logs the first few swaps.
 *
 * (Legacy GLFW builds, Minecraft <= 26.2, are still handled.)
 */
public class KeyRemapAgent {

    // SDL3 values
    private static final int SDL_EVENT_KEY_DOWN = 0x300;
    private static final int SDL_EVENT_KEY_UP   = 0x301;
    private static final int SC_ESCAPE   = 41;
    private static final int SC_CAPSLOCK = 57;

    // SDL_KeyboardEvent layout: type(4) reserved(4) timestamp(8) windowID(4)
    // which(4) scancode(4) key(4) mod(2) raw(2) down(1) repeat(1)
    private static final int OFF_TYPE     = 0;
    private static final int OFF_SCANCODE = 24;
    private static final int SDL_EVENT_SIZE = 128;

    private static final int SDL_GETEVENT = 2;

    private static boolean debug = false;
    private static int debugLeft = 20;

    public static void premain(String args, Instrumentation inst) {
        if (args != null) {
            for (String a : args.split(",")) {
                switch (a.trim()) {
                    case "debug"   -> debug = true;
                    default -> {}
                }
            }
        }
        System.out.println("[KeyRemapAgent] Active: CapsLock <-> Escape swap"
                + " (SDL3 scancodes, GLFW legacy)");
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String className,
                                    Class<?> cls, ProtectionDomain pd, byte[] bytes) {
                if (className == null) return null;
                try {
                    if (className.startsWith("org/lwjgl/sdl/")) {
                        return transformSDL(className, bytes);
                    }
                    if ("org/lwjgl/glfw/GLFW".equals(className)) {
                        return LegacyGlfw.transform(bytes);
                    }
                } catch (Throwable e) {
                    System.err.println("[KeyRemapAgent] Patch of " + className
                            + " failed, running unpatched: " + e);
                }
                return null;
            }
        });
    }

    // ------------------------------------------------------------------
    // Runtime helpers, called from the patched LWJGL methods
    // ------------------------------------------------------------------

    /** After nSDL_PollEvent / nSDL_WaitEvent / nSDL_WaitEventTimeout return. */
    public static void afterEvent(boolean gotEvent, long eventPtr) {
        if (gotEvent && eventPtr != 0L) fixEvent(eventPtr);
    }

    /** After nSDL_PeepEvents(events, numevents, action, ...) return. */
    public static void afterPeep(int count, long eventsPtr, int action) {
        if (count <= 0 || eventsPtr == 0L || action != SDL_GETEVENT && action != 1 /* PEEK */) return;
        for (int i = 0; i < count; i++) fixEvent(eventsPtr + (long) i * SDL_EVENT_SIZE);
    }

    private static void fixEvent(long ev) {
        int type = MemoryUtil.memGetInt(ev + OFF_TYPE);
        if (type != SDL_EVENT_KEY_DOWN && type != SDL_EVENT_KEY_UP) return;
        int sc = MemoryUtil.memGetInt(ev + OFF_SCANCODE);
        int newSc = sc == SC_ESCAPE ? SC_CAPSLOCK : sc == SC_CAPSLOCK ? SC_ESCAPE : sc;
        if (newSc == sc) return;
        MemoryUtil.memPutInt(ev + OFF_SCANCODE, newSc);
        if (debug && debugLeft-- > 0) {
            System.out.println("[KeyRemapAgent] scancode " + sc + " -> " + newSc);
        }
    }

    // ------------------------------------------------------------------
    // SDL3 bytecode patch
    // ------------------------------------------------------------------

    private static byte[] transformSDL(String className, byte[] bytes) {
        var CD_Agent = ClassDesc.of("KeyRemapAgent");
        var afterEventType = MethodTypeDesc.ofDescriptor("(ZJ)V");
        var afterPeepType  = MethodTypeDesc.ofDescriptor("(IJI)V");

        var cf = ClassFile.of(ClassFile.StackMapsOption.GENERATE_STACK_MAPS);
        var cm = cf.parse(bytes);

        // Only the low-level n* entry points: each wraps exactly one native call,
        // so patching only these guarantees no event is swapped twice.
        boolean any = cm.methods().stream().anyMatch(m -> kind(m) != 0);
        if (!any) return null;

        return cf.transformClass(cm, (clb, cle) -> {
            if (cle instanceof MethodModel mm && kind(mm) != 0 && mm.code().isPresent()) {
                final int k = kind(mm);
                clb.transformMethod(mm, MethodTransform.transformingCode((cb, ce) -> {
                    if (ce instanceof ReturnInstruction ri && ri.opcode() == Opcode.IRETURN) {
                        if (k == 1) {            // (J...)Z : event pointer is arg 0
                            cb.dup().lload(0).invokestatic(CD_Agent, "afterEvent", afterEventType);
                        } else {                 // (JII...)I : events, numevents, action
                            cb.dup().lload(0).iload(3).invokestatic(CD_Agent, "afterPeep", afterPeepType);
                        }
                    }
                    cb.with(ce);
                }));
                System.out.println("[KeyRemapAgent] Patched " + className.replace('/', '.')
                        + "." + mm.methodName().stringValue());
            } else {
                clb.with(cle);
            }
        });
    }

    /** 1 = poll/wait style (long event, ...)boolean; 2 = peep style; 0 = leave alone. */
    private static int kind(MethodModel mm) {
        String n = mm.methodName().stringValue();
        String d = mm.methodType().stringValue();
        boolean isStatic = (mm.flags().flagsMask() & ClassFile.ACC_STATIC) != 0;
        if (!isStatic) return 0;
        switch (n) {
            case "nSDL_PollEvent":
            case "nSDL_WaitEvent":
            case "nSDL_WaitEventTimeout":
                return d.startsWith("(J") && d.endsWith(")Z") ? 1 : 0;
            case "nSDL_PeepEvents":
                // (long events, int numevents, int action, int minType, int maxType)int
                return d.startsWith("(JII") && d.endsWith(")I") ? 2 : 0;
            default:
                return 0;
        }
    }

    // ------------------------------------------------------------------
    // Legacy GLFW support (Minecraft <= 26.2)
    //
    // A nested class so it is only loaded (and its GLFW types only resolved)
    // when Minecraft actually loads org.lwjgl.glfw.GLFW. On 26.3+ it never is.
    // ------------------------------------------------------------------
    public static final class LegacyGlfw {
        static byte[] transform(byte[] bytes) {
            var CD_Agent    = ClassDesc.of("KeyRemapAgent$LegacyGlfw");
            var CD_Callback = ClassDesc.of("org.lwjgl.glfw.GLFWKeyCallbackI");
            var wrapType    = MethodTypeDesc.of(CD_Callback, CD_Callback);
            var cf = ClassFile.of(ClassFile.StackMapsOption.GENERATE_STACK_MAPS);
            var cm = cf.parse(bytes);
            byte[] r = cf.transformClass(cm, ClassTransform.transformingMethodBodies(
                mm -> mm.methodName().equalsString("glfwSetKeyCallback"),
                CodeTransform.ofStateful(() -> {
                    var once = new boolean[]{ false };
                    return (cb, ce) -> {
                        if (!once[0]) {
                            once[0] = true;
                            // `long window` occupies slots 0-1, so cbfun is at slot 2.
                            cb.aload(2).invokestatic(CD_Agent, "wrapCallback", wrapType).astore(2);
                        }
                        cb.with(ce);
                    };
                })));
            System.out.println("[KeyRemapAgent] Patched GLFW.glfwSetKeyCallback");
            return r;
        }

        // Invoked by the patched glfwSetKeyCallback to wrap the registered callback.
        public static GLFWKeyCallbackI wrapCallback(GLFWKeyCallbackI cbfun) {
            if (cbfun == null) return null;
            return (window, key, scancode, action, mods) -> {
                int remapped = key == 280 ? 256 : key == 256 ? 280 : key;
                cbfun.invoke(window, remapped, scancode, action, mods);
            };
        }
    }
}
