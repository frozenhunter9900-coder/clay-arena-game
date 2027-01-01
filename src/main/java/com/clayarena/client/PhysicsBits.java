package com.clayarena.client;

import net.diebuddies.config.ConfigClient;
import net.diebuddies.minecraft.ParticleSpawner;
import net.diebuddies.physics.IRigidBody;
import net.diebuddies.physics.Model;
import net.diebuddies.physics.PhysicsEntity;
import net.diebuddies.physics.PhysicsMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import physx.common.PxVec3;
import physx.physics.PxRigidDynamic;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** The only class that touches the Physics Mod (Shatter loads it only if that mod is there): small solid blocks. */
final class PhysicsBits {
    private PhysicsBits() {}

    private static final int MOST = 400;
    private static final List<PhysicsEntity> BITS = new ArrayList<>();
    /** The Physics Mod's own speed setting while slow motion runs, else NaN. */
    private static float normal = Float.NaN;

    /** The Physics Mod runs on real time; while the game is in slow motion and blocks fly, it slows down with it. */
    static void pace() {
        ClientLevel level = Minecraft.getInstance().level;
        BITS.removeIf(b -> b.time <= 0);
        float rate = level == null ? 20 : level.tickRateManager().tickrate();
        if (rate < 20 && (!BITS.isEmpty() || PhysicsMod.getInstance(level).physicsWorld.getRagdolls().size() > 0)) {
            if (Float.isNaN(normal)) normal = ConfigClient.playbackSpeed;
            ConfigClient.playbackSpeed = normal * rate / 20;
        } else if (!Float.isNaN(normal)) {
            ConfigClient.playbackSpeed = normal;
            normal = Float.NaN;
        }
    }

    /** Every loose piece on the field, the Physics Mod's own too, and how many ticks it has been there. */
    private static Map<IRigidBody, Integer> loose = new IdentityHashMap<>();
    private static final int BURST = 6, LIMIT = 450;

    private record Push(PxRigidDynamic body, IRigidBody of, float x, float z, float up, float grip) {}

    /** Once a client tick: pieces fly out of the hole, then the wind takes them away over the field, and they are gone soon. */
    static void wind(ClientLevel level) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        var world = PhysicsMod.getInstance(level).physicsWorld;
        Map<IRigidBody, Integer> now = new IdentityHashMap<>();
        List<Push> pushes = new ArrayList<>();
        int extra = -LIMIT;
        for (IRigidBody b : world.getBodies()) if (piece(b)) extra++;
        for (IRigidBody b : world.getBodies()) {
            if (!piece(b)) continue;
            PhysicsEntity e = b.getEntity();
            int age = loose.getOrDefault(b, -1) + 1;
            now.put(b, age);
            if (age == 0) e.time = Math.min(e.time, 2.5f + 1.5f * r.nextFloat());
            if (extra-- > 0) e.time = Math.min(e.time, 0.2f); // the oldest go first
            if (age < BURST || !(b.getRigidBody() instanceof PxRigidDynamic d)) continue;
            // each its own way within the wind, so they spread out instead of moving as one heap
            int own = System.identityHashCode(b);
            double turn = ((own & 255) / 255.0 - 0.5) * 1.3, speed = 0.7 + 0.6 * (own >> 8 & 255) / 255.0, c = Math.cos(turn) * speed, s = Math.sin(turn) * speed;
            var at = e.getTransformation();
            double wx = Breeze.x() + 20 * LocalWind.gust(at.m30(), at.m31(), at.m32(), 0), wz = Breeze.z() + 20 * LocalWind.gust(at.m30(), at.m31(), at.m32(), 1);
            float up = r.nextInt(12) == 0 ? 2 + 3 * r.nextFloat() : 0; // gusts lift them, so they tumble on over edges
            pushes.add(new Push(d, b, (float) (wx * c - wz * s), (float) (wx * s + wz * c), up, 0.22f * Math.min(1, (age - BURST + 1) / 8f)));
        }
        loose = now;
        if (pushes.isEmpty()) return;
        world.queue(() -> {
            for (Push p : pushes) {
                if (p.of.isDestroyed()) continue;
                PxVec3 v = p.body.getLinearVelocity();
                float vx = v.getX(), vy = v.getY(), vz = v.getZ();
                try (MemoryStack mem = MemoryStack.stackPush()) {
                    p.body.setLinearVelocity(PxVec3.createAt(mem, MemoryStack::nmalloc, vx + (p.x - vx) * p.grip, Math.max(vy, p.up), vz + (p.z - vz) * p.grip));
                }
            }
        });
    }

    /** Chips of blocks and clay; soldiers' bodies and dropped things stay where they are. */
    private static boolean piece(IRigidBody b) {
        return b.getEntity() != null && b.getEntity().type == PhysicsEntity.Type.PARTICLE && !b.isDestroyed() && !b.isKinematicOrFrozen();
    }

    static void clear() {
        for (PhysicsEntity b : BITS) b.time = 0;
        BITS.clear();
        pace();
    }

    /** The Physics Mod itself turns this soldier into a ragdoll when it dies. */
    static boolean ragdolls(net.minecraft.world.entity.LivingEntity e) {
        var s = net.diebuddies.config.ConfigMobs.getMobSetting(e);
        return s != null && s.getType() != net.diebuddies.physics.settings.mobs.MobPhysicsType.OFF;
    }

    /** One block of this size as the Physics Mod's crumbled voxels around (x, y, z), thrown along (dx, dz) at so many blocks a second. */
    static void crumble(ClientLevel level, BlockState state, double x, double y, double z, double size, double dx, double dz, double speed) {
        TextureAtlasSprite sprite = ParticleSpawner.getBlockParticleSprite(state);
        if (sprite == null || PhysicsMod.brokenBlocksLittleVoxel.isEmpty()) return;
        int texture = Minecraft.getInstance().getTextureManager().getTexture(sprite.atlasLocation()).getId();
        var world = PhysicsMod.getInstance(level).physicsWorld;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int kind = r.nextInt(PhysicsMod.brokenBlocksLittleVoxel.size());
        var looks = PhysicsMod.brokenBlocksLittleVoxel.get(kind);
        var solids = PhysicsMod.brokenBlocksLittleVoxelPhysics.get(kind);
        float u0 = sprite.getU0(), v0 = sprite.getV0();
        for (int i = 0; i < looks.size() && BITS.size() < MOST; i++) {
            var mesh = looks.get(i);
            if (mesh.indices.isEmpty()) continue;
            PhysicsEntity bit = new PhysicsEntity(PhysicsEntity.Type.PARTICLE, null);
            // the Physics Mod adds the piece's place in a full-size block itself; ours is a smaller block
            double ox = mesh.offset.x * size, oy = mesh.offset.y * size, oz = mesh.offset.z * size;
            bit.getTransformation().translation(x + ox - mesh.offset.x, y + oy - mesh.offset.y, z + oz - mesh.offset.z);
            bit.getOldTransformation().set(bit.getTransformation());
            bit.scale = (float) size;
            bit.physicsGroup = 16;
            bit.physicsMask = 19;
            if (i % 4 == 0) bit.sound = state.getSoundType();
            Model m = bit.models.get(0);
            m.texture = sprite;
            m.textureID = texture;
            m.textureMatrix = new Matrix4f().translate(u0, v0, 0).scale(sprite.getU1() - u0, sprite.getV1() - v0, 0);
            List<IRigidBody> made = new ArrayList<>();
            world.addBlockParticle(List.of(mesh), bit, i < solids.size() ? List.of(solids.get(i)) : null, made, false);
            for (IRigidBody body : made) {
                PhysicsEntity piece = body.getEntity();
                piece.models.get(0).textureMatrix = m.textureMatrix;
                piece.time = 5 + 4 * r.nextFloat();
                BITS.add(piece);
                double push = speed * (0.35 + 0.9 * r.nextDouble());
                float vx = (float) (dx * push + ox * 6 + r.nextGaussian() * 0.6), vy = (float) (oy * 6 + speed * 0.5 * r.nextDouble()), vz = (float) (dz * push + oz * 6 + r.nextGaussian() * 0.6);
                float sx = (r.nextFloat() - 0.5f) * 20, sy = (r.nextFloat() - 0.5f) * 20, sz = (r.nextFloat() - 0.5f) * 20;
                world.queue(() -> {
                    if (!(body.getRigidBody() instanceof PxRigidDynamic d1)) return;
                    try (MemoryStack mem = MemoryStack.stackPush()) {
                        d1.setLinearVelocity(PxVec3.createAt(mem, MemoryStack::nmalloc, vx, vy, vz));
                        d1.setAngularVelocity(PxVec3.createAt(mem, MemoryStack::nmalloc, sx, sy, sz));
                    }
                });
            }
        }
    }

    /** One body part as a box of nx * ny * nz blocks around (x, y, z), blown along (dx, dz). h = the soldier's height. */
    static void box(ClientLevel level, BlockState clay, double x, double y, double z, float yaw, double hw, double hh, double hd,
                    int nx, int ny, int nz, double dx, double dz, double h, double force) {
        TextureAtlasSprite sprite = ParticleSpawner.getBlockParticleSprite(clay);
        if (sprite == null) return;
        int texture = Minecraft.getInstance().getTextureManager().getTexture(sprite.atlasLocation()).getId();
        var world = PhysicsMod.getInstance(level).physicsWorld;
        double turn = -yaw * Mth.DEG_TO_RAD, c = Math.cos(turn), s = Math.sin(turn);
        // a few big blocks that read from far away, and small ones between them
        chunks(world, sprite, texture, clay, x, y, z, c, s, turn, hw, hh, hd, hd > hw * 0.9 && hh < hw * 1.1 ? 2 : Math.max(1, nx / 2), hh < hw * 1.1 ? 2 : (int) Math.round(hh / hd), hh < hw * 1.1 ? 2 : 1, 1, dx, dz, h, force);
        chunks(world, sprite, texture, clay, x, y, z, c, s, turn, hw, hh, hd, nx, ny, nz, 0.7, dx, dz, h, force);
    }

    private static void chunks(net.diebuddies.physics.PhysicsWorld world, TextureAtlasSprite sprite, int texture, BlockState clay, double x, double y, double z,
                               double c, double s, double turn, double hw, double hh, double hd, int nx, int ny, int nz, double share, double dx, double dz, double h, double force) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        float size = (float) (2 * Math.min(hw / nx, Math.min(hh / ny, hd / nz)));
        for (int i = 0; i < nx * ny * nz && BITS.size() < MOST; i++) {
            if (r.nextDouble() >= share) continue;
            double a = ((i % nx + 0.5) / nx * 2 - 1) * hw, b = ((i / nx % ny + 0.5) / ny * 2 - 1) * hh, d = ((i / nx / ny + 0.5) / nz * 2 - 1) * hd;
            double ox = a * c + d * s, oz = d * c - a * s;
            PhysicsEntity bit = new PhysicsEntity(PhysicsEntity.Type.PARTICLE, null);
            bit.getTransformation().translation(x + ox, y + b, z + oz).rotateY(turn);
            bit.getOldTransformation().set(bit.getTransformation());
            bit.scale = size * (0.8f + 0.3f * r.nextFloat());
            bit.physicsGroup = 16; // like the Physics Mod's own block particles
            bit.physicsMask = 19;
            if (i % 5 == 0) bit.sound = clay.getSoundType();
            Model m = bit.models.get(0);
            m.texture = sprite;
            m.textureID = texture;
            m.mesh = PhysicsMod.brokenBlock.get(0);
            float u = r.nextInt(4) / 4f, v = r.nextInt(4) / 4f;
            float u0 = sprite.getU(u), v0 = sprite.getV(v);
            m.textureMatrix = new Matrix4f().translate(u0, v0, 0).scale(sprite.getU(u + 0.25f) - u0, sprite.getV(v + 0.25f) - v0, 0);
            IRigidBody body = world.addBlockParticle(bit);
            bit.time = 4 + 3 * r.nextFloat();
            BITS.add(bit);
            // away from the attacker, and outwards from the middle of the part; the speeds are in blocks per second
            double push = h * force * (1 + 7 * r.nextDouble()), out = h * (1 + 5 * force) / Math.max(1e-3, Math.sqrt(ox * ox + b * b + oz * oz));
            float vx = (float) (dx * push + ox * out), vy = (float) (b * out + h * force * (1 + 5 * r.nextDouble())), vz = (float) (dz * push + oz * out);
            float sx = (r.nextFloat() - 0.5f) * 30, sy = (r.nextFloat() - 0.5f) * 30, sz = (r.nextFloat() - 0.5f) * 30;
            world.queue(() -> {
                if (!(body.getRigidBody() instanceof PxRigidDynamic d1)) return;
                try (MemoryStack mem = MemoryStack.stackPush()) {
                    d1.setLinearVelocity(PxVec3.createAt(mem, MemoryStack::nmalloc, vx, vy, vz));
                    d1.setAngularVelocity(PxVec3.createAt(mem, MemoryStack::nmalloc, sx, sy, sz));
                }
            });
        }
    }
}
