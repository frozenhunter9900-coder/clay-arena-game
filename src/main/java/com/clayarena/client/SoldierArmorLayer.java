package com.clayarena.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.FastColor.ARGB32;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.armortrim.ArmorTrim;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Renders the HEAD, LEGS and FEET armor slots on a humanoid-shaped mob.
 * Tiny Soldiers' own armor layer only displays the CHEST slot, so armor in the
 * other three slots is normally invisible. This layer fills that gap, using the
 * standard vanilla armor-render pattern (material layers, dye color, trims, foil).
 *
 * The CHEST slot is intentionally skipped to avoid double-rendering against
 * Tiny Soldiers' own chestplate layer.
 *
 * Taken from Tiny Soldier Strategies (TssArmorSlotsLayer), the streamer's own add-on.
 * Written with vanilla generics only (LivingEntity/HumanoidModel), so this class
 * has no compile-time reference to Tiny Soldiers.
 */
public class SoldierArmorLayer<T extends LivingEntity, M extends HumanoidModel<T>> extends RenderLayer<T, M> {
    private static final EquipmentSlot[] RENDERED_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private final HumanoidModel<T> innerModel; // used for LEGS
    private final HumanoidModel<T> outerModel; // used for HEAD and FEET
    private final TextureAtlas armorTrimAtlas;

    public SoldierArmorLayer(RenderLayerParent<T, M> parent,
                              HumanoidModel<T> innerModel,
                              HumanoidModel<T> outerModel,
                              net.minecraft.client.resources.model.ModelManager modelManager) {
        super(parent);
        this.innerModel = innerModel;
        this.outerModel = outerModel;
        this.armorTrimAtlas = modelManager.getAtlas(Sheets.ARMOR_TRIMS_SHEET);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffers, int light, T entity,
                       float limbSwing, float limbSwingAmount, float partialTick,
                       float ageInTicks, float netHeadYaw, float headPitch) {
        for (EquipmentSlot slot : RENDERED_SLOTS) {
            ItemStack stack = entity.getItemBySlot(slot);
            if (!(stack.getItem() instanceof ArmorItem armorItem) || armorItem.getEquipmentSlot() != slot) {
                continue;
            }
            HumanoidModel<T> armorModel = slot == EquipmentSlot.LEGS ? this.innerModel : this.outerModel;
            if (ModArmor.draw(poseStack, buffers, light, entity, stack, slot, this.getParentModel(), armorModel, limbSwing, limbSwingAmount,
                    partialTick, netHeadYaw, headPitch)) continue;
            this.getParentModel().copyPropertiesTo(armorModel);
            show(armorModel, slot);

            ArmorMaterial material = armorItem.getMaterial().value();
            int dyeColor = stack.is(ItemTags.DYEABLE)
                    ? ARGB32.opaque(DyedItemColor.getOrDefault(stack, -6265536))
                    : -1;

            // Leggings use the material's INNER texture (..._layer_2); the outer
            // one is the chestplate art, which made leggings look like a chestplate.
            boolean inner = slot == EquipmentSlot.LEGS;
            for (ArmorMaterial.Layer layer : material.layers()) {
                int color = layer.dyeable() ? dyeColor : -1;
                VertexConsumer consumer = buffers.getBuffer(RenderType.armorCutoutNoCull(
                        net.neoforged.neoforge.client.ClientHooks.getArmorTexture(entity, stack, layer, inner, slot)));
                armorModel.renderToBuffer(poseStack, consumer, light, OverlayTexture.NO_OVERLAY, color);
            }

            ArmorTrim trim = stack.get(DataComponents.TRIM);
            if (trim != null) {
                TextureAtlasSprite sprite = this.armorTrimAtlas.getSprite(inner
                        ? trim.innerTexture(armorItem.getMaterial())
                        : trim.outerTexture(armorItem.getMaterial()));
                VertexConsumer trimConsumer = sprite.wrap(
                        buffers.getBuffer(Sheets.armorTrimsSheet(trim.pattern().value().decal())));
                armorModel.renderToBuffer(poseStack, trimConsumer, light, OverlayTexture.NO_OVERLAY);
            }

            if (stack.hasFoil()) {
                armorModel.renderToBuffer(poseStack, buffers.getBuffer(RenderType.armorEntityGlint()),
                        light, OverlayTexture.NO_OVERLAY);
            }
        }
    }

    static void show(HumanoidModel<?> model, EquipmentSlot slot) {
        model.setAllVisible(false);
        switch (slot) {
            case HEAD -> {
                model.head.visible = true;
                model.hat.visible = true;
            }
            case CHEST -> {
                model.body.visible = true;
                model.leftArm.visible = true;
                model.rightArm.visible = true;
            }
            case LEGS -> {
                model.body.visible = true;
                model.leftLeg.visible = true;
                model.rightLeg.visible = true;
            }
            case FEET -> {
                model.leftLeg.visible = true;
                model.rightLeg.visible = true;
            }
            default -> {}
        }
    }

    /** Attaches the layer to the Tiny Soldiers renderer (mod bus, EntityRenderersEvent.AddLayers). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void add(net.neoforged.neoforge.client.event.EntityRenderersEvent.AddLayers e) {
        net.minecraft.world.entity.EntityType<?> type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("tinysoldiers", "tiny_soldier"));
        if (type == null) return;
        net.minecraft.client.renderer.entity.EntityRenderer<?> r;
        try {
            r = e.getRenderer((net.minecraft.world.entity.EntityType) type);
        } catch (RuntimeException ex) {
            return;
        }
        if (r instanceof net.minecraft.client.renderer.entity.LivingEntityRenderer lr && lr.getModel() instanceof HumanoidModel) {
            lr.addLayer(new SoldierArmorLayer(lr,
                    new HumanoidModel(e.getEntityModels().bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                    new HumanoidModel(e.getEntityModels().bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                    e.getContext().getModelManager()));
        }
    }
}
