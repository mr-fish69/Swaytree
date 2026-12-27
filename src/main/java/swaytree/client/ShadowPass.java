package swaytree.client;

import java.lang.reflect.Method;

/** Whether Iris is drawing a shadow map right now. Always false without Iris. */
final class ShadowPass {
    private static final Object API;
    private static final Method CHECK;

    static {
        Object api = null;
        Method check = null;
        try {
            Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            api = type.getMethod("getInstance").invoke(null);
            check = type.getMethod("isRenderingShadowPass");
        } catch (ReflectiveOperationException | LinkageError e) {
            api = null;
        }
        API = api;
        CHECK = check;
    }

    private ShadowPass() {}

    static boolean active() {
        if (API == null) {
            return false;
        }
        try {
            return (Boolean) CHECK.invoke(API);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }
}
