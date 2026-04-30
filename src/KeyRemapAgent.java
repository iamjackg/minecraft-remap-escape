import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.classfile.*;
import java.lang.constant.*;
import java.security.ProtectionDomain;
import org.lwjgl.glfw.GLFWKeyCallbackI;

public class KeyRemapAgent {

    private static final int GLFW_KEY_ESCAPE    = 256;
    private static final int GLFW_KEY_CAPS_LOCK = 280;

    public static void premain(String args, Instrumentation inst) {
        System.out.println("[KeyRemapAgent] Active: CapsLock <-> Escape swap for GLFW");
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String className,
                                    Class<?> cls, ProtectionDomain pd, byte[] bytes) {
                if (!"org/lwjgl/glfw/GLFW".equals(className)) return null;
                try {
                    byte[] result = transformGLFW(bytes);
                    System.out.println("[KeyRemapAgent] Patched GLFW.glfwSetKeyCallback");
                    return result;
                } catch (Exception e) {
                    System.err.println("[KeyRemapAgent] Patch failed, running unpatched: " + e);
                    return null;
                }
            }
        });
    }

    // Invoked by the patched glfwSetKeyCallback to wrap the registered callback.
    public static GLFWKeyCallbackI wrapCallback(GLFWKeyCallbackI cbfun) {
        if (cbfun == null) return null;
        return (window, key, scancode, action, mods) -> {
            final int remapped = switch (key) {
                case GLFW_KEY_CAPS_LOCK -> GLFW_KEY_ESCAPE;
                case GLFW_KEY_ESCAPE    -> GLFW_KEY_CAPS_LOCK;
                default                -> key;
            };
            cbfun.invoke(window, remapped, scancode, action, mods);
        };
    }

    private static byte[] transformGLFW(byte[] bytes) {
        var CD_Agent    = ClassDesc.of("KeyRemapAgent");
        var CD_Callback = ClassDesc.of("org.lwjgl.glfw.GLFWKeyCallbackI");
        var wrapType    = MethodTypeDesc.of(CD_Callback, CD_Callback);

        var cf = ClassFile.of(ClassFile.StackMapsOption.GENERATE_STACK_MAPS);
        var cm = cf.parse(bytes);

        // transformingMethodBodies applies the CodeTransform to matching methods' bodies.
        // ofStateful creates a fresh CodeTransform (with its own `once` flag) per method.
        return cf.transformClass(cm, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("glfwSetKeyCallback"),
            CodeTransform.ofStateful(() -> {
                var once = new boolean[]{ false };
                return (cb, ce) -> {
                    if (!once[0]) {
                        once[0] = true;
                        // Inject before the first instruction:
                        //   cbfun = KeyRemapAgent.wrapCallback(cbfun);
                        // `long window` occupies slots 0-1, so cbfun is at slot 2.
                        cb.aload(2)
                          .invokestatic(CD_Agent, "wrapCallback", wrapType)
                          .astore(2);
                    }
                    cb.with(ce);
                };
            })
        ));
    }
}
