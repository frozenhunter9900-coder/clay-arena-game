package com.clayarena.client;

import com.clayarena.GodWand;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;


/**
 * A God Wand spell in the arena: the mod draws it full size in a world of its own, and that world is shown shrunk around the
 * caster (GodWandPurpleMixin). The barrier is GodBarrier, the breaking field GodRubble.
 */
public final class GodWandFx {
    private GodWandFx() {}

    private static boolean on, big;
    private static int caster = -1, left, spell;
    private static Vec3 fixed = Vec3.ZERO;
    private static double scale = 1;

    static void init() {
        NeoForge.EVENT_BUS.addListener(GodWandFx::onTick);
        GodTv.init();
    }

    public static void show(GodWand.Show p) {
        Vec3 at = new Vec3(p.x(), p.y(), p.z());
        switch (p.kind()) {
            case GodWand.CHARGING, GodWand.FIXED -> {
                on = true;
                big = p.b() > 0;
                spell = (int) p.b();
                left = 1000;
                caster = p.kind() == GodWand.CHARGING ? p.entity() : -1;
                fixed = at;
                scale = p.a();
            }
            case GodWand.BLAST -> {
                blast = at;
                wide = p.a();
                grows = Math.max(1, p.b());
                since = mc().level == null ? 0 : mc().level.getGameTime();
            }
            default -> {
                on = big = false;
                blast = null;
                gone();
            }
        }
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static Vec3 blast;
    private static double wide, grows;
    private static long since;

    /** How much of the fight shows through the two big spells, 0 to 1, from every seat and on the TVs: at 20% size they cover the whole field. */
    public static float veil() {
        if (!big()) return inside();
        var cfg = com.clayarena.ClayArena.config();
        if (spell > 3 && spell != 6) return cfg == null ? 0 : (float) Math.max(0, Math.min(0.95, cfg.godSeeThrough * 0.5)); // these are shapes, not a glow over everything
        return Math.max(inside(), cfg == null ? 0 : (float) Math.max(0, Math.min(0.95, cfg.godSeeThrough)));
    }

    /** Somebody who watches from inside the blast would only see white: this much of the picture stays as it is, 0 to 1. */
    public static float inside() {
        if (!on || blast == null || mc().level == null) return 0;
        Vec3 eye = GodTv.eye(mc().gameRenderer.getMainCamera().getPosition());
        double r = wide * Math.min(1, (mc().level.getGameTime() - since + 5) / grows), far = eye.subtract(blast).horizontalDistance();
        double s = net.minecraft.util.Mth.clamp((1.45 * r - far) / (0.45 * r), 0, 1);
        return (float) (0.75 * s * s * (3 - 2 * s));
    }

    /** How hard the spell pushes at the shield, 0 to 1: it builds up, and the blast pushes hardest. */
    static float strain() {
        if (!on) return 0;
        if (!big) return 0.25f;
        if (blast == null || mc().level == null) return 0.35f;
        double t = mc().level.getGameTime() - since;
        return 0.35f + 0.65f * (float) Math.max(0, Math.min(1, Math.min(t / grows, (grows + 300 - t) / 60)));
    }

    public static boolean active() { return on; }

    /** This one of the big spells is on (its number, as in /arena god). */
    public static boolean is(int number) { return on && big && spell == number; }

    /** This spot of the full-size world lies on the field, inside the shield. */
    public static boolean onField(double x, double z) { return GodBarrier.inside(real(new Vec3(x, floor(), z))); }

    /** The screen effects of the gate, the swords and the ice that shake or tear the picture stay off. */
    public static void calm() {
        try {
            if (shakes == null) {
                Class<?> c = Class.forName("net.godwand.client.GatePostFx");
                var f = new java.lang.reflect.Field[4];
                String[] n = {"blur", "aberration", "glitch", "shatter"};
                for (int i = 0; i < n.length; i++) (f[i] = c.getDeclaredField(n[i])).setAccessible(true);
                shakes = f;
            }
            for (var f : shakes) f.setFloat(null, 0);
        } catch (ReflectiveOperationException | RuntimeException x) {
            shakes = new java.lang.reflect.Field[0];
        }
    }

    private static java.lang.reflect.Field[] shakes;

    /** What a spell leaves lying about would now be drawn at full size: the mod forgets it. */
    private static void gone() {
        if (spell < 4) return;
        String[] who = switch (spell) {
            case 4 -> new String[]{"SwordRainRenderer"};
            case 5 -> new String[]{"SilentGateRenderer"};
            case 6 -> new String[]{"SupernovaAccretionRenderer", "SupernovaSoundscape"};
            default -> new String[]{"IceDomainCinematic", "IceDomainRenderer"};
        };
        if (spell == 6) try { // called off early the black hole would stay; its own reset would load the shaders again
            var f = Class.forName("net.godwand.client.GodWandPostFxManager").getDeclaredField("active");
            f.setAccessible(true);
            f.setBoolean(null, false);
        } catch (ReflectiveOperationException | RuntimeException x) {
            com.clayarena.ClayArena.LOGGER.warn("Clay Arena: could not clear the black hole", x);
        }
        spell = 0;
        for (String s : who) try {
            Class.forName("net.godwand.client." + s).getMethod("reset").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException x) {
            com.clayarena.ClayArena.LOGGER.warn("Clay Arena: could not clear {}", s, x);
        }
    }

    /** One of the big spells (2 and up) is on, not Purple. */
    public static boolean big() { return on && big; }

    /** The ground the spell stands on. */
    public static double floor() { return pivot().y; }

    /** Draws at the arena's size: goes with {@link #eye}. */
    public static com.mojang.blaze3d.vertex.PoseStack small(com.mojang.blaze3d.vertex.PoseStack pose) {
        if (!big()) return pose;
        var p = new com.mojang.blaze3d.vertex.PoseStack();
        p.last().pose().set(pose.last().pose()).scale((float) scale);
        p.last().normal().set(pose.last().normal());
        return p;
    }

    public static double scale() { return scale; }

    private static Vec3 pivot() {
        Minecraft mc = Minecraft.getInstance();
        Entity e = caster < 0 || mc.level == null ? null : mc.level.getEntity(caster);
        if (e == null) return fixed;
        float part = mc.getTimer().getGameTimeDeltaPartialTick(false);
        return big ? e.getPosition(part) : e.getEyePosition(part);
    }

    /** Where the camera stands in the spell's full-size world. */
    public static Vec3 eye(Vec3 cam) {
        if (!on) return cam;
        Vec3 p = pivot();
        return p.add(cam.subtract(p).scale(1 / scale));
    }

    /** A spot of the spell's full-size world, in the arena. */
    public static Vec3 real(Vec3 v) {
        if (!on || v == null) return v;
        Vec3 p = pivot();
        return p.add(v.subtract(p).scale(scale));
    }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) on = false;
        if (!on || mc.isPaused() || --left > 0) return;
        on = big = false; // the server never said it is over
        gone();
    }
}
