package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.FastColor.ARGB32;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.neoforged.neoforge.client.ClientHooks;

import java.lang.reflect.Method;

/**
 * Armor with a model of its own (Fantasy Armor, Iron's Spells robes, some Epic Knights helmets), drawn on soldiers like on
 * players. Tiny Soldiers only knows Minecraft's flat armor pictures: the first looked like plain netherite, the second
 * like a missing texture. GeckoLib is reached by name, so the arena still runs without it.
 */
public final class ModArmor {
    private ModArmor() {}

    private static Method provider, renderer, prepare;
    private static Class<?> geo;
    private static boolean looked;
    /** Pieces that could not be drawn: these go the plain way, all others keep their model. */
    private static final java.util.Set<net.minecraft.world.item.Item> FAILED = new java.util.HashSet<>();

    /** False: the piece has no model of its own, draw it the plain way. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean draw(PoseStack pose, MultiBufferSource buffers, int light, LivingEntity entity, ItemStack stack, EquipmentSlot slot,
                               HumanoidModel parent, HumanoidModel plain, float limbSwing, float limbAmount, float pt, float headYaw, float headPitch) {
        if (FAILED.contains(stack.getItem()) || !(stack.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot() != slot) return false;
        parent.copyPropertiesTo(plain);
        try {
            Object g = gecko(entity, stack, slot, plain);
            if (g != null) {
                prepare.invoke(g, entity, stack, slot, plain, buffers, pt, limbSwing, limbAmount, headYaw, headPitch);
                parent.copyPropertiesTo((HumanoidModel) g);
                ((HumanoidModel) g).renderToBuffer(pose, null, light, OverlayTexture.NO_OVERLAY, -1); // it picks its own texture
                return true;
            }
            SoldierArmorLayer.show(plain, slot);
            Model m = ClientHooks.getArmorModel(entity, stack, slot, plain);
            if (m == null || m == plain) return false;
            if (m instanceof HumanoidModel h) SoldierArmorLayer.show(h, slot);
            int dye = stack.is(ItemTags.DYEABLE) ? ARGB32.opaque(DyedItemColor.getOrDefault(stack, -6265536)) : -1;
            for (ArmorMaterial.Layer layer : armor.getMaterial().value().layers())
                m.renderToBuffer(pose, buffers.getBuffer(RenderType.armorCutoutNoCull(ClientHooks.getArmorTexture(entity, stack, layer, slot == EquipmentSlot.LEGS, slot))),
                        light, OverlayTexture.NO_OVERLAY, layer.dyeable() ? dye : -1);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            // Epic Fight draws once only to see which textures are asked for and stops that with an exception of its own: not a fault, it wants it back (12-30, all armor went plain)
            for (Throwable t = ex; t != null; t = t.getCause())
                if (t instanceof RuntimeException stop && t.getClass().getName().startsWith("yesman.epicfight.")) throw stop;
            FAILED.add(stack.getItem()); // once is enough: from here on the plain way
            ClayArena.LOGGER.warn("Clay Arena: cannot draw {} on a soldier, its own model is off", stack, ex);
            return false;
        }
    }

    private static Object gecko(LivingEntity entity, ItemStack stack, EquipmentSlot slot, HumanoidModel<?> plain) throws ReflectiveOperationException {
        if (!looked) {
            looked = true;
            try {
                Class<?> p = Class.forName("software.bernie.geckolib.animatable.client.GeoRenderProvider");
                geo = Class.forName("software.bernie.geckolib.renderer.GeoArmorRenderer");
                prepare = geo.getMethod("prepForRender", Entity.class, ItemStack.class, EquipmentSlot.class, HumanoidModel.class, MultiBufferSource.class,
                        float.class, float.class, float.class, float.class, float.class);
                renderer = p.getMethod("getGeoArmorRenderer", LivingEntity.class, ItemStack.class, EquipmentSlot.class, HumanoidModel.class);
                provider = p.getMethod("of", ItemStack.class);
            } catch (ClassNotFoundException none) {
                provider = null;
            }
        }
        if (provider == null) return null;
        Object r = renderer.invoke(provider.invoke(null, stack), entity, stack, slot, plain);
        return geo.isInstance(r) ? r : null;
    }
}
