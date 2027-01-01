package com.clayarena.client;

import net.minecraft.client.multiplayer.ClientLevel;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * The wind that clears debris off the field (pieces piled up where a block broke). It blows where Living Wind
 * blows, but never dies down; without that mod its direction turns slowly by itself.
 */
public final class Breeze {
    private Breeze() {}

    private static MethodHandle degrees, strength;
    /** Blocks a second. */
    private static volatile double x, z;

    static void init() {
        try {
            Class<?> api = Class.forName("com.macatmovie.livingwind.api.ClientWindApi");
            var type = MethodType.methodType(float.class);
            strength = MethodHandles.publicLookup().findStatic(api, "globalStrength", type);
            degrees = MethodHandles.publicLookup().findStatic(api, "directionDegrees", type);
        } catch (ReflectiveOperationException | LinkageError ignored) { }
    }

    /** Once a client tick. */
    static void tick(ClientLevel level) {
        double turn = level.getGameTime() * 0.03, hard = 0.5;
        if (degrees != null) try {
            hard = (float) strength.invokeExact();
            turn = (float) degrees.invokeExact();
        } catch (Throwable t) {
            degrees = null;
        }
        double speed = 5 + 4 * Math.max(0, Math.min(1, hard)), a = Math.toRadians(turn); // Minecraft's degrees: 0 = south, 90 = west
        x = -Math.sin(a) * speed;
        z = Math.cos(a) * speed;
    }

    public static double x() { return x; }

    public static double z() { return z; }
}
