package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The arena's own particle: always full bright, moves by its own speed (its updraft is built in) and the impact blast.
 * Made only on the client, so nothing has to be registered. With a stretch it is a streak lying along its flight.
 */
final class FxParticle extends TextureSheetParticle {
    /** Adds light to what is behind it. The blend mode is put back after the particles (AuraFx.init). */
    static final ParticleRenderType GLOW = new ParticleRenderType() {
        @Override
        public BufferBuilder begin(Tesselator tess, TextureManager textures) {
            RenderSystem.depthMask(false);
            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_PARTICLES);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(com.mojang.blaze3d.platform.GlStateManager.SourceFactor.SRC_ALPHA, com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE);
            return tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        }

        @Override
        public String toString() { return "CLAYARENA_GLOW"; }
    };

    private final boolean glow;
    private final float size, opacity;
    private float stretch, grow, inward, drag = 0.96f, fall, spin;
    private double axisX, axisZ;
    private float far;
    private double fromX, fromY, fromZ;
    /** Impact particles go away at once when the effect is switched off. */
    private int impact = -1;

    FxParticle(ClientLevel level, String sprite, double x, double y, double z, double vx, double vy, double vz, float size, int life, int rgb, float opacity, boolean glow) {
        super(level, x, y, z);
        this.glow = glow;
        this.size = size;
        this.opacity = opacity;
        xd = vx;
        yd = vy;
        zd = vz;
        lifetime = Math.max(2, life);
        hasPhysics = false;
        setColor((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f);
        setSprite(sprite(sprite));
    }

    private static TextureAtlasSprite sprite(String name) {
        return ((TextureAtlas) Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES))
                .getSprite(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, name));
    }

    /** Drawn as a streak this many times as long as wide. */
    FxParticle streak(float times) { stretch = times; return this; }

    /** Its size at the end of its life, as a share of the size at the start. */
    FxParticle grow(float g) { grow = g - 1; return this; }

    /** Drawn towards this axis as it rises (share of the way per tick), like the tip of a flame. */
    FxParticle flame(double ax, double az, float pull) { axisX = ax; axisZ = az; inward = pull; return this; }

    FxParticle motion(float drag, float fall) { this.drag = drag; this.fall = fall; return this; }

    FxParticle spin(float perTick, float start) { spin = perTick; roll = oRoll = start; return this; }

    FxParticle impact(int run) { impact = run; return this; }

    /**
     * From far away the soldiers are tiny in the picture: there the bits are drawn bigger (by the distance to this power) and further
     * apart, so the blast still reads. Every picture does so for its own camera and zoom; close up they never cover the fighters.
     */
    FxParticle far(float power) {
        far = power;
        fromX = x;
        fromY = y;
        fromZ = z;
        return this;
    }

    void add() {
        if (impact >= 0) tick(); // flying from the first frame, also while time nearly stands still
        Minecraft.getInstance().particleEngine.add(this);
    }

    @Override
    public void tick() {
        xo = x;
        yo = y;
        zo = z;
        oRoll = roll;
        if (age++ >= lifetime || (impact >= 0 && impact != ImpactFx.run)) {
            remove();
            return;
        }
        roll += spin;
        yd -= fall;
        double px = xd, pz = zd;
        if (inward > 0) {
            px += (axisX - x) * inward;
            pz += (axisZ - z) * inward;
        }
        move(px, yd, pz);
        xd *= drag;
        yd *= drag;
        zd *= drag;
    }

    @Override
    public void render(VertexConsumer buf, Camera cam, float pt) {
        float t = Math.min(1, (age + pt) / lifetime);
        float a = opacity * (impact >= 0 ? 1 : Math.min(1, t * 6)) * (1 - t * t);
        if (a <= 0.004f) return;
        float s = size * (1 + grow * t);
        Vec3 c = cam.getPosition();
        double wx = Mth.lerp(pt, xo, x), wy = Mth.lerp(pt, yo, y), wz = Mth.lerp(pt, zo, z);
        if (far > 0) {
            double away = Math.sqrt(c.distanceToSqr(fromX, fromY, fromZ)) * 1.43 / Math.max(0.1, RenderSystem.getProjectionMatrix().m11()); // 1.43: a player's normal view
            double k = Mth.clamp(away / 2.5, 1, 3.5), wide = Math.sqrt(k);
            wx = fromX + (wx - fromX) * wide;
            wy = fromY + (wy - fromY) * wide;
            wz = fromZ + (wz - fromZ) * wide;
            s *= (float) Math.pow(k, far);
        }
        float px = (float) (wx - c.x), py = (float) (wy - c.y), pz = (float) (wz - c.z);
        Vector3f right, up;
        if (stretch > 0) {
            up = new Vector3f((float) (x - xo), (float) (y - yo), (float) (z - zo));
            if (up.lengthSquared() < 1e-9f) up.set((float) xd, (float) yd, (float) zd);
            if (up.lengthSquared() < 1e-9f) return;
            up.normalize();
            right = new Vector3f(px, py, pz).cross(up); // this way round, or it faces away and is not drawn
            if (right.lengthSquared() < 1e-9f) return;
            right.normalize(s);
            up.mul(s * stretch);
        } else {
            Quaternionf q = new Quaternionf(cam.rotation());
            float r = Mth.lerp(pt, oRoll, roll);
            if (r != 0) q.rotateZ(r);
            right = q.transform(new Vector3f(s, 0, 0));
            up = q.transform(new Vector3f(0, s, 0));
        }
        corner(buf, px, py, pz, right, up, 1, -1, getU1(), getV1(), a);
        corner(buf, px, py, pz, right, up, 1, 1, getU1(), getV0(), a);
        corner(buf, px, py, pz, right, up, -1, 1, getU0(), getV0(), a);
        corner(buf, px, py, pz, right, up, -1, -1, getU0(), getV1(), a);
    }

    private void corner(VertexConsumer buf, float x, float y, float z, Vector3f r, Vector3f u, int i, int j, float tu, float tv, float a) {
        buf.addVertex(x + r.x * i + u.x * j, y + r.y * i + u.y * j, z + r.z * i + u.z * j).setUv(tu, tv).setColor(rCol, gCol, bCol, a).setLight(0xF000F0);
    }

    @Override
    public AABB getRenderBoundingBox(float pt) {
        double r = size * (1 + Math.max(0, grow)) * Math.max(1, stretch);
        if (far > 0) { // anywhere between close up and far away
            r *= 3.5;
            return new AABB(x, y, z, fromX + (x - fromX) * 1.9, fromY + (y - fromY) * 1.9, fromZ + (z - fromZ) * 1.9).inflate(r);
        }
        return new AABB(x - r, y - r, z - r, x + r, y + r, z + r);
    }

    @Override
    public ParticleRenderType getRenderType() { return glow ? GLOW : ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT; }
}
