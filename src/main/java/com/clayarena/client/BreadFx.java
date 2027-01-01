package com.clayarena.client;

import com.clayarena.Bread;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/** "!bread": the left hand brings a piece of bread to the mouth, three bites, crumbs. The weapon hand and the legs are left alone. */
public final class BreadFx {
    private BreadFx() {}

    private static final int BLEND = 6;
    /** From when and until when (game time) each soldier eats. */
    private static final Map<Integer, long[]> ON = new HashMap<>();

    static void init(IEventBus modBus) {
        modBus.addListener((EntityRenderersEvent.AddLayers e) -> add(e));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick());
    }

    public static void start(Bread.Eat p) {
        var level = Minecraft.getInstance().level;
        if (level != null) ON.put(p.entity(), new long[]{level.getGameTime(), level.getGameTime() + p.ticks()});
    }

    static boolean on(LivingEntity e) { return ON.containsKey(e.getId()); }

    private static void tick() {
        if (ON.isEmpty()) return;
        var level = Minecraft.getInstance().level;
        if (level == null) {
            ON.clear();
            return;
        }
        long t = level.getGameTime();
        ON.entrySet().removeIf(o -> {
            long[] at = o.getValue();
            if (t >= at[1] || t < at[0] || !(level.getEntity(o.getKey()) instanceof LivingEntity e) || !e.isAlive()) return true;
            if (e.hurtTime > 0) at[1] = Math.min(at[1], t + BLEND); // hit: it drops the arm
            if (t - at[0] > BLEND && at[1] - t > BLEND && t % 4 == 0) {
                double a = Math.toRadians(e.yBodyRot), h = e.getBbHeight();
                level.addParticle(new ItemParticleOption(ParticleTypes.ITEM, new ItemStack(Items.BREAD)), e.getX() - Math.sin(a) * h * 0.2, e.getY() + h * 0.78, e.getZ() + Math.cos(a) * h * 0.2,
                        (e.getRandom().nextDouble() - 0.5) * 0.03, 0.03, (e.getRandom().nextDouble() - 0.5) * 0.03);
            }
            return false;
        });
    }

    /** 0 = not eating .. 1 = the bread is at the mouth. */
    private static float shown(LivingEntity e, float pt) {
        long[] at = ON.isEmpty() ? null : ON.get(e.getId());
        if (at == null) return 0;
        float t = e.level().getGameTime() - at[0] + pt, left = at[1] - at[0] - t;
        float f = Mth.clamp(Math.min(t, left) / BLEND, 0, 1);
        return f * f * (3 - 2 * f);
    }

    /** Once the soldier is posed (sitting or standing). */
    public static void apply(LivingEntity e, Object model, float pt) {
        float f = shown(e, pt);
        if (f > 0 && model instanceof HumanoidModel<?> hm) pose(hm, f, e.level().getGameTime() - ON.get(e.getId())[0] + pt);
    }

    static void pose(HumanoidModel<?> hm, float f, float age) {
        float chew = Mth.sin(age * Mth.TWO_PI / 8); // two and a half bites a second
        hm.leftArm.setRotation(Mth.lerp(f, hm.leftArm.xRot, -1.95f + 0.13f * chew), Mth.lerp(f, hm.leftArm.yRot, 0.75f), Mth.lerp(f, hm.leftArm.zRot, 0));
        hm.head.xRot = Mth.lerp(f, hm.head.xRot, 0.12f + 0.1f * chew);
        hm.head.yRot = Mth.lerp(f, hm.head.yRot, 0);
        hm.hat.copyFrom(hm.head);
    }

    /** The middle of the bread, in the model's own space (blocks). */
    static Vector3f hand(HumanoidModel<?> hm) {
        PoseStack arm = new PoseStack();
        hm.leftArm.translateAndRotate(arm);
        return arm.last().pose().transformPosition(new Vector3f(1 / 16f, 9.2f / 16, -0.5f / 16));
    }

    /** Three bites: how big the piece still is. */
    static float size(float done) { return done < 0.4f ? 0.5f : done < 0.7f ? 0.4f : 0.3f; }

    private static final class Layer<T extends LivingEntity, M extends HumanoidModel<T>> extends RenderLayer<T, M> {
        private final ItemStack bread = new ItemStack(Items.BREAD);

        Layer(RenderLayerParent<T, M> parent) { super(parent); }

        @Override
        public void render(PoseStack ps, MultiBufferSource buf, int light, T e, float swing, float amount, float pt, float age, float yaw, float pitch) {
            if (shown(e, pt) <= 0 || e.isInvisible()) return;
            long[] at = ON.get(e.getId());
            Vector3f p = hand(getParentModel());
            float s = size((e.level().getGameTime() - at[0] + pt) / (at[1] - at[0]));
            ps.pushPose();
            ps.translate(p.x, p.y, p.z);
            ps.mulPose(Axis.XP.rotationDegrees(180)); // the model is drawn upside down
            ps.scale(s, s, s);
            Minecraft.getInstance().getItemRenderer().renderStatic(bread, ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY, ps, buf, e.level(), e.getId());
            ps.popPose();
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void add(EntityRenderersEvent.AddLayers e) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.fromNamespaceAndPath("tinysoldiers", "tiny_soldier"));
        try {
            if (e.getRenderer((EntityType) type) instanceof LivingEntityRenderer lr && lr.getModel() instanceof HumanoidModel) lr.addLayer(new Layer(lr));
        } catch (RuntimeException ignored) { } // no Tiny Soldiers
    }
}
