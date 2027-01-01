package com.clayarena.mixin.client;

import com.clayarena.client.ClayArenaClient;
import com.clayarena.client.Shrinkable;
import com.clayarena.client.SpellSize;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(Particle.class)
public abstract class ParticleMixin implements Shrinkable {
    @Shadow protected double x;
    @Shadow protected double y;
    @Shadow protected double z;
    @Shadow protected double xd;
    @Shadow protected double yd;
    @Shadow protected double zd;

    @Shadow protected double xo;
    @Shadow protected double yo;
    @Shadow protected double zo;

    @Shadow
    public abstract void setPos(double x, double y, double z);

    @Shadow
    public abstract Particle scale(float scale);

    @Override
    public void clayarena$shrinkNearSoldiers() {
        if (getClass().getName().startsWith("com.clayarena")) return; // the arena's own particles are made to size
        if (getClass().getName().startsWith("net.bettercombat")) return; // Better Combat trails are sized by the arena
        if (SpellSize.isSpellParticle(this)) { // a spell's particles: small wherever they are, and close to where they came from
            if (getClass().getSimpleName().equals("ZapParticle")) { // an arc between two points (SpellZapMixin moves the other end)
                net.minecraft.world.phys.Vec3 by = SpellSize.shift(new net.minecraft.world.phys.Vec3(x, y, z));
                setPos(x + by.x, y + by.y, z + by.z);
                xo = x;
                yo = y;
                zo = z;
                return;
            }
            net.minecraft.world.phys.Vec3 to = SpellSize.pull(x, y, z);
            setPos(to.x, getClass().getSimpleName().equals("FallingBlockParticle") ? y : to.y, to.z); // thrown-up ground starts in the floor
            xo = x;
            yo = y;
            zo = z;
            float k = ClayArenaClient.particleScale();
            scale(k);
            xd *= k;
            yd *= k;
            zd *= k;
            return;
        }
        if (getClass().getName().contains("FireworkParticles")) { // smaller, tighter fireworks anywhere
            float k = ClayArenaClient.fireworkScale();
            scale(k);
            xd *= k;
            yd *= k;
            zd *= k;
            return;
        }
        if (!ClayArenaClient.nearSoldier(x, y, z)) return;
        float f = ClayArenaClient.particleScale();
        if ((Object) this instanceof net.minecraft.client.particle.HeartParticle) f *= ClayArenaClient.heartScale();
        if ((Object) this instanceof net.minecraft.client.particle.CritParticle && com.clayarena.ClayArena.config() != null) f *= (float) com.clayarena.ClayArena.config().hitSparkScale; // where a blow or spell lands must be seen
        scale(f);
        xd *= f;
        yd *= f;
        zd *= f;
    }
}
